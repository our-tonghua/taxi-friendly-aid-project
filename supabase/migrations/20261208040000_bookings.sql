-- Bookings: the ride record, its state machine and its event log.
--
-- Clients have no INSERT, UPDATE or DELETE privilege on these tables. Every
-- change goes through a function, and two triggers make the rules hold even
-- if a function has a bug: one rejects any status transition that is not in
-- the state machine and freezes closed bookings, the other appends every
-- status change to an immutable event log.

create type public.booking_status as enum (
  'searching', 'accepted', 'driver_arrived', 'in_progress', 'completed', 'cancelled', 'expired'
);
create type public.booking_actor as enum ('passenger', 'driver', 'staff', 'system');

create table public.bookings (
  id uuid primary key default gen_random_uuid(),
  passenger_id uuid not null references public.profiles (id) on delete restrict,
  driver_id uuid references public.driver_profiles (user_id) on delete restrict,
  vehicle_id uuid references public.vehicles (id) on delete restrict,
  fare_estimate_id uuid not null references public.fare_estimates (id) on delete restrict,
  client_request_id uuid not null,
  status public.booking_status not null default 'searching',
  vehicle_category public.vehicle_category not null,
  pickup_location extensions.geography(Point, 4326) not null,
  pickup_address text not null,
  dropoff_location extensions.geography(Point, 4326) not null,
  dropoff_address text not null,
  route_label text not null,
  route_polyline text,
  route_distance_m integer not null check (route_distance_m > 0),
  route_duration_s integer not null check (route_duration_s > 0),
  currency char(3) not null,
  estimated_fare bigint not null check (estimated_fare > 0),
  proposed_fare bigint check (proposed_fare is null or proposed_fare > 0),
  agreed_fare bigint not null check (agreed_fare > 0),
  final_fare bigint check (final_fare is null or final_fare >= 0),
  payment_breakdown jsonb,
  use_reward_credits boolean not null default true,
  dispatch_round integer not null default 0,
  search_expires_at timestamptz not null,
  requested_at timestamptz not null default now(),
  accepted_at timestamptz,
  driver_arrived_at timestamptz,
  started_at timestamptz,
  completed_at timestamptz,
  cancelled_at timestamptz,
  cancelled_by public.booking_actor,
  cancellation_reason text,
  cancellation_fee bigint not null default 0 check (cancellation_fee >= 0),
  expiry_reason text,
  updated_at timestamptz not null default now(),
  -- A retried request with the same client id returns the same booking.
  unique (passenger_id, client_request_id),
  constraint driver_matches_status check (
    case
      when status in ('searching', 'expired') then driver_id is null
      when status = 'cancelled' then true
      else driver_id is not null and vehicle_id is not null
    end
  ),
  constraint completed_has_final_fare check (status <> 'completed' or (final_fare is not null and completed_at is not null)),
  constraint cancelled_has_details check (status <> 'cancelled' or (cancelled_at is not null and cancelled_by is not null))
);
comment on column public.bookings.agreed_fare is
  'What the passenger agreed to pay before waiting charges: the proposed fare if one was made, otherwise the estimate.';

-- One ride at a time for each party. These indexes are also the last line of
-- defense against duplicate requests and against a driver holding two rides.
create unique index bookings_one_active_per_passenger on public.bookings (passenger_id)
  where status in ('searching', 'accepted', 'driver_arrived', 'in_progress');
create unique index bookings_one_active_per_driver on public.bookings (driver_id)
  where status in ('accepted', 'driver_arrived', 'in_progress');
create index bookings_passenger_idx on public.bookings (passenger_id, requested_at desc);
create index bookings_driver_idx on public.bookings (driver_id, requested_at desc) where driver_id is not null;
create index bookings_searching_idx on public.bookings (requested_at) where status = 'searching';

alter table public.driver_status
  add constraint driver_status_current_booking_fkey
  foreign key (current_booking_id) references public.bookings (id) on delete restrict;
alter table public.fare_estimates
  add constraint fare_estimates_booking_fkey
  foreign key (booking_id) references public.bookings (id) on delete restrict;

create table public.booking_events (
  id uuid primary key default gen_random_uuid(),
  booking_id uuid not null references public.bookings (id) on delete restrict,
  event_type text not null check (event_type ~ '^[a-z_]+$'),
  from_status public.booking_status,
  to_status public.booking_status,
  actor_id uuid references public.profiles (id) on delete restrict,
  data jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);
create index booking_events_booking_idx on public.booking_events (booking_id, created_at);

create trigger booking_events_immutable before update or delete on public.booking_events
  for each row execute function private.reject_mutation();
create trigger booking_events_no_truncate before truncate on public.booking_events
  for each statement execute function private.reject_mutation();
create trigger bookings_no_delete before delete on public.bookings
  for each row execute function private.reject_mutation();
create trigger bookings_no_truncate before truncate on public.bookings
  for each statement execute function private.reject_mutation();

