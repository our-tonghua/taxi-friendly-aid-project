-- Fare engine: configurable pricing rules, one pricing function, and
-- server-created estimates.
--
-- A client never supplies a distance, a duration or a price. The estimate-fare
-- edge function asks Google Routes for route options with a server-side key
-- and stores a priced estimate per option; a booking must then reference one
-- of the caller's own unexpired estimates. All amounts are integers in minor
-- currency units.
--
-- No rule is seeded: pricing is a business decision made by staff with
-- pricing.manage, and every change is audited.

create type public.surcharge_kind as enum ('multiplier', 'flat');

insert into private.settings (key, value, description) values
  ('fare.estimate_ttl_seconds', '300', 'How long a fare estimate can be booked.'),
  ('fare.proposed_min_percent', '70', 'Lowest fare a passenger may propose, as a percentage of the estimate.'),
  ('fare.proposed_max_percent', '300', 'Highest fare a passenger may propose, as a percentage of the estimate.'),
  ('fare.max_route_distance_m', '300000', 'Longest route that can be estimated.');

create table public.fare_rules (
  id uuid primary key default gen_random_uuid(),
  vehicle_category public.vehicle_category not null,
  currency char(3) not null check (currency ~ '^[A-Z]{3}$'),
  base_fare bigint not null check (base_fare >= 0),
  per_km bigint not null check (per_km >= 0),
  per_minute bigint not null check (per_minute >= 0),
  minimum_fare bigint not null check (minimum_fare > 0),
  booking_fee bigint not null default 0 check (booking_fee >= 0),
  free_waiting_seconds integer not null default 180 check (free_waiting_seconds >= 0),
  waiting_per_minute bigint not null default 0 check (waiting_per_minute >= 0),
  cancellation_fee bigint not null default 0 check (cancellation_fee >= 0),
  cancellation_grace_seconds integer not null default 120 check (cancellation_grace_seconds >= 0),
  is_active boolean not null default true,
  created_by uuid default auth.uid() references public.profiles (id) on delete set null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create unique index fare_rules_one_active_per_category
  on public.fare_rules (vehicle_category, currency) where is_active;

create table public.fare_surcharges (
  id uuid primary key default gen_random_uuid(),
  fare_rule_id uuid not null references public.fare_rules (id) on delete cascade,
  code text not null check (code ~ '^[a-z_]{2,30}$'),
  label text not null check (char_length(btrim(label)) between 1 and 60),
  kind public.surcharge_kind not null,
  multiplier numeric(4, 2),
  flat_amount bigint,
  days_of_week smallint[] not null default '{0,1,2,3,4,5,6}',
  starts_local time not null default '00:00',
  ends_local time not null default '00:00',
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (fare_rule_id, code),
  constraint amount_matches_kind check (
    (kind = 'multiplier' and multiplier > 1 and multiplier <= 5 and flat_amount is null)
    or (kind = 'flat' and flat_amount > 0 and multiplier is null)
  ),
  constraint days_valid check (cardinality(days_of_week) between 1 and 7 and days_of_week <@ '{0,1,2,3,4,5,6}'::smallint[])
);
comment on column public.fare_surcharges.days_of_week is '0 = Sunday … 6 = Saturday, in the platform time zone.';
comment on column public.fare_surcharges.ends_local is
  'End of the window, exclusive. Equal to starts_local means all day; earlier than starts_local means the window crosses midnight.';

create trigger fare_rules_set_updated_at before update on public.fare_rules
  for each row execute function private.set_updated_at();
create trigger fare_surcharges_set_updated_at before update on public.fare_surcharges
  for each row execute function private.set_updated_at();
create trigger fare_rules_audit after insert or update or delete on public.fare_rules
  for each row execute function private.audit_row_change();
create trigger fare_surcharges_audit after insert or update or delete on public.fare_surcharges
  for each row execute function private.audit_row_change();

-- ── The pricing function ────────────────────────────────────────────────────
--   subtotal = base + per_km × km + per_minute × minutes
--   total    = max(minimum_fare, subtotal + surcharges + booking_fee)
-- Traffic is reflected through p_duration_s: callers pass the traffic-aware
-- duration when they have one. The returned breakdown is what the passenger is
-- shown, and it embeds the waiting and cancellation terms so that later rule
-- changes cannot alter a fare that was already agreed.
create function private.compute_fare(
  p_category public.vehicle_category,
  p_distance_m integer,
  p_duration_s integer,
  p_at timestamptz default now()
)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_rule public.fare_rules;
  v_local timestamp := p_at at time zone private.setting_text('platform.timezone');
  v_day smallint := extract(dow from v_local)::smallint;
  v_time time := v_local::time;
  v_distance_charge bigint;
  v_time_charge bigint;
  v_subtotal bigint;
  v_surcharges jsonb := '[]'::jsonb;
  v_surcharge_total bigint := 0;
  v_amount bigint;
  v_total bigint;
  v_surcharge record;
begin
  if p_distance_m is null or p_distance_m <= 0 or p_duration_s is null or p_duration_s <= 0 then
    perform private.fail('invalid_route');
  end if;

  select * into v_rule from public.fare_rules
  where vehicle_category = p_category and is_active and currency = private.setting_text('platform.currency');
  if not found then
    perform private.fail('no_fare_rule', p_category::text);
  end if;

  v_distance_charge := round(v_rule.per_km * p_distance_m / 1000.0);
  v_time_charge := round(v_rule.per_minute * p_duration_s / 60.0);
  v_subtotal := v_rule.base_fare + v_distance_charge + v_time_charge;

  for v_surcharge in
    select s.code, s.label, s.kind, s.multiplier, s.flat_amount
    from public.fare_surcharges s
    where s.fare_rule_id = v_rule.id
      and s.is_active
      and v_day = any (s.days_of_week)
      and case
            when s.starts_local = s.ends_local then true
            when s.starts_local < s.ends_local then v_time >= s.starts_local and v_time < s.ends_local
            else v_time >= s.starts_local or v_time < s.ends_local
          end
    order by s.code
  loop
    v_amount := case v_surcharge.kind
                  when 'multiplier' then round(v_subtotal * (v_surcharge.multiplier - 1))
                  else v_surcharge.flat_amount
                end;
    v_surcharge_total := v_surcharge_total + v_amount;
    v_surcharges := v_surcharges || jsonb_build_object(
      'code', v_surcharge.code, 'label', v_surcharge.label, 'amount', v_amount);
  end loop;

  v_total := v_subtotal + v_surcharge_total + v_rule.booking_fee;

  return jsonb_build_object(
    'fare_rule_id', v_rule.id,
    'currency', v_rule.currency,
    'vehicle_category', p_category,
    'distance_m', p_distance_m,
    'duration_s', p_duration_s,
    'base_fare', v_rule.base_fare,
    'distance_charge', v_distance_charge,
    'time_charge', v_time_charge,
    'surcharges', v_surcharges,
    'booking_fee', v_rule.booking_fee,
    'minimum_fare', v_rule.minimum_fare,
    'minimum_applied', v_total < v_rule.minimum_fare,
    'total', greatest(v_total, v_rule.minimum_fare),
    'terms', jsonb_build_object(
      'free_waiting_seconds', v_rule.free_waiting_seconds,
      'waiting_per_minute', v_rule.waiting_per_minute,
      'cancellation_fee', v_rule.cancellation_fee,
      'cancellation_grace_seconds', v_rule.cancellation_grace_seconds));
end
$$;

-- ── Estimates ───────────────────────────────────────────────────────────────
create table public.fare_estimates (
  id uuid primary key default gen_random_uuid(),
  passenger_id uuid not null references public.profiles (id) on delete restrict,
  vehicle_category public.vehicle_category not null,
  pickup_location extensions.geography(Point, 4326) not null,
  pickup_address text not null check (char_length(pickup_address) between 1 and 300),
  dropoff_location extensions.geography(Point, 4326) not null,
  dropoff_address text not null check (char_length(dropoff_address) between 1 and 300),
  route_label text not null check (route_label in ('only', 'fastest', 'shortest', 'fastest_and_shortest', 'alternative')),
  route_polyline text,
  distance_m integer not null check (distance_m > 0),
  duration_s integer not null check (duration_s > 0),
  traffic_aware boolean not null default false,
  breakdown jsonb not null,
  total bigint not null check (total > 0),
  currency char(3) not null,
  expires_at timestamptz not null,
  booking_id uuid,
  created_at timestamptz not null default now()
);
comment on column public.fare_estimates.route_label is
  'Assigned by comparing the returned alternatives: a route is called fastest or shortest only when it measured so. A single route is labelled "only".';
create index fare_estimates_passenger_idx on public.fare_estimates (passenger_id, created_at desc);

create function private.point(p_place jsonb)
returns extensions.geography
language plpgsql
immutable
set search_path = ''
as $$
declare
  v_latitude double precision := (p_place ->> 'latitude')::double precision;
  v_longitude double precision := (p_place ->> 'longitude')::double precision;
begin
  if v_latitude is null or v_longitude is null
     or v_latitude not between -90 and 90 or v_longitude not between -180 and 180 then
    raise exception 'invalid_coordinates' using errcode = 'P0001';
  end if;
  return extensions.st_setsrid(extensions.st_makepoint(v_longitude, v_latitude), 4326)::extensions.geography;
end
$$;

-- Called by the estimate-fare edge function after it has authenticated the
-- passenger and fetched routes from Google.
--   p_pickup, p_dropoff: {"latitude": .., "longitude": .., "address": ".."}
--   p_routes: [{"distance_m": .., "duration_s": .., "traffic_aware": bool, "polyline": ".."}]
create function public.service_create_fare_estimates(
  p_passenger_id uuid,
  p_category public.vehicle_category,
  p_pickup jsonb,
  p_dropoff jsonb,
  p_routes jsonb
)
returns setof public.fare_estimates
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_route_count integer := coalesce(jsonb_array_length(p_routes), 0);
  v_min_distance integer;
  v_min_duration integer;
  v_route record;
  v_breakdown jsonb;
  v_label text;
begin
  if not private.is_active(p_passenger_id) then
    perform private.fail('account_not_active');
  end if;
  if v_route_count not between 1 and 5 then
    perform private.fail('invalid_route', 'Between one and five route options are required.');
  end if;

  -- Old unused quotes are of no further use; removing them also bounds how many a caller can accumulate.
  delete from public.fare_estimates
  where passenger_id = p_passenger_id and booking_id is null and expires_at <= now();
  if (select count(*) from public.fare_estimates
      where passenger_id = p_passenger_id and booking_id is null) > 30 then
    perform private.fail('too_many_estimates', 'Wait for earlier estimates to expire.');
  end if;

  select min((r ->> 'distance_m')::integer), min((r ->> 'duration_s')::integer)
  into v_min_distance, v_min_duration
  from jsonb_array_elements(p_routes) r;

  for v_route in
    select (r ->> 'distance_m')::integer as distance_m,
           (r ->> 'duration_s')::integer as duration_s,
           coalesce((r ->> 'traffic_aware')::boolean, false) as traffic_aware,
           r ->> 'polyline' as polyline
    from jsonb_array_elements(p_routes) r
  loop
    if v_route.distance_m > private.setting_int('fare.max_route_distance_m') then
      perform private.fail('route_too_long');
    end if;
    v_breakdown := private.compute_fare(p_category, v_route.distance_m, v_route.duration_s);
    v_label := case
      when v_route_count = 1 then 'only'
      when v_route.duration_s = v_min_duration and v_route.distance_m = v_min_distance then 'fastest_and_shortest'
      when v_route.duration_s = v_min_duration then 'fastest'
      when v_route.distance_m = v_min_distance then 'shortest'
      else 'alternative'
    end;

    return query
    insert into public.fare_estimates
      (passenger_id, vehicle_category, pickup_location, pickup_address, dropoff_location, dropoff_address,
       route_label, route_polyline, distance_m, duration_s, traffic_aware, breakdown, total, currency, expires_at)
    values
      (p_passenger_id, p_category,
       private.point(p_pickup), btrim(p_pickup ->> 'address'),
       private.point(p_dropoff), btrim(p_dropoff ->> 'address'),
       v_label, v_route.polyline, v_route.distance_m, v_route.duration_s, v_route.traffic_aware,
       v_breakdown, (v_breakdown ->> 'total')::bigint, v_breakdown ->> 'currency',
       now() + make_interval(secs => private.setting_int('fare.estimate_ttl_seconds')))
    returning *;
  end loop;
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.fare_rules enable row level security;
alter table public.fare_surcharges enable row level security;
alter table public.fare_estimates enable row level security;

-- Pricing is public to signed-in users: transparency is a requirement.
create policy fare_rules_select_active on public.fare_rules
  for select to authenticated using (is_active or private.has_permission((select auth.uid()), 'pricing.manage'));
create policy fare_rules_insert_managers on public.fare_rules
  for insert to authenticated with check (private.has_permission((select auth.uid()), 'pricing.manage'));
create policy fare_rules_update_managers on public.fare_rules
  for update to authenticated
  using (private.has_permission((select auth.uid()), 'pricing.manage'))
  with check (private.has_permission((select auth.uid()), 'pricing.manage'));

create policy fare_surcharges_select_all on public.fare_surcharges
  for select to authenticated using (true);
create policy fare_surcharges_insert_managers on public.fare_surcharges
  for insert to authenticated with check (private.has_permission((select auth.uid()), 'pricing.manage'));
create policy fare_surcharges_update_managers on public.fare_surcharges
  for update to authenticated
  using (private.has_permission((select auth.uid()), 'pricing.manage'))
  with check (private.has_permission((select auth.uid()), 'pricing.manage'));
create policy fare_surcharges_delete_managers on public.fare_surcharges
  for delete to authenticated using (private.has_permission((select auth.uid()), 'pricing.manage'));

create policy fare_estimates_select_own on public.fare_estimates
  for select to authenticated using (passenger_id = (select auth.uid()));
create policy fare_estimates_select_staff on public.fare_estimates
  for select to authenticated using (private.has_permission((select auth.uid()), 'bookings.read'));

grant select on public.fare_rules, public.fare_surcharges, public.fare_estimates to authenticated;
grant insert (vehicle_category, currency, base_fare, per_km, per_minute, minimum_fare, booking_fee,
              free_waiting_seconds, waiting_per_minute, cancellation_fee, cancellation_grace_seconds, is_active)
  on public.fare_rules to authenticated;
grant update (base_fare, per_km, per_minute, minimum_fare, booking_fee,
              free_waiting_seconds, waiting_per_minute, cancellation_fee, cancellation_grace_seconds, is_active)
  on public.fare_rules to authenticated;
grant insert (fare_rule_id, code, label, kind, multiplier, flat_amount, days_of_week, starts_local, ends_local, is_active)
  on public.fare_surcharges to authenticated;
grant update (label, kind, multiplier, flat_amount, days_of_week, starts_local, ends_local, is_active)
  on public.fare_surcharges to authenticated;
grant delete on public.fare_surcharges to authenticated;
