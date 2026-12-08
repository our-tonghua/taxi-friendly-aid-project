-- Dispatch: requesting a ride, offering it to nearby drivers, and assigning it
-- to exactly one of them.
--
-- Locking discipline (every function follows it, which is what rules out
-- deadlocks between them): lock the booking row first, then offers, then
-- driver status. The booking row lock is the serialization point for
-- acceptance: competing drivers queue on it, and all but the first find the
-- booking no longer `searching`.

create type public.offer_status as enum ('pending', 'accepted', 'declined', 'expired', 'superseded');

insert into private.settings (key, value, description) values
  ('booking.search_timeout_seconds', '180', 'How long a booking looks for a driver before it expires.'),
  ('dispatch.offer_ttl_seconds', '20', 'How long a driver has to answer an offer.'),
  ('dispatch.batch_size', '3', 'How many drivers are offered a booking in one round.'),
  ('dispatch.base_radius_m', '3000', 'Search radius of the first round. Round n searches n times this, up to the maximum.'),
  ('dispatch.max_radius_m', '10000', 'Largest search radius.'),
  ('dispatch.decline_cooldown_seconds', '600',
   'After declining or cancelling, a driver receives no requests from that passenger for this long.'),
  ('dispatch.rating_weight_m', '150', 'Ranking: metres of distance that one rating point is worth.'),
  ('dispatch.idle_weight_m_per_minute', '20', 'Ranking: metres of distance credited per minute spent waiting (capped at 10 minutes).'),
  ('dispatch.driver_silence_seconds', '120',
   'An assigned driver who sends no position for this long before pickup is treated as disconnected.');

create table public.booking_offers (
  id uuid primary key default gen_random_uuid(),
  booking_id uuid not null references public.bookings (id) on delete restrict,
  driver_id uuid not null references public.driver_profiles (user_id) on delete restrict,
  round integer not null check (round > 0),
  status public.offer_status not null default 'pending',
  distance_m integer not null check (distance_m >= 0),
  offered_at timestamptz not null default now(),
  expires_at timestamptz not null,
  responded_at timestamptz,
  -- A driver is offered a given booking at most once.
  unique (booking_id, driver_id)
);
-- A driver answers one offer at a time, so an acceptance can never collide with another.
create unique index booking_offers_one_pending_per_driver on public.booking_offers (driver_id) where status = 'pending';
create index booking_offers_booking_idx on public.booking_offers (booking_id, status);

create table public.declined_drivers (
  id uuid primary key default gen_random_uuid(),
  passenger_id uuid not null references public.profiles (id) on delete cascade,
  driver_id uuid not null references public.driver_profiles (user_id) on delete cascade,
  booking_id uuid references public.bookings (id) on delete set null,
  reason text not null check (reason in ('declined', 'cancelled', 'unreachable')),
  excluded_until timestamptz not null,
  created_at timestamptz not null default now()
);
comment on table public.declined_drivers is
  'Temporary passenger–driver exclusions. Keyed on the passenger, so they cover later rounds of the same booking and a new request alike.';
create index declined_drivers_lookup_idx on public.declined_drivers (passenger_id, driver_id, excluded_until);

