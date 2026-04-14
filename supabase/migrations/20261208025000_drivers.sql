-- Driver onboarding and verification.
--
-- Holding the driver role grants nothing. A driver receives ride requests only
-- after staff have approved the profile and every required document, and any
-- later change to an identifying detail sends the driver back to review.

create type public.driver_verification_status as enum (
  'draft', 'pending_review', 'approved', 'rejected', 'suspended'
);
create type public.vehicle_category as enum ('standard', 'comfort', 'xl');
create type public.driver_document_type as enum (
  'driving_license', 'vehicle_registration', 'insurance', 'identity', 'profile_photo'
);
create type public.document_status as enum ('pending', 'approved', 'rejected');

insert into private.settings (key, value, description) values
  ('driver.required_documents', '["driving_license", "vehicle_registration", "insurance", "identity"]',
   'Document types that must be approved and unexpired before a driver can be approved.');

-- ── Tables ──────────────────────────────────────────────────────────────────
create table public.driver_profiles (
  user_id uuid primary key references public.profiles (id) on delete restrict,
  license_number text check (license_number is null or license_number ~ '^[A-Z0-9-]{4,30}$'),
  license_country char(2) check (license_country is null or license_country ~ '^[A-Z]{2}$'),
  license_expires_on date,
  verification_status public.driver_verification_status not null default 'draft',
  submitted_at timestamptz,
  reviewed_at timestamptz,
  reviewed_by uuid references public.profiles (id) on delete set null,
  review_note text,
  rating_average numeric(3, 2) check (rating_average is null or rating_average between 1 and 5),
  rating_count integer not null default 0 check (rating_count >= 0),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index driver_profiles_status_idx on public.driver_profiles (verification_status);

create table public.vehicles (
  id uuid primary key default gen_random_uuid(),
  driver_id uuid not null default auth.uid() references public.driver_profiles (user_id) on delete restrict,
  registration_number text not null check (registration_number ~ '^[A-Z0-9]{2,12}$'),
  make text not null check (char_length(btrim(make)) between 1 and 40),
  model text not null check (char_length(btrim(model)) between 1 and 40),
  color text not null check (char_length(btrim(color)) between 1 and 30),
  model_year smallint check (model_year is null or model_year between 1980 and 2100),
  vin text check (vin is null or vin ~ '^[A-HJ-NPR-Z0-9]{11,17}$'),
  category public.vehicle_category not null default 'standard',
  seats smallint not null default 4 check (seats between 1 and 8),
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
-- A driver works with one vehicle at a time, and a plate cannot be active on two accounts.
create unique index vehicles_one_active_per_driver on public.vehicles (driver_id) where is_active;
create unique index vehicles_active_registration_unique on public.vehicles (registration_number) where is_active;
create index vehicles_driver_idx on public.vehicles (driver_id);

create table public.driver_documents (
  id uuid primary key default gen_random_uuid(),
  driver_id uuid not null default auth.uid() references public.driver_profiles (user_id) on delete restrict,
  document_type public.driver_document_type not null,
  storage_path text not null unique check (char_length(storage_path) between 40 and 300),
  status public.document_status not null default 'pending',
  expires_on date,
  reviewed_at timestamptz,
  reviewed_by uuid references public.profiles (id) on delete set null,
  review_note text,
  created_at timestamptz not null default now()
);
create index driver_documents_driver_idx on public.driver_documents (driver_id, document_type, status);

create trigger driver_profiles_set_updated_at
  before update on public.driver_profiles
  for each row execute function private.set_updated_at();
create trigger vehicles_set_updated_at
  before update on public.vehicles
  for each row execute function private.set_updated_at();

-- ── Lifecycle triggers ──────────────────────────────────────────────────────
-- Every user with the driver role has a driver profile, whichever way the
-- role was acquired.
create function private.create_driver_profile()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if new.role = 'driver' then
    insert into public.driver_profiles (user_id) values (new.user_id) on conflict do nothing;
  end if;
  return new;
end
$$;

create trigger user_roles_create_driver_profile
  after insert on public.user_roles
  for each row execute function private.create_driver_profile();

-- Drivers who registered before this migration.
insert into public.driver_profiles (user_id)
select user_id from public.user_roles where role = 'driver'
on conflict do nothing;

-- Plates and licence numbers are compared and constrained in one canonical form.
create function private.normalize_driver_identifiers()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if tg_table_name = 'vehicles' then
    new.registration_number := upper(regexp_replace(new.registration_number, '[\s-]', '', 'g'));
    new.vin := upper(nullif(btrim(new.vin), ''));
  else
    new.license_number := upper(nullif(regexp_replace(new.license_number, '\s', '', 'g'), ''));
    new.license_country := upper(new.license_country);
  end if;
  return new;
end
$$;

create trigger driver_profiles_normalize
  before insert or update on public.driver_profiles
  for each row execute function private.normalize_driver_identifiers();
create trigger vehicles_normalize
  before insert or update on public.vehicles
  for each row execute function private.normalize_driver_identifiers();

-- An approved driver who changes an identifying detail is no longer the driver
-- that staff approved. Send them back to review instead of trusting the edit.
create function private.reverify_on_license_change()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if old.verification_status = 'approved'
     and new.verification_status = 'approved'
     and (new.license_number, new.license_country, new.license_expires_on)
         is distinct from (old.license_number, old.license_country, old.license_expires_on) then
    new.verification_status := 'pending_review';
    new.submitted_at := now();
    new.review_note := 'Licence details changed after approval';
  end if;
  return new;
end
$$;

create trigger driver_profiles_reverify
  before update on public.driver_profiles
  for each row execute function private.reverify_on_license_change();

create function private.reverify_on_vehicle_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op = 'UPDATE'
     and (new.registration_number, new.vin, new.make, new.model, new.category, new.is_active)
         is not distinct from (old.registration_number, old.vin, old.make, old.model, old.category, old.is_active) then
    return new;
  end if;

  update public.driver_profiles
  set verification_status = 'pending_review',
      submitted_at = now(),
      review_note = 'Vehicle details changed after approval'
  where user_id = new.driver_id and verification_status = 'approved';
  return new;
end
$$;

create trigger vehicles_reverify
  after insert or update on public.vehicles
  for each row execute function private.reverify_on_vehicle_change();

-- ── Requirements ────────────────────────────────────────────────────────────
-- Lists what still stands between a driver and submission (p_require_approved
-- = false) or approval (true). An empty array means the requirements are met.
create function private.driver_missing_requirements(p_driver_id uuid, p_require_approved boolean)
returns text[]
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_profile public.driver_profiles;
  v_missing text[] := '{}';
  v_type text;
begin
  select * into v_profile from public.driver_profiles where user_id = p_driver_id;
  if not found then
    return array['driver_profile'];
  end if;

  if (select coalesce(btrim(full_name), '') = '' or phone is null from public.profiles where id = p_driver_id) then
    v_missing := array_append(v_missing, 'name_and_phone');
  end if;
  if v_profile.license_number is null or v_profile.license_country is null then
    v_missing := array_append(v_missing, 'license_details');
  end if;
  if v_profile.license_expires_on is null or v_profile.license_expires_on <= current_date then
    v_missing := array_append(v_missing, 'valid_license_expiry');
  end if;
  if not exists (select 1 from public.vehicles where driver_id = p_driver_id and is_active) then
    v_missing := array_append(v_missing, 'active_vehicle');
  end if;

  for v_type in select jsonb_array_elements_text(private.setting('driver.required_documents')) loop
    if not exists (
      select 1 from public.driver_documents d
      where d.driver_id = p_driver_id
        and d.document_type = v_type::public.driver_document_type
        and (d.expires_on is null or d.expires_on > current_date)
        and (d.status = 'approved' or (not p_require_approved and d.status = 'pending'))
    ) then
      v_missing := array_append(v_missing, 'document:' || v_type);
    end if;
  end loop;

  return v_missing;
end
$$;

-- The single definition of "may this driver work right now", used by
-- availability and dispatch. Returns null when eligible, otherwise the reason.
create function private.driver_ineligibility(p_driver_id uuid)
returns text
language sql
stable
security definer
set search_path = ''
as $$
  select case
    when not private.has_role(p_driver_id, 'driver') then 'not_a_driver'
    when not private.is_active(p_driver_id) then 'account_not_active'
    when dp.user_id is null or dp.verification_status <> 'approved' then 'driver_not_verified'
    when dp.license_expires_on is null or dp.license_expires_on <= current_date then 'license_expired'
    when not exists (select 1 from public.vehicles v where v.driver_id = p_driver_id and v.is_active) then 'no_active_vehicle'
  end
  from (select p_driver_id as id) x
  left join public.driver_profiles dp on dp.user_id = x.id
$$;

-- ── Driver functions ────────────────────────────────────────────────────────
-- An existing passenger can start driver onboarding without a second account.
create function public.become_driver()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
begin
  insert into public.user_roles (user_id, role) values (v_uid, 'driver') on conflict do nothing;
end
$$;

create function public.driver_submit_for_review()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
  v_status public.driver_verification_status;
  v_missing text[];
begin
  select verification_status into v_status from public.driver_profiles where user_id = v_uid for update;
  if not found then
    perform private.fail('not_a_driver');
  end if;
  if v_status not in ('draft', 'rejected') then
    perform private.fail('invalid_verification_status', v_status::text);
  end if;

  v_missing := private.driver_missing_requirements(v_uid, false);
  if cardinality(v_missing) > 0 then
    perform private.fail('requirements_missing', array_to_string(v_missing, ','));
  end if;

  update public.driver_profiles
  set verification_status = 'pending_review', submitted_at = now(), review_note = null
  where user_id = v_uid;
end
$$;

-- What the driver still has to provide, for the onboarding checklist.
create function public.driver_onboarding_status()
returns table (verification_status public.driver_verification_status, missing text[], review_note text)
language sql
stable
security definer
set search_path = ''
as $$
  select dp.verification_status, private.driver_missing_requirements(dp.user_id, false), dp.review_note
  from public.driver_profiles dp
  where dp.user_id = private.uid()
$$;

-- ── Staff functions ─────────────────────────────────────────────────────────
create function public.admin_review_driver_document(p_document_id uuid, p_approve boolean, p_note text default null)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('drivers.verify');
  v_document public.driver_documents;
begin
  select * into v_document from public.driver_documents where id = p_document_id for update;
  if not found then
    perform private.fail('document_not_found');
  end if;
  if v_document.driver_id = v_actor then
    perform private.deny('cannot review your own documents');
  end if;
  if v_document.status <> 'pending' then
    perform private.fail('document_already_reviewed');
  end if;
  if not p_approve then
    perform private.require_reason(p_note);
  end if;

  update public.driver_documents
  set status = case when p_approve then 'approved' else 'rejected' end::public.document_status,
      reviewed_at = now(), reviewed_by = v_actor, review_note = nullif(btrim(p_note), '')
  where id = p_document_id;

  perform private.audit('driver.review_document', 'driver_documents', p_document_id::text,
    jsonb_build_object('status', 'pending'),
    jsonb_build_object('status', case when p_approve then 'approved' else 'rejected' end,
                       'driver_id', v_document.driver_id, 'document_type', v_document.document_type),
    p_note);
  perform private.notify(v_document.driver_id, 'driver.document_reviewed',
    jsonb_build_object('document_id', p_document_id, 'document_type', v_document.document_type, 'approved', p_approve));
end
$$;

create function public.admin_review_driver(
  p_driver_id uuid,
  p_decision public.driver_verification_status,
  p_note text default null
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('drivers.verify');
  v_old public.driver_verification_status;
  v_missing text[];
begin
  if p_driver_id = v_actor then
    perform private.deny('cannot review your own driver profile');
  end if;
  select verification_status into v_old from public.driver_profiles where user_id = p_driver_id for update;
  if not found then
    perform private.fail('driver_not_found');
  end if;

  if p_decision = 'approved' then
    if v_old not in ('pending_review', 'suspended') then
      perform private.fail('invalid_verification_status', v_old::text);
    end if;
    v_missing := private.driver_missing_requirements(p_driver_id, true);
    if cardinality(v_missing) > 0 then
      perform private.fail('requirements_not_approved', array_to_string(v_missing, ','));
    end if;
  elsif p_decision = 'rejected' then
    if v_old <> 'pending_review' then
      perform private.fail('invalid_verification_status', v_old::text);
    end if;
    perform private.require_reason(p_note);
  elsif p_decision = 'suspended' then
    if v_old not in ('approved', 'pending_review') then
      perform private.fail('invalid_verification_status', v_old::text);
    end if;
    perform private.require_reason(p_note);
  else
    perform private.fail('invalid_decision', 'Decide approved, rejected or suspended.');
  end if;

  update public.driver_profiles
  set verification_status = p_decision, reviewed_at = now(), reviewed_by = v_actor,
      review_note = nullif(btrim(p_note), '')
  where user_id = p_driver_id;

  perform private.audit('driver.review', 'driver_profiles', p_driver_id::text,
    jsonb_build_object('verification_status', v_old),
    jsonb_build_object('verification_status', p_decision), p_note);
  perform private.notify(p_driver_id, 'driver.verification_' || p_decision::text, '{}'::jsonb);
end
$$;

-- ── Row-level security ──────────────────────────────────────────────────────
alter table public.driver_profiles enable row level security;
alter table public.vehicles enable row level security;
alter table public.driver_documents enable row level security;

create policy driver_profiles_select_own on public.driver_profiles
  for select to authenticated using (user_id = (select auth.uid()));
create policy driver_profiles_select_staff on public.driver_profiles
  for select to authenticated using (private.has_permission((select auth.uid()), 'drivers.read'));
create policy driver_profiles_update_own on public.driver_profiles
  for update to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

create policy vehicles_select_own on public.vehicles
  for select to authenticated using (driver_id = (select auth.uid()));
create policy vehicles_select_staff on public.vehicles
  for select to authenticated using (private.has_permission((select auth.uid()), 'drivers.read'));
create policy vehicles_insert_own on public.vehicles
  for insert to authenticated with check (driver_id = (select auth.uid()));
create policy vehicles_update_own on public.vehicles
  for update to authenticated
  using (driver_id = (select auth.uid())) with check (driver_id = (select auth.uid()));

create policy driver_documents_select_own on public.driver_documents
  for select to authenticated using (driver_id = (select auth.uid()));
create policy driver_documents_select_staff on public.driver_documents
  for select to authenticated using (private.has_permission((select auth.uid()), 'drivers.read'));
-- The file must sit in the uploader's own folder of the private bucket.
create policy driver_documents_insert_own on public.driver_documents
  for insert to authenticated
  with check (
    driver_id = (select auth.uid())
    and storage_path like (select auth.uid())::text || '/%'
  );
-- A reviewed, approved document is evidence and stays. Pending or rejected ones can be withdrawn.
create policy driver_documents_delete_own_unapproved on public.driver_documents
  for delete to authenticated
  using (driver_id = (select auth.uid()) and status <> 'approved');

-- ── Privileges ──────────────────────────────────────────────────────────────
-- Verification status, review fields and ratings are never client-writable.
grant select on public.driver_profiles, public.vehicles, public.driver_documents to authenticated;
grant update (license_number, license_country, license_expires_on) on public.driver_profiles to authenticated;
grant insert (registration_number, make, model, color, model_year, vin, category, seats)
  on public.vehicles to authenticated;
grant update (registration_number, make, model, color, model_year, vin, category, seats, is_active)
  on public.vehicles to authenticated;
grant insert (document_type, storage_path, expires_on) on public.driver_documents to authenticated;
grant delete on public.driver_documents to authenticated;

grant execute on function
  public.become_driver(),
  public.driver_submit_for_review(),
  public.driver_onboarding_status(),
  public.admin_review_driver_document(uuid, boolean, text),
  public.admin_review_driver(uuid, public.driver_verification_status, text)
to authenticated;

-- ── Storage: private bucket for verification documents ─────────────────────
-- Object names are `<user id>/<file>`. Drivers can add and read files in their
-- own folder only; staff need drivers.read to open them. Nobody can overwrite.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('driver-documents', 'driver-documents', false, 10485760,
        array['image/jpeg', 'image/png', 'image/webp', 'application/pdf'])
on conflict (id) do nothing;

create policy driver_documents_upload_own on storage.objects
  for insert to authenticated
  with check (
    bucket_id = 'driver-documents'
    and (storage.foldername(name))[1] = (select auth.uid())::text
  );

create policy driver_documents_read_own on storage.objects
  for select to authenticated
  using (
    bucket_id = 'driver-documents'
    and (storage.foldername(name))[1] = (select auth.uid())::text
  );

create policy driver_documents_read_staff on storage.objects
  for select to authenticated
  using (
    bucket_id = 'driver-documents'
    and private.has_permission((select auth.uid()), 'drivers.read')
  );
