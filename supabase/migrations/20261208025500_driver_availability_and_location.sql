-- Driver availability and location.
--
-- Location is personal data, so the rules are strict:
--   * a position is accepted only while the driver is available or on a ride;
--   * only the latest position is kept, and it is deleted when the driver
--     goes unavailable;
--   * clients cannot read the table. Passengers looking at the map get coarse,
--     anonymous points; the exact position of one driver is visible only to
--     the passenger of that driver's active booking (policy added with bookings).

insert into private.settings (key, value, description) values
  ('driver.location_stale_seconds', '60',
   'A driver whose last position is older than this is not shown on the map or offered rides.'),
  ('driver.location_min_interval_ms', '1000',
   'Position updates arriving faster than this are ignored.'),
  ('map.nearby_radius_m', '3000', 'Largest radius a passenger can query for nearby drivers.'),
  ('map.nearby_limit', '20', 'Largest number of nearby drivers returned to a passenger.');

create table public.driver_status (
  driver_id uuid primary key references public.driver_profiles (user_id) on delete restrict,
  is_available boolean not null default false,
  available_since timestamptz,
  current_booking_id uuid,
  last_seen_at timestamptz,
  updated_at timestamptz not null default now(),
  -- A driver on a ride is busy, not available for new offers.
  constraint available_xor_busy check (not (is_available and current_booking_id is not null)),
  constraint available_since_matches check (is_available = (available_since is not null))
);
comment on column public.driver_status.current_booking_id is
  'The ride this driver is assigned to. The foreign key is added with the bookings table.';

create trigger driver_status_set_updated_at
  before update on public.driver_status
  for each row execute function private.set_updated_at();

create table public.driver_locations (
  driver_id uuid primary key references public.driver_profiles (user_id) on delete cascade,
  location extensions.geography(Point, 4326) not null,
  heading_deg smallint check (heading_deg is null or heading_deg between 0 and 359),
  speed_mps real check (speed_mps is null or speed_mps between 0 and 100),
  accuracy_m real check (accuracy_m is null or accuracy_m >= 0),
  recorded_at timestamptz not null default now()
);
create index driver_locations_location_idx on public.driver_locations using gist (location);

-- Every driver profile has a status row.
create function private.create_driver_status()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into public.driver_status (driver_id) values (new.user_id) on conflict do nothing;
  return new;
end
$$;

create trigger driver_profiles_create_status
  after insert on public.driver_profiles
  for each row execute function private.create_driver_status();

insert into public.driver_status (driver_id)
select user_id from public.driver_profiles
on conflict do nothing;

