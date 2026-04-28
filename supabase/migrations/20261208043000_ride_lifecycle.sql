-- Ride lifecycle: arrival, start, completion, cancellation, destination change,
-- and the settlement that moves money when a ride ends.
--
-- Settlement rule: the passenger is never charged more than was reserved when
-- the ride was requested. Reserved funds are captured and the ledger
-- transaction is posted in the same database transaction as the status
-- change, so a ride cannot be completed without being paid, or paid twice.

insert into private.settings (key, value, description) values
  ('ride.arrival_radius_m', '300', 'A driver must be within this distance of the pickup point to report arrival.'),
  ('ride.tracking_interval_seconds', '5', 'Minimum spacing of points stored in the ride trail.'),
  ('privacy.ride_tracking_retention_days', '90', 'Ride trails older than this are deleted by the retention job.');

-- A booking can be re-reserved (destination change), so only its *active*
-- reservation per account must be unique; released ones remain as history.
alter table public.wallet_holds drop constraint wallet_holds_booking_id_account_id_key;
create unique index wallet_holds_one_active_per_booking_account
  on public.wallet_holds (booking_id, account_id) where status = 'active';

-- ── Ride trail ──────────────────────────────────────────────────────────────
-- Recorded only between ride start and ride end, for the receipt and disputes.
create table public.ride_tracking (
  id uuid primary key default gen_random_uuid(),
  booking_id uuid not null references public.bookings (id) on delete cascade,
  location extensions.geography(Point, 4326) not null,
  recorded_at timestamptz not null default now()
);
create index ride_tracking_booking_idx on public.ride_tracking (booking_id, recorded_at);

create function private.record_ride_trail()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_booking_id uuid;
begin
  select b.id into v_booking_id
  from public.driver_status s
  join public.bookings b on b.id = s.current_booking_id
  where s.driver_id = new.driver_id and b.status = 'in_progress';

  if v_booking_id is not null and not exists (
    select 1 from public.ride_tracking t
    where t.booking_id = v_booking_id
      and t.recorded_at > new.recorded_at - make_interval(secs => private.setting_int('ride.tracking_interval_seconds'))
  ) then
    insert into public.ride_tracking (booking_id, location, recorded_at)
    values (v_booking_id, new.location, new.recorded_at);
  end if;
  return new;
end
$$;

create trigger driver_locations_record_trail
  after insert or update on public.driver_locations
  for each row execute function private.record_ride_trail();