-- ── State machine ───────────────────────────────────────────────────────────
create function private.enforce_booking_state_machine()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if old.status in ('completed', 'cancelled', 'expired') then
    raise exception 'booking_closed' using
      errcode = 'P0001', detail = 'A finished booking is a permanent record and cannot be changed.';
  end if;

  if new.status is distinct from old.status and not (
       (old.status = 'searching' and new.status in ('accepted', 'cancelled', 'expired'))
    or (old.status = 'accepted' and new.status in ('driver_arrived', 'searching', 'cancelled'))
    or (old.status = 'driver_arrived' and new.status in ('in_progress', 'searching', 'cancelled'))
    or (old.status = 'in_progress' and new.status in ('completed', 'cancelled'))
  ) then
    raise exception 'invalid_status_transition' using
      errcode = 'P0001', detail = format('%s -> %s', old.status, new.status);
  end if;

  if (new.passenger_id, new.client_request_id, new.requested_at, new.currency, new.vehicle_category)
     is distinct from (old.passenger_id, old.client_request_id, old.requested_at, old.currency, old.vehicle_category)
     or not extensions.st_equals(new.pickup_location::extensions.geometry, old.pickup_location::extensions.geometry) then
    raise exception 'booking_field_immutable' using errcode = 'P0001';
  end if;

  new.updated_at := now();
  return new;
end
$$;

create trigger bookings_state_machine
  before update on public.bookings
  for each row execute function private.enforce_booking_state_machine();

create function private.log_booking_status_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op = 'INSERT' then
    insert into public.booking_events (booking_id, event_type, to_status, actor_id)
    values (new.id, 'created', new.status, auth.uid());
  elsif new.status is distinct from old.status then
    insert into public.booking_events (booking_id, event_type, from_status, to_status, actor_id, data)
    values (new.id, 'status_changed', old.status, new.status, auth.uid(),
            jsonb_strip_nulls(jsonb_build_object(
              'driver_id', coalesce(new.driver_id, old.driver_id),
              'cancelled_by', new.cancelled_by,
              'reason', coalesce(new.cancellation_reason, new.expiry_reason))));
  end if;
  return new;
end
$$;

create trigger bookings_log_status
  after insert or update on public.bookings
  for each row execute function private.log_booking_status_change();

create function private.log_booking_event(p_booking_id uuid, p_event_type text, p_data jsonb default '{}'::jsonb)
returns void
language sql
security definer
set search_path = ''
as $$
  insert into public.booking_events (booking_id, event_type, actor_id, data)
  values (p_booking_id, p_event_type, auth.uid(), coalesce(p_data, '{}'::jsonb))
$$;

-- ── Visibility ──────────────────────────────────────────────────────────────
create function private.is_booking_party(p_booking_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.bookings
    where id = p_booking_id and (passenger_id = auth.uid() or driver_id = auth.uid())
  )
$$;

-- The other party's contact card. Phone numbers are shared only while the
-- booking is active; afterwards the parties reach each other through support.
create function public.booking_parties(p_booking_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
  v_booking public.bookings;
  v_active boolean;
begin
  select * into v_booking from public.bookings where id = p_booking_id;
  if not found or (v_booking.passenger_id <> v_uid and v_booking.driver_id is distinct from v_uid
                   and not private.has_permission(v_uid, 'bookings.read')) then
    perform private.fail('booking_not_found');
  end if;
  v_active := v_booking.status in ('accepted', 'driver_arrived', 'in_progress');

  return jsonb_build_object(
    'passenger', (
      select jsonb_build_object(
        'name', split_part(p.full_name, ' ', 1),
        'avatar_path', p.avatar_path,
        'phone', case when v_active then p.phone end)
      from public.profiles p where p.id = v_booking.passenger_id),
    'driver', (
      select jsonb_build_object(
        'name', split_part(p.full_name, ' ', 1),
        'avatar_path', p.avatar_path,
        'phone', case when v_active then p.phone end,
        'rating_average', dp.rating_average,
        'rating_count', dp.rating_count,
        'vehicle', (select jsonb_build_object(
                      'make', v.make, 'model', v.model, 'color', v.color,
                      'registration_number', v.registration_number, 'category', v.category)
                    from public.vehicles v where v.id = v_booking.vehicle_id))
      from public.profiles p
      join public.driver_profiles dp on dp.user_id = p.id
      where p.id = v_booking.driver_id));
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.bookings enable row level security;
alter table public.booking_events enable row level security;

create policy bookings_select_passenger on public.bookings
  for select to authenticated using (passenger_id = (select auth.uid()));
create policy bookings_select_driver on public.bookings
  for select to authenticated using (driver_id = (select auth.uid()));
create policy bookings_select_staff on public.bookings
  for select to authenticated using (private.has_permission((select auth.uid()), 'bookings.read'));

create policy booking_events_select_party on public.booking_events
  for select to authenticated using (private.is_booking_party(booking_id));
create policy booking_events_select_staff on public.booking_events
  for select to authenticated using (private.has_permission((select auth.uid()), 'bookings.read'));

-- The exact position of one driver, for the passenger of that driver's active ride only.
create policy driver_locations_select_active_passenger on public.driver_locations
  for select to authenticated
  using (
    exists (
      select 1 from public.bookings b
      where b.driver_id = driver_locations.driver_id
        and b.passenger_id = (select auth.uid())
        and b.status in ('accepted', 'driver_arrived', 'in_progress')
    )
  );

grant select on public.bookings, public.booking_events to authenticated;
grant execute on function private.is_booking_party(uuid) to authenticated;
grant execute on function public.booking_parties(uuid) to authenticated;

alter publication supabase_realtime add table public.bookings, public.driver_locations;