-- Losing eligibility takes a driver off the road immediately: when the profile
-- stops being approved, or the account stops being active, availability and
-- the stored position are cleared in the same transaction.
create function private.force_driver_unavailable(p_driver_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.driver_status
  set is_available = false, available_since = null
  where driver_id = p_driver_id and is_available;

  delete from public.driver_locations l
  where l.driver_id = p_driver_id
    and not exists (
      select 1 from public.driver_status s
      where s.driver_id = p_driver_id and s.current_booking_id is not null
    );
end
$$;

create function private.on_driver_verification_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if old.verification_status = 'approved' and new.verification_status <> 'approved' then
    perform private.force_driver_unavailable(new.user_id);
  end if;
  return new;
end
$$;

-- Not `UPDATE OF verification_status`: the status can also be changed by the
-- re-verification BEFORE trigger, which a column-specific trigger would miss.
create trigger driver_profiles_unavailable_when_unverified
  after update on public.driver_profiles
  for each row
  when (old.verification_status is distinct from new.verification_status)
  execute function private.on_driver_verification_change();

create function private.on_account_status_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if old.status = 'active' and new.status <> 'active' then
    perform private.force_driver_unavailable(new.id);
  end if;
  return new;
end
$$;

create trigger profiles_unavailable_when_inactive
  after update on public.profiles
  for each row
  when (old.status is distinct from new.status)
  execute function private.on_account_status_change();

-- ── Driver functions ────────────────────────────────────────────────────────
create function public.driver_set_availability(p_available boolean)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
  v_status public.driver_status;
  v_reason text;
begin
  select * into v_status from public.driver_status where driver_id = v_uid for update;
  if not found then
    perform private.fail('not_a_driver');
  end if;

  if p_available then
    v_reason := private.driver_ineligibility(v_uid);
    if v_reason is not null then
      perform private.fail(v_reason);
    end if;
    if v_status.current_booking_id is not null then
      perform private.fail('ride_in_progress', 'Finish or cancel the current ride first.');
    end if;
    update public.driver_status
    set is_available = true, available_since = coalesce(available_since, now()), last_seen_at = now()
    where driver_id = v_uid;
  else
    update public.driver_status
    set is_available = false, available_since = null
    where driver_id = v_uid;
    -- Keep the position only while it is needed for a ride in progress.
    if v_status.current_booking_id is null then
      delete from public.driver_locations where driver_id = v_uid;
    end if;
  end if;
end
$$;

-- Returns true when the position was stored, false when it was dropped for
-- arriving too soon after the previous one.
create function public.driver_update_location(
  p_latitude double precision,
  p_longitude double precision,
  p_heading_deg integer default null,
  p_speed_mps real default null,
  p_accuracy_m real default null
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
  v_status public.driver_status;
  v_last timestamptz;
begin
  if p_latitude is null or p_longitude is null
     or p_latitude not between -90 and 90 or p_longitude not between -180 and 180 then
    perform private.fail('invalid_coordinates');
  end if;

  select * into v_status from public.driver_status where driver_id = v_uid;
  if not found then
    perform private.fail('not_a_driver');
  end if;
  -- The server, not the app, decides when location may be collected.
  if not v_status.is_available and v_status.current_booking_id is null then
    perform private.fail('location_not_expected', 'Go available or start a ride before sending positions.');
  end if;
  if not private.is_active(v_uid) then
    perform private.fail('account_not_active');
  end if;

  select recorded_at into v_last from public.driver_locations where driver_id = v_uid;
  if v_last is not null
     and clock_timestamp() - v_last < make_interval(secs => private.setting_int('driver.location_min_interval_ms') / 1000.0) then
    return false;
  end if;

  insert into public.driver_locations (driver_id, location, heading_deg, speed_mps, accuracy_m, recorded_at)
  values (
    v_uid,
    extensions.st_setsrid(extensions.st_makepoint(p_longitude, p_latitude), 4326)::extensions.geography,
    case when p_heading_deg is null then null else ((p_heading_deg % 360) + 360) % 360 end,
    p_speed_mps, p_accuracy_m, clock_timestamp()
  )
  on conflict (driver_id) do update
  set location = excluded.location, heading_deg = excluded.heading_deg, speed_mps = excluded.speed_mps,
      accuracy_m = excluded.accuracy_m, recorded_at = excluded.recorded_at;

  update public.driver_status set last_seen_at = clock_timestamp() where driver_id = v_uid;
  return true;
end
$$;

-- ── Passenger map ───────────────────────────────────────────────────────────
-- Coarse, anonymous markers for the map: no driver identity, coordinates
-- rounded to roughly 100 m, radius and count capped by settings. Only drivers
-- who could actually take a ride right now are included.
create function public.nearby_drivers(
  p_latitude double precision,
  p_longitude double precision,
  p_radius_m integer default null
)
returns table (latitude double precision, longitude double precision, heading_deg smallint, category public.vehicle_category)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
  v_origin extensions.geography;
  v_radius integer := least(coalesce(p_radius_m, private.setting_int('map.nearby_radius_m')),
                            private.setting_int('map.nearby_radius_m'));
begin
  if p_latitude is null or p_longitude is null
     or p_latitude not between -90 and 90 or p_longitude not between -180 and 180 then
    perform private.fail('invalid_coordinates');
  end if;
  v_origin := extensions.st_setsrid(extensions.st_makepoint(p_longitude, p_latitude), 4326)::extensions.geography;

  return query
  select round(extensions.st_y(l.location::extensions.geometry)::numeric, 3)::double precision,
         round(extensions.st_x(l.location::extensions.geometry)::numeric, 3)::double precision,
         l.heading_deg,
         v.category
  from public.driver_locations l
  join public.driver_status s on s.driver_id = l.driver_id
  join public.vehicles v on v.driver_id = l.driver_id and v.is_active
  where s.is_available
    and l.driver_id <> v_uid
    and l.recorded_at > now() - make_interval(secs => private.setting_int('driver.location_stale_seconds'))
    and private.driver_ineligibility(l.driver_id) is null
    and extensions.st_dwithin(l.location, v_origin, greatest(v_radius, 0))
  order by extensions.st_distance(l.location, v_origin)
  limit private.setting_int('map.nearby_limit');
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.driver_status enable row level security;
alter table public.driver_locations enable row level security;

create policy driver_status_select_own on public.driver_status
  for select to authenticated using (driver_id = (select auth.uid()));
create policy driver_status_select_staff on public.driver_status
  for select to authenticated using (private.has_permission((select auth.uid()), 'drivers.read'));

-- A driver may read back their own stored position. No other policy exists yet,
-- so nobody else can read any position directly.
create policy driver_locations_select_own on public.driver_locations
  for select to authenticated using (driver_id = (select auth.uid()));

grant select on public.driver_status, public.driver_locations to authenticated;

grant execute on function
  public.driver_set_availability(boolean),
  public.driver_update_location(double precision, double precision, integer, real, real),
  public.nearby_drivers(double precision, double precision, integer)
to authenticated;