-- ── Settlement ──────────────────────────────────────────────────────────────
-- Captures p_amount from the booking's reservations (reward credit first, up
-- to what was reserved from it, then cash), releases the remainder, and pays
-- the driver net of commission. Caller holds the booking row lock. Returns the
-- payment breakdown that is stored on the booking.
create function private.settle_booking(
  p_booking public.bookings,
  p_amount bigint,
  p_type public.wallet_transaction_type
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_cash_account uuid := private.wallet_account(p_booking.passenger_id, 'user_cash');
  v_reward_account uuid := private.wallet_account(p_booking.passenger_id, 'user_reward');
  v_cash_hold public.wallet_holds;
  v_reward_hold public.wallet_holds;
  v_reserved bigint;
  v_amount bigint;
  v_from_reward bigint := 0;
  v_from_cash bigint;
  v_commission bigint;
begin
  select * into v_cash_hold from public.wallet_holds
  where booking_id = p_booking.id and account_id = v_cash_account and status = 'active' for update;
  select * into v_reward_hold from public.wallet_holds
  where booking_id = p_booking.id and account_id = v_reward_account and status = 'active' for update;

  v_reserved := coalesce(v_cash_hold.amount, 0) + coalesce(v_reward_hold.amount, 0);
  v_amount := least(greatest(p_amount, 0), v_reserved);

  -- Cancellation fees are paid in cash only; rides may use the reserved reward credit.
  if p_type = 'ride_payment' then
    v_from_reward := least(coalesce(v_reward_hold.amount, 0), v_amount);
  end if;
  v_from_cash := v_amount - v_from_reward;
  if v_from_cash > coalesce(v_cash_hold.amount, 0) then
    v_from_cash := coalesce(v_cash_hold.amount, 0);
    v_amount := v_from_cash + v_from_reward;
  end if;
  v_commission := round(v_amount * private.setting_int('wallet.commission_percent') / 100.0);

  if v_reward_hold.id is not null then
    perform private.resolve_hold(v_reward_hold.id, case when v_from_reward > 0 then v_from_reward end);
  end if;
  if v_cash_hold.id is not null then
    perform private.resolve_hold(v_cash_hold.id, case when v_from_cash > 0 then v_from_cash end);
  end if;

  if v_amount > 0 then
    perform private.post_transaction(
      p_type, p_type::text || ':' || p_booking.id::text,
      jsonb_build_array(
        jsonb_build_object('account_id', v_cash_account, 'amount', -v_from_cash),
        jsonb_build_object('account_id', v_reward_account, 'amount', -v_from_reward),
        jsonb_build_object('account_id', private.wallet_account(p_booking.driver_id, 'driver_earnings'),
                           'amount', v_amount - v_commission),
        jsonb_build_object('account_id', private.wallet_account(null, 'platform_revenue'), 'amount', v_commission)),
      p_booking.id, null,
      case when p_type = 'ride_payment' then 'Ride fare' else 'Cancellation fee' end);
    perform private.consume_reward_grants(p_booking.passenger_id, v_from_reward);
  end if;

  return jsonb_build_object(
    'charged', v_amount,
    'paid_from_cash', v_from_cash,
    'paid_from_reward', v_from_reward,
    'commission', v_commission,
    'driver_earnings', v_amount - v_commission,
    'reserved', v_reserved,
    'capped_by_reservation', p_amount > v_reserved);
end
$$;

-- Frees the driver after a ride ends or is cancelled. A driver who is still
-- eligible goes straight back to available.
create function private.free_driver(p_driver_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_eligible boolean := private.driver_ineligibility(p_driver_id) is null;
begin
  update public.driver_status
  set current_booking_id = null,
      is_available = v_eligible,
      available_since = case when v_eligible then now() end
  where driver_id = p_driver_id;
  if not v_eligible then
    delete from public.driver_locations where driver_id = p_driver_id;
  end if;
end
$$;

-- Loads and locks a booking for its assigned driver, or fails.
create function private.lock_booking_for_driver(p_booking_id uuid, p_expected public.booking_status[])
returns public.bookings
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
  v_booking public.bookings;
begin
  select * into v_booking from public.bookings where id = p_booking_id for update;
  if not found or v_booking.driver_id is distinct from v_uid then
    perform private.fail('booking_not_found');
  end if;
  if not v_booking.status = any (p_expected) then
    perform private.fail('invalid_booking_state', v_booking.status::text);
  end if;
  return v_booking;
end
$$;

-- ── Driver: progress the ride ───────────────────────────────────────────────
create function public.driver_arrived(p_booking_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_booking public.bookings := private.lock_booking_for_driver(p_booking_id, array['accepted']::public.booking_status[]);
begin
  -- Arrival starts the waiting clock, so it must be backed by the driver's
  -- reported position rather than taken on trust.
  if not exists (
    select 1 from public.driver_locations l
    where l.driver_id = v_booking.driver_id
      and l.recorded_at > now() - make_interval(secs => private.setting_int('driver.location_stale_seconds'))
      and extensions.st_dwithin(l.location, v_booking.pickup_location, private.setting_int('ride.arrival_radius_m'))
  ) then
    perform private.fail('too_far_from_pickup');
  end if;

  update public.bookings set status = 'driver_arrived', driver_arrived_at = now() where id = p_booking_id;
  perform private.notify(v_booking.passenger_id, 'booking.driver_arrived', jsonb_build_object('booking_id', p_booking_id));
end
$$;

create function public.start_ride(p_booking_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_booking public.bookings := private.lock_booking_for_driver(p_booking_id, array['driver_arrived']::public.booking_status[]);
begin
  update public.bookings set status = 'in_progress', started_at = now() where id = p_booking_id;
  perform private.notify(v_booking.passenger_id, 'booking.started', jsonb_build_object('booking_id', p_booking_id));
end
$$;

create function public.complete_ride(p_booking_id uuid)
returns public.bookings
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_booking public.bookings := private.lock_booking_for_driver(p_booking_id, array['in_progress']::public.booking_status[]);
  v_terms jsonb;
  v_waited integer;
  v_waiting_charge bigint;
  v_payment jsonb;
begin
  -- Waiting is charged from the terms the passenger saw on the estimate.
  select breakdown -> 'terms' into v_terms from public.fare_estimates where id = v_booking.fare_estimate_id;
  v_waited := greatest(0, extract(epoch from v_booking.started_at - v_booking.driver_arrived_at)::integer
                          - coalesce((v_terms ->> 'free_waiting_seconds')::integer, 0));
  v_waiting_charge := round(v_waited / 60.0 * coalesce((v_terms ->> 'waiting_per_minute')::bigint, 0));

  v_payment := private.settle_booking(v_booking, v_booking.agreed_fare + v_waiting_charge, 'ride_payment');

  update public.bookings
  set status = 'completed',
      completed_at = now(),
      final_fare = (v_payment ->> 'charged')::bigint,
      payment_breakdown = v_payment || jsonb_build_object(
        'agreed_fare', v_booking.agreed_fare, 'waiting_seconds', v_waited, 'waiting_charge', v_waiting_charge)
  where id = p_booking_id
  returning * into v_booking;

  perform private.free_driver(v_booking.driver_id);
  perform private.notify(v_booking.passenger_id, 'booking.completed',
    jsonb_build_object('booking_id', p_booking_id, 'final_fare', v_booking.final_fare));
  perform private.notify(v_booking.driver_id, 'booking.completed',
    jsonb_build_object('booking_id', p_booking_id, 'earnings', v_payment -> 'driver_earnings'));
  perform private.reward_completed_ride(v_booking);
  return v_booking;
end
$$;

-- ── Cancellation ────────────────────────────────────────────────────────────
-- Free while searching and within the grace period after acceptance. Once the
-- grace period has passed, or the driver has arrived, the cancellation fee
-- from the estimate's terms is charged in cash and paid to the driver.
create function public.cancel_booking(p_booking_id uuid, p_reason text default null)
returns public.bookings
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
  v_booking public.bookings;
  v_terms jsonb;
  v_fee bigint := 0;
  v_payment jsonb;
begin
  select * into v_booking from public.bookings where id = p_booking_id for update;
  if not found or v_booking.passenger_id <> v_uid then
    perform private.fail('booking_not_found');
  end if;
  if v_booking.status = 'cancelled' and v_booking.cancelled_by = 'passenger' then
    return v_booking;
  end if;
  if v_booking.status not in ('searching', 'accepted', 'driver_arrived') then
    perform private.fail('invalid_booking_state', v_booking.status::text);
  end if;

  if v_booking.status <> 'searching' then
    select breakdown -> 'terms' into v_terms from public.fare_estimates where id = v_booking.fare_estimate_id;
    if v_booking.status = 'driver_arrived'
       or now() > v_booking.accepted_at
                  + make_interval(secs => coalesce((v_terms ->> 'cancellation_grace_seconds')::integer, 0)) then
      v_fee := coalesce((v_terms ->> 'cancellation_fee')::bigint, 0);
    end if;
  end if;

  perform private.close_pending_offers(p_booking_id, 'superseded');
  if v_fee > 0 then
    v_payment := private.settle_booking(v_booking, v_fee, 'cancellation_fee');
  else
    perform private.release_booking_holds(p_booking_id);
  end if;

  update public.bookings
  set status = 'cancelled', cancelled_at = now(), cancelled_by = 'passenger',
      cancellation_reason = nullif(btrim(p_reason), ''),
      cancellation_fee = coalesce((v_payment ->> 'charged')::bigint, 0),
      payment_breakdown = v_payment
  where id = p_booking_id
  returning * into v_booking;

  if v_booking.driver_id is not null then
    perform private.free_driver(v_booking.driver_id);
    perform private.notify(v_booking.driver_id, 'booking.cancelled_by_passenger',
      jsonb_build_object('booking_id', p_booking_id, 'fee_earned', coalesce(v_payment -> 'driver_earnings', '0'::jsonb)));
  end if;
  return v_booking;
end
$$;

-- The ride goes back to dispatch; this driver is excluded for the cooldown.
create function public.driver_cancel_booking(p_booking_id uuid, p_reason text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_booking public.bookings := private.lock_booking_for_driver(
    p_booking_id, array['accepted', 'driver_arrived']::public.booking_status[]);
begin
  perform private.require_reason(p_reason);
  perform private.log_booking_event(p_booking_id, 'driver_cancelled',
    jsonb_build_object('driver_id', v_booking.driver_id, 'reason', btrim(p_reason)));
  perform private.unassign_driver(v_booking, 'cancelled', true);
end
$$;

-- Staff can end any active booking, including a ride in progress. Nothing is
-- charged; compensation, if due, is a separate audited adjustment.
create function public.admin_cancel_booking(p_booking_id uuid, p_reason text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('bookings.manage');
  v_reason text := private.require_reason(p_reason);
  v_booking public.bookings;
begin
  select * into v_booking from public.bookings where id = p_booking_id for update;
  if not found then
    perform private.fail('booking_not_found');
  end if;
  if v_booking.status not in ('searching', 'accepted', 'driver_arrived', 'in_progress') then
    perform private.fail('invalid_booking_state', v_booking.status::text);
  end if;

  perform private.close_pending_offers(p_booking_id, 'superseded');
  perform private.release_booking_holds(p_booking_id);
  update public.bookings
  set status = 'cancelled', cancelled_at = now(), cancelled_by = 'staff', cancellation_reason = v_reason
  where id = p_booking_id;
  if v_booking.driver_id is not null then
    perform private.free_driver(v_booking.driver_id);
    perform private.notify(v_booking.driver_id, 'booking.cancelled_by_staff', jsonb_build_object('booking_id', p_booking_id));
  end if;
  perform private.notify(v_booking.passenger_id, 'booking.cancelled_by_staff', jsonb_build_object('booking_id', p_booking_id));
  perform private.audit('booking.cancel', 'bookings', p_booking_id::text,
    jsonb_build_object('status', v_booking.status), jsonb_build_object('status', 'cancelled'), v_reason);
end
$$;

-- ── Destination change ──────────────────────────────────────────────────────
-- Allowed until the ride starts. The passenger obtains a new server estimate
-- from the same pickup point; the reservation is replaced atomically, so
-- either the new fare is fully covered or nothing changes. A fare the
-- passenger had proposed for the old trip no longer applies.
create function public.change_destination(p_booking_id uuid, p_fare_estimate_id uuid)
returns public.bookings
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
  v_booking public.bookings;
  v_estimate public.fare_estimates;
  v_reserve bigint;
  v_reward_account uuid := private.wallet_account(v_uid, 'user_reward');
  v_reward_part bigint := 0;
begin
  select * into v_booking from public.bookings where id = p_booking_id for update;
  if not found or v_booking.passenger_id <> v_uid then
    perform private.fail('booking_not_found');
  end if;
  if v_booking.status not in ('searching', 'accepted', 'driver_arrived') then
    perform private.fail('invalid_booking_state', v_booking.status::text);
  end if;

  select * into v_estimate from public.fare_estimates
  where id = p_fare_estimate_id and passenger_id = v_uid for update;
  if not found then
    perform private.fail('estimate_not_found');
  end if;
  if v_estimate.booking_id is not null then
    perform private.fail('estimate_already_used');
  end if;
  if v_estimate.expires_at <= now() then
    perform private.fail('estimate_expired');
  end if;
  if v_estimate.vehicle_category <> v_booking.vehicle_category
     or not extensions.st_dwithin(v_estimate.pickup_location, v_booking.pickup_location, 50) then
    perform private.fail('estimate_mismatch', 'The new estimate must start at the same pickup point and vehicle category.');
  end if;

  perform private.release_booking_holds(p_booking_id);
  v_reserve := ceil(v_estimate.total * (100 + private.setting_int('wallet.hold_buffer_percent')) / 100.0);
  if v_booking.use_reward_credits then
    select least(greatest(available, 0),
                 floor(v_estimate.total * private.setting_int('wallet.reward_max_fare_percent') / 100.0)::bigint)
    into v_reward_part
    from public.wallet_accounts where id = v_reward_account and not is_frozen;
    v_reward_part := coalesce(v_reward_part, 0);
    if v_reward_part > 0 then
      perform private.place_hold(v_reward_account, p_booking_id, v_reward_part);
    end if;
  end if;
  perform private.place_hold(private.wallet_account(v_uid, 'user_cash'), p_booking_id, v_reserve - v_reward_part);

  update public.bookings
  set fare_estimate_id = v_estimate.id,
      dropoff_location = v_estimate.dropoff_location, dropoff_address = v_estimate.dropoff_address,
      route_label = v_estimate.route_label, route_polyline = v_estimate.route_polyline,
      route_distance_m = v_estimate.distance_m, route_duration_s = v_estimate.duration_s,
      estimated_fare = v_estimate.total, proposed_fare = null, agreed_fare = v_estimate.total
  where id = p_booking_id
  returning * into v_booking;
  update public.fare_estimates set booking_id = p_booking_id where id = v_estimate.id;

  perform private.log_booking_event(p_booking_id, 'destination_changed',
    jsonb_build_object('dropoff_address', v_estimate.dropoff_address, 'agreed_fare', v_estimate.total));

  if v_booking.status = 'searching' then
    -- Outstanding offers describe the old trip. Withdraw them and offer the new one.
    perform private.close_pending_offers(p_booking_id, 'superseded');
    perform private.dispatch_booking(p_booking_id);
  else
    perform private.notify(v_booking.driver_id, 'booking.destination_changed',
      jsonb_build_object('booking_id', p_booking_id, 'agreed_fare', v_estimate.total));
  end if;
  return v_booking;
end
$$;

-- ── Receipt ─────────────────────────────────────────────────────────────────
-- The readable record of a finished booking, for the receipt screen and PDF
-- export. Built from the frozen booking row and the fare breakdown it was
-- agreed on.
create function public.booking_receipt(p_booking_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.uid();
  v_booking public.bookings;
begin
  select * into v_booking from public.bookings where id = p_booking_id;
  if not found or (v_booking.passenger_id <> v_uid and v_booking.driver_id is distinct from v_uid
                   and not private.has_permission(v_uid, 'bookings.read')) then
    perform private.fail('booking_not_found');
  end if;
  if v_booking.status not in ('completed', 'cancelled') then
    perform private.fail('receipt_not_available');
  end if;

  return jsonb_build_object(
    'booking_id', v_booking.id,
    'status', v_booking.status,
    'passenger_id', v_booking.passenger_id,
    'driver_id', v_booking.driver_id,
    'pickup_address', v_booking.pickup_address,
    'dropoff_address', v_booking.dropoff_address,
    'route', jsonb_build_object(
      'label', v_booking.route_label, 'distance_m', v_booking.route_distance_m, 'duration_s', v_booking.route_duration_s),
    'requested_at', v_booking.requested_at,
    'accepted_at', v_booking.accepted_at,
    'started_at', v_booking.started_at,
    'completed_at', v_booking.completed_at,
    'cancelled_at', v_booking.cancelled_at,
    'cancelled_by', v_booking.cancelled_by,
    'currency', v_booking.currency,
    'estimated_fare', v_booking.estimated_fare,
    'proposed_fare', v_booking.proposed_fare,
    'agreed_fare', v_booking.agreed_fare,
    'final_fare', v_booking.final_fare,
    'cancellation_fee', v_booking.cancellation_fee,
    'payment', case
      -- Commission and the driver's net are the driver's and the platform's business, not the passenger's.
      when v_uid = v_booking.passenger_id then v_booking.payment_breakdown - 'commission' - 'driver_earnings'
      else v_booking.payment_breakdown
    end,
    'fare_breakdown', (select breakdown from public.fare_estimates where id = v_booking.fare_estimate_id),
    'parties', public.booking_parties(p_booking_id));
end
$$;

-- ── Referrals ───────────────────────────────────────────────────────────────
create table public.referral_codes (
  user_id uuid primary key references public.profiles (id) on delete cascade,
  code text not null unique check (code ~ '^[A-Z2-9]{8}$'),
  created_at timestamptz not null default now()
);

create table public.referrals (
  referee_id uuid primary key references public.profiles (id) on delete cascade,
  referrer_id uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  rewarded_at timestamptz,
  constraint no_self_referral check (referee_id <> referrer_id)
);
create index referrals_referrer_idx on public.referrals (referrer_id);

create function public.my_referral_code()
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
  v_code text;
  v_alphabet constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
begin
  select code into v_code from public.referral_codes where user_id = v_uid;
  while v_code is null loop
    -- Bytes 0-5 and 9-10 of a version-4 UUID are fully random.
    select string_agg(substr(v_alphabet, (get_byte(b, i) % 32) + 1, 1), '')
    into v_code
    from (select uuid_send(gen_random_uuid()) as b) r, unnest(array[0, 1, 2, 3, 4, 5, 9, 10]) i;
    insert into public.referral_codes (user_id, code) values (v_uid, v_code)
    on conflict do nothing;
    select code into v_code from public.referral_codes where user_id = v_uid;
  end loop;
  return v_code;
end
$$;

-- A referral can be recorded once, only before the new user's first ride, and
-- pays nothing by itself: both rewards are issued when that first ride completes.
create function public.redeem_referral_code(p_code text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
  v_referrer uuid;
begin
  select user_id into v_referrer from public.referral_codes where code = upper(btrim(p_code));
  if v_referrer is null then
    perform private.fail('referral_code_not_found');
  end if;
  if v_referrer = v_uid then
    perform private.fail('cannot_refer_yourself');
  end if;
  if exists (select 1 from public.referrals where referee_id = v_uid) then
    perform private.fail('referral_already_recorded');
  end if;
  if exists (select 1 from public.bookings where passenger_id = v_uid and status = 'completed') then
    perform private.fail('referral_too_late', 'A referral code can only be used before the first ride.');
  end if;
  insert into public.referrals (referee_id, referrer_id) values (v_uid, v_referrer);
end
$$;

-- ── Rewards earned by riding ────────────────────────────────────────────────
-- Runs after settlement. Reward problems are logged and never undo a paid ride.
create function private.reward_completed_ride(p_booking public.bookings)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_referrer uuid;
begin
  begin
    perform private.grant_reward(p_booking.passenger_id, 'ride_completed', 'ride:' || p_booking.id::text);

    if (select count(*) from public.bookings
        where passenger_id = p_booking.passenger_id and status = 'completed') = 1 then
      perform private.grant_reward(p_booking.passenger_id, 'first_ride', 'first_ride:' || p_booking.passenger_id::text);

      update public.referrals set rewarded_at = now()
      where referee_id = p_booking.passenger_id and rewarded_at is null
      returning referrer_id into v_referrer;
      if v_referrer is not null then
        perform private.grant_reward(p_booking.passenger_id, 'referral_referee',
          'referral_referee:' || p_booking.passenger_id::text);
        perform private.grant_reward(v_referrer, 'referral_referrer',
          'referral_referrer:' || p_booking.passenger_id::text);
      end if;
    end if;
  exception when others then
    raise warning 'ride rewards failed for booking %: %', p_booking.id, sqlerrm;
  end;
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.ride_tracking enable row level security;
alter table public.referral_codes enable row level security;
alter table public.referrals enable row level security;

create policy ride_tracking_select_party on public.ride_tracking
  for select to authenticated using (private.is_booking_party(booking_id));
create policy ride_tracking_select_staff on public.ride_tracking
  for select to authenticated using (private.has_permission((select auth.uid()), 'bookings.read'));

create policy referral_codes_select_own on public.referral_codes
  for select to authenticated using (user_id = (select auth.uid()));
create policy referrals_select_involved on public.referrals
  for select to authenticated
  using (referee_id = (select auth.uid()) or referrer_id = (select auth.uid()));

grant select on public.ride_tracking, public.referral_codes, public.referrals to authenticated;

grant execute on function
  public.driver_arrived(uuid),
  public.start_ride(uuid),
  public.complete_ride(uuid),
  public.cancel_booking(uuid, text),
  public.driver_cancel_booking(uuid, text),
  public.admin_cancel_booking(uuid, text),
  public.change_destination(uuid, uuid),
  public.booking_receipt(uuid),
  public.my_referral_code(),
  public.redeem_referral_code(text)
to authenticated;