-- ── Internals ───────────────────────────────────────────────────────────────
create function private.release_booking_holds(p_booking_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_hold_id uuid;
begin
  for v_hold_id in
    select id from public.wallet_holds where booking_id = p_booking_id and status = 'active' order by account_id
  loop
    perform private.resolve_hold(v_hold_id);
  end loop;
end
$$;

create function private.exclude_driver(p_passenger_id uuid, p_driver_id uuid, p_booking_id uuid, p_reason text)
returns void
language sql
security definer
set search_path = ''
as $$
  insert into public.declined_drivers (passenger_id, driver_id, booking_id, reason, excluded_until)
  values (p_passenger_id, p_driver_id, p_booking_id, p_reason,
          now() + make_interval(secs => private.setting_int('dispatch.decline_cooldown_seconds')))
$$;

-- Caller holds the booking row lock.
create function private.close_pending_offers(p_booking_id uuid, p_status public.offer_status)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_driver_id uuid;
begin
  for v_driver_id in
    update public.booking_offers
    set status = p_status, responded_at = now()
    where booking_id = p_booking_id and status = 'pending'
    returning driver_id
  loop
    perform private.notify(v_driver_id, 'dispatch.offer_closed', jsonb_build_object('booking_id', p_booking_id));
  end loop;
end
$$;

-- Caller holds the booking row lock.
create function private.expire_booking(p_booking_id uuid, p_reason text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_passenger_id uuid;
begin
  update public.bookings
  set status = 'expired', expiry_reason = p_reason
  where id = p_booking_id and status = 'searching'
  returning passenger_id into v_passenger_id;
  if not found then
    return;
  end if;
  perform private.close_pending_offers(p_booking_id, 'expired');
  perform private.release_booking_holds(p_booking_id);
  perform private.notify(v_passenger_id, 'booking.expired',
    jsonb_build_object('booking_id', p_booking_id, 'reason', p_reason));
end
$$;

-- One dispatch round. Returns the number of offers sent. Safe to call at any
-- time and from concurrent sessions: it does nothing unless the booking is
-- still searching and has no offer outstanding.
create function private.dispatch_booking(p_booking_id uuid)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_booking public.bookings;
  v_round integer;
  v_radius integer;
  v_sent integer := 0;
  v_candidate record;
  v_offer_id uuid;
begin
  select * into v_booking from public.bookings where id = p_booking_id for update;
  if not found or v_booking.status <> 'searching' then
    return 0;
  end if;

  update public.booking_offers
  set status = 'expired', responded_at = now()
  where booking_id = p_booking_id and status = 'pending' and expires_at <= now();

  if v_booking.search_expires_at <= now() then
    perform private.expire_booking(
      p_booking_id,
      case when v_booking.dispatch_round = 0
             or not exists (select 1 from public.booking_offers where booking_id = p_booking_id)
           then 'no_drivers_available' else 'no_driver_accepted' end);
    return 0;
  end if;

  if exists (select 1 from public.booking_offers where booking_id = p_booking_id and status = 'pending') then
    return 0;
  end if;

  v_round := v_booking.dispatch_round + 1;
  v_radius := least(private.setting_int('dispatch.base_radius_m') * v_round, private.setting_int('dispatch.max_radius_m'));

  for v_candidate in
    select s.driver_id,
           extensions.st_distance(l.location, v_booking.pickup_location) as distance_m
    from public.driver_status s
    join public.driver_locations l on l.driver_id = s.driver_id
    join public.driver_profiles dp on dp.user_id = s.driver_id
    join public.vehicles v on v.driver_id = s.driver_id and v.is_active
    where s.is_available
      and s.current_booking_id is null
      and s.driver_id <> v_booking.passenger_id
      and v.category = v_booking.vehicle_category
      and l.recorded_at > now() - make_interval(secs => private.setting_int('driver.location_stale_seconds'))
      and extensions.st_dwithin(l.location, v_booking.pickup_location, v_radius)
      and private.driver_ineligibility(s.driver_id) is null
      -- never offered this booking before, and not busy answering another offer
      and not exists (
        select 1 from public.booking_offers o
        where o.driver_id = s.driver_id and (o.booking_id = p_booking_id or o.status = 'pending'))
      -- not inside a cooldown for this passenger
      and not exists (
        select 1 from public.declined_drivers d
        where d.driver_id = s.driver_id and d.passenger_id = v_booking.passenger_id and d.excluded_until > now())
    order by
      extensions.st_distance(l.location, v_booking.pickup_location)
        + (5 - coalesce(dp.rating_average, 4.5)) * private.setting_int('dispatch.rating_weight_m')
        - least(extract(epoch from now() - s.available_since) / 60.0, 10) * private.setting_int('dispatch.idle_weight_m_per_minute'),
      s.driver_id
    limit private.setting_int('dispatch.batch_size')
    for update of s skip locked
  loop
    insert into public.booking_offers (booking_id, driver_id, round, distance_m, expires_at)
    values (p_booking_id, v_candidate.driver_id, v_round, round(v_candidate.distance_m)::integer,
            now() + make_interval(secs => private.setting_int('dispatch.offer_ttl_seconds')))
    on conflict do nothing
    returning id into v_offer_id;
    if v_offer_id is not null then
      v_sent := v_sent + 1;
      perform private.notify(v_candidate.driver_id, 'dispatch.offer',
        jsonb_build_object('offer_id', v_offer_id, 'booking_id', p_booking_id));
    end if;
  end loop;

  update public.bookings set dispatch_round = v_round where id = p_booking_id;
  perform private.log_booking_event(p_booking_id, 'dispatch_round',
    jsonb_build_object('round', v_round, 'radius_m', v_radius, 'offers', v_sent));
  return v_sent;
end
$$;

-- Returns an assigned booking to the pool. Caller holds the booking row lock.
create function private.unassign_driver(p_booking public.bookings, p_reason text, p_driver_stays_available boolean)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.bookings
  set status = 'searching', driver_id = null, vehicle_id = null, accepted_at = null, driver_arrived_at = null,
      search_expires_at = now() + make_interval(secs => private.setting_int('booking.search_timeout_seconds'))
  where id = p_booking.id;

  update public.driver_status
  set current_booking_id = null,
      is_available = p_driver_stays_available,
      available_since = case when p_driver_stays_available then now() end
  where driver_id = p_booking.driver_id;
  if not p_driver_stays_available then
    delete from public.driver_locations where driver_id = p_booking.driver_id;
  end if;

  perform private.exclude_driver(p_booking.passenger_id, p_booking.driver_id, p_booking.id, p_reason);
  perform private.notify(p_booking.passenger_id, 'booking.driver_unassigned',
    jsonb_build_object('booking_id', p_booking.id, 'reason', p_reason));
  perform private.dispatch_booking(p_booking.id);
end
$$;

-- A driver who stops being available is no longer waiting on any offer. Only
-- the offers are closed here; the next dispatch tick finds new drivers. (Taking
-- the booking lock from this trigger would invert the locking order.)
create function private.close_offers_when_unavailable()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.booking_offers
  set status = 'expired', responded_at = now()
  where driver_id = new.driver_id and status = 'pending';
  return new;
end
$$;

create trigger driver_status_close_offers
  after update on public.driver_status
  for each row
  when (old.is_available and not new.is_available and new.current_booking_id is null)
  execute function private.close_offers_when_unavailable();

-- ── Passenger: request a ride ───────────────────────────────────────────────
create function public.request_booking(
  p_fare_estimate_id uuid,
  p_client_request_id uuid,
  p_proposed_fare bigint default null,
  p_use_reward_credits boolean default true
)
returns public.bookings
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
  v_estimate public.fare_estimates;
  v_booking public.bookings;
  v_id uuid := gen_random_uuid();
  v_agreed bigint;
  v_reserve bigint;
  v_reward_account uuid;
  v_reward_part bigint := 0;
begin
  if p_client_request_id is null then
    perform private.fail('client_request_id_required');
  end if;
  if not private.has_role(v_uid, 'passenger') then
    perform private.fail('not_a_passenger');
  end if;
  if not exists (select 1 from auth.users u where u.id = v_uid and u.email_confirmed_at is not null) then
    perform private.fail('email_not_verified');
  end if;

  -- A retry after a lost response gets the booking it already created.
  select * into v_booking from public.bookings where passenger_id = v_uid and client_request_id = p_client_request_id;
  if found then
    return v_booking;
  end if;

  select * into v_estimate from public.fare_estimates
  where id = p_fare_estimate_id and passenger_id = v_uid
  for update;
  if not found then
    perform private.fail('estimate_not_found');
  end if;
  -- Two identical requests racing: the second one waited on the lock above.
  select * into v_booking from public.bookings where passenger_id = v_uid and client_request_id = p_client_request_id;
  if found then
    return v_booking;
  end if;
  if v_estimate.booking_id is not null then
    perform private.fail('estimate_already_used');
  end if;
  if v_estimate.expires_at <= now() then
    perform private.fail('estimate_expired');
  end if;
  if exists (select 1 from public.bookings
             where passenger_id = v_uid and status in ('searching', 'accepted', 'driver_arrived', 'in_progress')) then
    perform private.fail('active_booking_exists');
  end if;

  if p_proposed_fare is not null
     and (p_proposed_fare < ceil(v_estimate.total * private.setting_int('fare.proposed_min_percent') / 100.0)
       or p_proposed_fare > floor(v_estimate.total * private.setting_int('fare.proposed_max_percent') / 100.0)) then
    perform private.fail('proposed_fare_out_of_range');
  end if;
  v_agreed := coalesce(p_proposed_fare, v_estimate.total);

  -- Reserve the fare plus a buffer for waiting charges. Reward credit covers
  -- at most its configured share; cash covers the rest. If either reservation
  -- fails the whole request rolls back and nothing stays reserved.
  v_reserve := ceil(v_agreed * (100 + private.setting_int('wallet.hold_buffer_percent')) / 100.0);
  if p_use_reward_credits then
    v_reward_account := private.wallet_account(v_uid, 'user_reward');
    select least(greatest(available, 0),
                 floor(v_agreed * private.setting_int('wallet.reward_max_fare_percent') / 100.0)::bigint)
    into v_reward_part
    from public.wallet_accounts where id = v_reward_account and not is_frozen;
    v_reward_part := coalesce(v_reward_part, 0);
    if v_reward_part > 0 then
      perform private.place_hold(v_reward_account, v_id, v_reward_part);
    end if;
  end if;
  perform private.place_hold(private.wallet_account(v_uid, 'user_cash'), v_id, v_reserve - v_reward_part);

  begin
    insert into public.bookings
      (id, passenger_id, fare_estimate_id, client_request_id, vehicle_category,
       pickup_location, pickup_address, dropoff_location, dropoff_address,
       route_label, route_polyline, route_distance_m, route_duration_s,
       currency, estimated_fare, proposed_fare, agreed_fare, use_reward_credits, search_expires_at)
    values
      (v_id, v_uid, v_estimate.id, p_client_request_id, v_estimate.vehicle_category,
       v_estimate.pickup_location, v_estimate.pickup_address, v_estimate.dropoff_location, v_estimate.dropoff_address,
       v_estimate.route_label, v_estimate.route_polyline, v_estimate.distance_m, v_estimate.duration_s,
       v_estimate.currency, v_estimate.total, p_proposed_fare, v_agreed, p_use_reward_credits,
       now() + make_interval(secs => private.setting_int('booking.search_timeout_seconds')));
  exception when unique_violation then
    -- A second request for a different trip slipped past the check above.
    perform private.fail('active_booking_exists');
  end;

  update public.fare_estimates set booking_id = v_id where id = v_estimate.id;
  perform private.dispatch_booking(v_id);

  select * into v_booking from public.bookings where id = v_id;
  return v_booking;
end
$$;

-- ── Driver: see and answer offers ───────────────────────────────────────────
-- Everything a driver needs to decide, and nothing more. The estimate and any
-- fare proposed by the passenger are both shown, so a proposal is never hidden.
create function public.my_pending_offers()
returns table (
  offer_id uuid,
  booking_id uuid,
  expires_at timestamptz,
  distance_to_pickup_m integer,
  pickup_address text,
  pickup_latitude double precision,
  pickup_longitude double precision,
  dropoff_address text,
  dropoff_latitude double precision,
  dropoff_longitude double precision,
  route_distance_m integer,
  route_duration_s integer,
  currency char(3),
  estimated_fare bigint,
  proposed_fare bigint,
  agreed_fare bigint,
  passenger_name text
)
language sql
stable
security definer
set search_path = ''
as $$
  select o.id, b.id, o.expires_at, o.distance_m,
         b.pickup_address,
         extensions.st_y(b.pickup_location::extensions.geometry), extensions.st_x(b.pickup_location::extensions.geometry),
         b.dropoff_address,
         extensions.st_y(b.dropoff_location::extensions.geometry), extensions.st_x(b.dropoff_location::extensions.geometry),
         b.route_distance_m, b.route_duration_s, b.currency,
         b.estimated_fare, b.proposed_fare, b.agreed_fare,
         split_part(p.full_name, ' ', 1)
  from public.booking_offers o
  join public.bookings b on b.id = o.booking_id
  join public.profiles p on p.id = b.passenger_id
  where o.driver_id = private.uid()
    and o.status = 'pending'
    and o.expires_at > now()
    and b.status = 'searching'
$$;

-- Returns the outcome as a value, because losing the race is an expected
-- result and not an error:
--   accepted               this driver now has the ride (also returned on a retry)
--   booking_already_taken  another driver accepted first
--   booking_cancelled      the passenger cancelled
--   booking_expired        the search ran out of time
--   offer_expired          this driver answered too late, or the offer was withdrawn
--   driver_not_eligible    the driver is no longer allowed to take rides
create function public.accept_booking_offer(p_offer_id uuid)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
  v_booking_id uuid;
  v_booking public.bookings;
  v_offer public.booking_offers;
  v_status public.driver_status;
  v_vehicle_id uuid;
begin
  select booking_id into v_booking_id from public.booking_offers where id = p_offer_id and driver_id = v_uid;
  if not found then
    perform private.fail('offer_not_found');
  end if;

  -- Serialization point: every competing acceptance waits here.
  select * into v_booking from public.bookings where id = v_booking_id for update;
  select * into v_offer from public.booking_offers where id = p_offer_id for update;

  if v_booking.status <> 'searching' then
    if v_booking.driver_id = v_uid and v_offer.status = 'accepted' then
      return 'accepted';
    end if;
    return case v_booking.status
      when 'cancelled' then 'booking_cancelled'
      when 'expired' then 'booking_expired'
      else 'booking_already_taken'
    end;
  end if;

  if v_offer.status <> 'pending' or v_offer.expires_at <= now() then
    update public.booking_offers set status = 'expired', responded_at = now()
    where id = p_offer_id and status = 'pending';
    return 'offer_expired';
  end if;

  select * into v_status from public.driver_status where driver_id = v_uid for update;
  select id into v_vehicle_id from public.vehicles where driver_id = v_uid and is_active;
  if private.driver_ineligibility(v_uid) is not null
     or not v_status.is_available
     or v_status.current_booking_id is not null
     or v_vehicle_id is null then
    update public.booking_offers set status = 'expired', responded_at = now() where id = p_offer_id;
    return 'driver_not_eligible';
  end if;

  update public.bookings
  set status = 'accepted', driver_id = v_uid, vehicle_id = v_vehicle_id, accepted_at = now()
  where id = v_booking.id;
  update public.booking_offers set status = 'accepted', responded_at = now() where id = p_offer_id;
  perform private.close_pending_offers(v_booking.id, 'superseded');
  update public.driver_status
  set is_available = false, available_since = null, current_booking_id = v_booking.id, last_seen_at = now()
  where driver_id = v_uid;

  perform private.notify(v_booking.passenger_id, 'booking.accepted', jsonb_build_object('booking_id', v_booking.id));
  return 'accepted';
end
$$;

create function public.decline_booking_offer(p_offer_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
  v_booking_id uuid;
  v_booking public.bookings;
  v_offer public.booking_offers;
begin
  select booking_id into v_booking_id from public.booking_offers where id = p_offer_id and driver_id = v_uid;
  if not found then
    perform private.fail('offer_not_found');
  end if;
  select * into v_booking from public.bookings where id = v_booking_id for update;
  select * into v_offer from public.booking_offers where id = p_offer_id for update;
  if v_offer.status <> 'pending' then
    return;
  end if;

  update public.booking_offers set status = 'declined', responded_at = now() where id = p_offer_id;
  perform private.exclude_driver(v_booking.passenger_id, v_uid, v_booking.id, 'declined');
  perform private.log_booking_event(v_booking.id, 'offer_declined', jsonb_build_object('driver_id', v_uid));
  -- Move on to the next drivers straight away instead of waiting for the tick.
  perform private.dispatch_booking(v_booking.id);
end
$$;

-- ── Scheduler ───────────────────────────────────────────────────────────────
-- Run every few seconds by pg_cron (see the scheduled-jobs migration). Each
-- booking is handled in its own subtransaction so one failure cannot stall the
-- rest.
create function private.dispatch_tick()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_booking public.bookings;
  v_id uuid;
begin
  for v_id in select id from public.bookings where status = 'searching' order by requested_at loop
    begin
      perform private.dispatch_booking(v_id);
    exception when others then
      raise warning 'dispatch failed for booking %: %', v_id, sqlerrm;
    end;
  end loop;

  -- A driver who accepted and then went silent before pickup is treated as gone.
  for v_id in
    select b.id
    from public.bookings b
    join public.driver_status s on s.driver_id = b.driver_id
    where b.status = 'accepted'
      and coalesce(s.last_seen_at, b.accepted_at)
          < now() - make_interval(secs => private.setting_int('dispatch.driver_silence_seconds'))
  loop
    begin
      select * into v_booking from public.bookings where id = v_id for update;
      if v_booking.status = 'accepted' then
        perform private.unassign_driver(v_booking, 'unreachable', false);
      end if;
    exception when others then
      raise warning 'unassign failed for booking %: %', v_id, sqlerrm;
    end;
  end loop;
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.booking_offers enable row level security;
alter table public.declined_drivers enable row level security;

-- Drivers subscribe to their own offer rows over Realtime and fetch the
-- details through my_pending_offers(). Exclusions are internal.
create policy booking_offers_select_own on public.booking_offers
  for select to authenticated using (driver_id = (select auth.uid()));
create policy booking_offers_select_staff on public.booking_offers
  for select to authenticated using (private.has_permission((select auth.uid()), 'bookings.read'));
create policy declined_drivers_select_staff on public.declined_drivers
  for select to authenticated using (private.has_permission((select auth.uid()), 'bookings.read'));

grant select on public.booking_offers, public.declined_drivers to authenticated;

grant execute on function
  public.request_booking(uuid, uuid, bigint, boolean),
  public.my_pending_offers(),
  public.accept_booking_offer(uuid),
  public.decline_booking_offer(uuid)
to authenticated;

alter publication supabase_realtime add table public.booking_offers;
