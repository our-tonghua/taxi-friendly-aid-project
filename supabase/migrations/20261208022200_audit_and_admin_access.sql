-- Audit log, and the administrative functions that manage access.
--
-- Every sensitive administrative operation goes through a function here that
-- (1) checks a named permission, (2) applies the change, (3) appends an audit
-- row in the same transaction. If the audit insert fails, the change rolls back.

create table public.audit_logs (
  id uuid primary key default gen_random_uuid(),
  actor_id uuid references public.profiles (id) on delete restrict,
  action text not null check (action ~ '^[a-z_]+(\.[a-z_]+)+$'),
  entity_type text not null,
  entity_id text,
  old_data jsonb,
  new_data jsonb,
  reason text,
  created_at timestamptz not null default now()
);
comment on table public.audit_logs is
  'Append-only record of administrative actions. actor_id is null for system actions.';

create index audit_logs_entity_idx on public.audit_logs (entity_type, entity_id, created_at desc);
create index audit_logs_actor_idx on public.audit_logs (actor_id, created_at desc);
create index audit_logs_created_idx on public.audit_logs (created_at desc);

create trigger audit_logs_immutable
  before update or delete on public.audit_logs
  for each row execute function private.reject_mutation();
create trigger audit_logs_no_truncate
  before truncate on public.audit_logs
  for each statement execute function private.reject_mutation();

alter table public.audit_logs enable row level security;

create policy audit_logs_select_auditors on public.audit_logs
  for select to authenticated
  using (private.has_permission((select auth.uid()), 'audit.read'));

grant select on public.audit_logs to authenticated;

create function private.audit(
  p_action text,
  p_entity_type text,
  p_entity_id text,
  p_old jsonb default null,
  p_new jsonb default null,
  p_reason text default null
)
returns void
language sql
security definer
set search_path = ''
as $$
  insert into public.audit_logs (actor_id, action, entity_type, entity_id, old_data, new_data, reason)
  values (auth.uid(), p_action, p_entity_type, p_entity_id, p_old, p_new, nullif(btrim(p_reason), ''))
$$;

-- Generic row-change audit for tables that staff edit directly under RLS
-- (pricing, campaigns, content). Attach as AFTER INSERT OR UPDATE OR DELETE.
create function private.audit_row_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_old jsonb := case when tg_op in ('UPDATE', 'DELETE') then to_jsonb(old) end;
  v_new jsonb := case when tg_op in ('INSERT', 'UPDATE') then to_jsonb(new) end;
begin
  perform private.audit(
    tg_table_name || '.' || lower(tg_op),
    tg_table_name,
    coalesce(v_new ->> 'id', v_old ->> 'id'),
    v_old,
    v_new
  );
  return coalesce(new, old);
end
$$;

-- A reason is mandatory for sensitive actions so the log explains itself.
create function private.require_reason(p_reason text)
returns text
language plpgsql
set search_path = ''
as $$
begin
  if p_reason is null or char_length(btrim(p_reason)) < 5 then
    perform private.fail('reason_required', 'Give a reason of at least 5 characters.');
  end if;
  return btrim(p_reason);
end
$$;

