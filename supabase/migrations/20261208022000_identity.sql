-- Identity: profiles, roles and permissions.
--
-- Roles are stored here and resolved server-side on every check. Nothing in a
-- client-supplied JWT claim or request body is trusted to say who a user is
-- allowed to be.

create type public.app_role as enum ('passenger', 'driver', 'support', 'admin');
create type public.account_status as enum ('active', 'suspended', 'deactivated');
create type public.app_permission as enum (
  'users.read',
  'users.suspend',
  'drivers.read',
  'drivers.verify',
  'bookings.read',
  'bookings.manage',
  'payments.read',
  'payments.refund',
  'wallet.adjust',
  'rewards.manage',
  'pricing.manage',
  'support.tickets',
  'support.escalate',
  'content.manage',
  'analytics.read',
  'audit.read',
  'settings.manage',
  'permissions.manage'
);

-- ── Tables ──────────────────────────────────────────────────────────────────
create table public.profiles (
  id uuid primary key references auth.users (id) on delete cascade,
  full_name text not null default '' check (char_length(full_name) <= 120),
  phone text check (phone is null or phone ~ '^\+[1-9][0-9]{6,14}$'),
  avatar_path text check (avatar_path is null or char_length(avatar_path) <= 300),
  locale text not null default 'en' check (locale ~ '^[a-z]{2}(-[A-Z]{2})?$'),
  status public.account_status not null default 'active',
  status_reason text,
  status_changed_at timestamptz,
  deleted_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
comment on table public.profiles is
  'Application profile for each auth user. Accounts are deactivated, not deleted, once they have history.';

create trigger profiles_set_updated_at
  before update on public.profiles
  for each row execute function private.set_updated_at();

create table public.user_roles (
  user_id uuid not null references public.profiles (id) on delete cascade,
  role public.app_role not null,
  granted_by uuid references public.profiles (id) on delete set null,
  granted_at timestamptz not null default now(),
  primary key (user_id, role)
);
create index user_roles_role_idx on public.user_roles (role);

create table public.role_permissions (
  role public.app_role not null check (role in ('support', 'admin')),
  permission public.app_permission not null,
  primary key (role, permission)
);
comment on table public.role_permissions is
  'Permissions carried by a staff role. Administrators implicitly hold every permission.';

create table public.user_permissions (
  user_id uuid not null references public.profiles (id) on delete cascade,
  permission public.app_permission not null,
  granted_by uuid references public.profiles (id) on delete set null,
  granted_at timestamptz not null default now(),
  primary key (user_id, permission)
);
comment on table public.user_permissions is
  'Extra permissions for one staff member, on top of what their role carries.';

-- Support staff can look things up and work tickets. Anything that changes
-- money, access or configuration must be granted individually or done by an admin.
insert into public.role_permissions (role, permission) values
  ('support', 'users.read'),
  ('support', 'drivers.read'),
  ('support', 'bookings.read'),
  ('support', 'payments.read'),
  ('support', 'support.tickets'),
  ('support', 'support.escalate');

-- ── Predicates ──────────────────────────────────────────────────────────────
-- SECURITY DEFINER so RLS policies can call them without recursing into the
-- tables they protect.
create function private.is_active(p_user uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.profiles
    where id = p_user and status = 'active' and deleted_at is null
  )
$$;

create function private.has_role(p_user uuid, p_role public.app_role)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (select 1 from public.user_roles where user_id = p_user and role = p_role)
$$;

create function private.is_staff(p_user uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.user_roles where user_id = p_user and role in ('support', 'admin')
  )
$$;

-- A permission is held by an active staff member who is an admin, whose role
-- carries it, or who was granted it individually.
create function private.has_permission(p_user uuid, p_permission public.app_permission)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select p_user is not null
    and private.is_active(p_user)
    and private.is_staff(p_user)
    and (
      private.has_role(p_user, 'admin')
      or exists (
        select 1
        from public.user_roles ur
        join public.role_permissions rp on rp.role = ur.role
        where ur.user_id = p_user and rp.permission = p_permission
      )
      or exists (
        select 1 from public.user_permissions
        where user_id = p_user and permission = p_permission
      )
    )
$$;

-- ── Guards used at the top of RPC functions ─────────────────────────────────
create function private.uid()
returns uuid
language plpgsql
stable
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;
  return v_uid;
end
$$;

create function private.require_active_user()
returns uuid
language plpgsql
stable
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
begin
  if not private.is_active(v_uid) then
    perform private.fail('account_not_active');
  end if;
  return v_uid;
end
$$;

create function private.require_permission(p_permission public.app_permission)
returns uuid
language plpgsql
stable
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
begin
  if not private.has_permission(v_uid, p_permission) then
    perform private.deny(format('requires %s', p_permission));
  end if;
  return v_uid;
end
$$;

-- ── New-user bootstrap ──────────────────────────────────────────────────────
-- Registration lets a user choose passenger or driver. That choice arrives as
-- user metadata, which the client controls, so only those two values are
-- honoured. Staff roles can never be self-assigned. A driver role grants
-- nothing by itself: dispatch requires staff-approved verification.
create function private.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_role public.app_role := 'passenger';
begin
  if new.raw_user_meta_data ->> 'requested_role' = 'driver' then
    v_role := 'driver';
  end if;

  insert into public.profiles (id, full_name)
  values (
    new.id,
    left(coalesce(new.raw_user_meta_data ->> 'full_name', new.raw_user_meta_data ->> 'name', ''), 120)
  );

  insert into public.user_roles (user_id, role) values (new.id, v_role);
  return new;
end
$$;

create trigger on_auth_user_created
  after insert on auth.users
  for each row execute function private.handle_new_user();

-- ── Row-level security ──────────────────────────────────────────────────────
alter table public.profiles enable row level security;
alter table public.user_roles enable row level security;
alter table public.role_permissions enable row level security;
alter table public.user_permissions enable row level security;

create policy profiles_select_own on public.profiles
  for select to authenticated
  using (id = (select auth.uid()));

create policy profiles_select_staff on public.profiles
  for select to authenticated
  using (private.has_permission((select auth.uid()), 'users.read'));

create policy profiles_update_own on public.profiles
  for update to authenticated
  using (id = (select auth.uid()))
  with check (id = (select auth.uid()));

create policy user_roles_select_own on public.user_roles
  for select to authenticated
  using (user_id = (select auth.uid()));

create policy user_roles_select_staff on public.user_roles
  for select to authenticated
  using (private.has_permission((select auth.uid()), 'users.read'));

create policy role_permissions_select_staff on public.role_permissions
  for select to authenticated
  using (private.is_staff((select auth.uid())));

create policy user_permissions_select_own on public.user_permissions
  for select to authenticated
  using (user_id = (select auth.uid()));

create policy user_permissions_select_managers on public.user_permissions
  for select to authenticated
  using (private.has_permission((select auth.uid()), 'permissions.manage'));

-- ── Privileges ──────────────────────────────────────────────────────────────
-- Owners may edit only descriptive fields. Status, roles and permissions change
-- exclusively through audited admin functions.
grant select on public.profiles to authenticated;
grant update (full_name, phone, avatar_path, locale) on public.profiles to authenticated;
grant select on public.user_roles, public.role_permissions, public.user_permissions to authenticated;

grant execute on function
  private.is_active(uuid),
  private.has_role(uuid, public.app_role),
  private.is_staff(uuid),
  private.has_permission(uuid, public.app_permission)
to authenticated;