-- ── First administrator ─────────────────────────────────────────────────────
-- There is no admin to grant the first admin role, so this one function is
-- reserved for the service role (run once from the SQL editor or a deploy
-- script) and refuses to run once any administrator exists.
create function public.service_bootstrap_admin(p_user_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if exists (select 1 from public.user_roles where role = 'admin') then
    perform private.fail('admin_already_exists');
  end if;
  if not private.is_active(p_user_id) then
    perform private.fail('user_not_found');
  end if;

  insert into public.user_roles (user_id, role) values (p_user_id, 'admin');
  perform private.audit('access.bootstrap_admin', 'profiles', p_user_id::text,
    null, jsonb_build_object('role', 'admin'), 'Initial administrator');
end
$$;

-- ── Role management ─────────────────────────────────────────────────────────
create function public.admin_grant_role(p_user_id uuid, p_role public.app_role, p_reason text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('permissions.manage');
  v_reason text := private.require_reason(p_reason);
begin
  if p_role not in ('support', 'admin') then
    perform private.fail('role_not_grantable', 'Only staff roles are granted by administrators.');
  end if;
  -- Creating another administrator is reserved for administrators, even if
  -- permissions.manage has been delegated to a support user.
  if p_role = 'admin' and not private.has_role(v_actor, 'admin') then
    perform private.deny('only an administrator can grant the admin role');
  end if;
  if not exists (select 1 from public.profiles where id = p_user_id and deleted_at is null) then
    perform private.fail('user_not_found');
  end if;

  insert into public.user_roles (user_id, role, granted_by)
  values (p_user_id, p_role, v_actor)
  on conflict (user_id, role) do nothing;

  if found then
    perform private.audit('access.grant_role', 'profiles', p_user_id::text,
      null, jsonb_build_object('role', p_role), v_reason);
  end if;
end
$$;

create function public.admin_revoke_role(p_user_id uuid, p_role public.app_role, p_reason text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('permissions.manage');
  v_reason text := private.require_reason(p_reason);
begin
  if p_role not in ('support', 'admin') then
    perform private.fail('role_not_grantable', 'Only staff roles are revoked by administrators.');
  end if;
  if p_role = 'admin' then
    if not private.has_role(v_actor, 'admin') then
      perform private.deny('only an administrator can revoke the admin role');
    end if;
    -- Serialize admin removals so two concurrent calls cannot remove the last two.
    perform 1 from public.user_roles where role = 'admin' for update;
    if (select count(*) from public.user_roles where role = 'admin') <= 1 then
      perform private.fail('last_admin', 'The platform must keep at least one administrator.');
    end if;
  end if;

  delete from public.user_roles where user_id = p_user_id and role = p_role;
  if found then
    -- Individual permissions only mean something for staff; drop them with the last staff role.
    if not private.is_staff(p_user_id) then
      delete from public.user_permissions where user_id = p_user_id;
    end if;
    perform private.audit('access.revoke_role', 'profiles', p_user_id::text,
      jsonb_build_object('role', p_role), null, v_reason);
  end if;
end
$$;

create function public.admin_set_user_permission(
  p_user_id uuid,
  p_permission public.app_permission,
  p_granted boolean,
  p_reason text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('permissions.manage');
  v_reason text := private.require_reason(p_reason);
begin
  if not private.is_staff(p_user_id) then
    perform private.fail('not_staff', 'Individual permissions can only be given to staff.');
  end if;
  -- Nobody widens their own access, and delegating the right to manage
  -- permissions is itself reserved for administrators.
  if p_user_id = v_actor then
    perform private.deny('cannot change your own permissions');
  end if;
  if p_permission = 'permissions.manage' and not private.has_role(v_actor, 'admin') then
    perform private.deny('only an administrator can delegate permissions.manage');
  end if;

  if p_granted then
    insert into public.user_permissions (user_id, permission, granted_by)
    values (p_user_id, p_permission, v_actor)
    on conflict (user_id, permission) do nothing;
  else
    delete from public.user_permissions where user_id = p_user_id and permission = p_permission;
  end if;

  if found then
    perform private.audit('access.set_permission', 'profiles', p_user_id::text,
      null, jsonb_build_object('permission', p_permission, 'granted', p_granted), v_reason);
  end if;
end
$$;

-- ── Account status ──────────────────────────────────────────────────────────
create function public.admin_set_account_status(
  p_user_id uuid,
  p_status public.account_status,
  p_reason text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('users.suspend');
  v_reason text := private.require_reason(p_reason);
  v_old public.account_status;
begin
  if p_user_id = v_actor then
    perform private.deny('cannot change your own account status');
  end if;
  -- Staff accounts are managed by administrators only.
  if private.is_staff(p_user_id) and not private.has_role(v_actor, 'admin') then
    perform private.deny('only an administrator can change a staff account');
  end if;

  select status into v_old from public.profiles where id = p_user_id for update;
  if not found then
    perform private.fail('user_not_found');
  end if;
  if v_old = p_status then
    return;
  end if;

  update public.profiles
  set status = p_status, status_reason = v_reason, status_changed_at = now()
  where id = p_user_id;

  perform private.audit('account.set_status', 'profiles', p_user_id::text,
    jsonb_build_object('status', v_old), jsonb_build_object('status', p_status), v_reason);
end
$$;

-- ── Settings ────────────────────────────────────────────────────────────────
create function public.admin_list_settings()
returns table (key text, value jsonb, description text, updated_at timestamptz)
language plpgsql
stable
security definer
set search_path = ''
as $$
begin
  perform private.require_permission('settings.manage');
  return query
    select s.key, s.value, s.description, s.updated_at from private.settings s order by s.key;
end
$$;

-- Only existing keys can be changed, and only to a value of the same JSON type,
-- so a typo cannot silently create a setting that nothing reads.
create function public.admin_update_setting(p_key text, p_value jsonb, p_reason text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('settings.manage');
  v_reason text := private.require_reason(p_reason);
  v_old jsonb;
begin
  select value into v_old from private.settings where key = p_key for update;
  if not found then
    perform private.fail('unknown_setting', p_key);
  end if;
  if jsonb_typeof(v_old) is distinct from jsonb_typeof(p_value) then
    perform private.fail('setting_type_mismatch',
      format('%s expects a JSON %s', p_key, jsonb_typeof(v_old)));
  end if;
  if jsonb_typeof(p_value) = 'number' and (p_value #>> '{}')::numeric < 0 then
    perform private.fail('setting_out_of_range', 'Numeric settings cannot be negative.');
  end if;

  update private.settings
  set value = p_value, updated_at = now(), updated_by = v_actor
  where key = p_key;

  perform private.audit('settings.update', 'settings', p_key, v_old, p_value, v_reason);
end
$$;

-- ── Privileges ──────────────────────────────────────────────────────────────
-- Each function checks its own permission; EXECUTE for `authenticated` only
-- makes it reachable. The bootstrap function is reachable by the service role only.
grant execute on function
  public.admin_grant_role(uuid, public.app_role, text),
  public.admin_revoke_role(uuid, public.app_role, text),
  public.admin_set_user_permission(uuid, public.app_permission, boolean, text),
  public.admin_set_account_status(uuid, public.account_status, text),
  public.admin_list_settings(),
  public.admin_update_setting(text, jsonb, text)
to authenticated;
