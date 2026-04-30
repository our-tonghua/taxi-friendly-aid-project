import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { after, afterEach, describe, it } from 'node:test';
import {
  FARE,
  PERMISSION_DENIED,
  STANDARD_RIDE,
  acceptOffer,
  asUser,
  assertLedgerConsistent,
  booking,
  closePool,
  createAcceptedRide,
  createApprovedDriver,
  createEstimate,
  createFundedPassenger,
  createOnlineDriver,
  createStaff,
  expectDbError,
  offersFor,
  one,
  platformAccount,
  queryAs,
  randomArea,
  requestRide,
  sql,
  sqlWithoutTriggers,
  wallet,
} from './helpers/db.mjs';

afterEach(() => sql('update public.reward_campaigns set is_active = false where is_active'));

after(async () => {
  await assertLedgerConsistent();
  await closePool();
});

const call = (userId, fn, ...args) =>
  queryAs(userId, `select public.${fn}(${args.map((_, i) => `$${i + 1}`).join(', ')})`, args);

/** Drive an accepted ride to the given stage through the real driver functions. */
async function progress(ride, stage) {
  await call(ride.driver, 'driver_arrived', ride.bookingId);
  if (stage === 'driver_arrived') return;
  await call(ride.driver, 'start_ride', ride.bookingId);
  if (stage === 'in_progress') return;
  await call(ride.driver, 'complete_ride', ride.bookingId);
}

const balances = async ({ passenger, driver }) => ({
  cash: (await wallet(passenger)).balance,
  cashHeld: (await wallet(passenger)).held,
  reward: (await wallet(passenger, 'user_reward')).balance,
  rewardHeld: (await wallet(passenger, 'user_reward')).held,
  earnings: (await wallet(driver, 'driver_earnings')).balance,
});

describe('completing a ride', () => {
  it('charges the agreed fare, pays the driver net of commission and releases the rest', async () => {
    const ride = await createAcceptedRide({ funds: 5000 });
    const revenueBefore = (await platformAccount('platform_revenue')).balance;
    await progress(ride, 'completed');

    const done = await booking(ride.bookingId);
    assert.deepEqual(
      { status: done.status, estimated: done.estimated_fare, agreed: done.agreed_fare, final: done.final_fare },
      { status: 'completed', estimated: 1000, agreed: 1000, final: 1000 },
    );
    assert.deepEqual(await balances(ride), { cash: 4000, cashHeld: 0, reward: 0, rewardHeld: 0, earnings: 850 });
    assert.equal((await platformAccount('platform_revenue')).balance, revenueBefore + STANDARD_RIDE.commission);
    assert.deepEqual(done.payment_breakdown, {
      charged: 1000, paid_from_cash: 1000, paid_from_reward: 0, commission: 150, driver_earnings: 850,
      reserved: 1200, capped_by_reservation: false, agreed_fare: 1000, waiting_seconds: 0, waiting_charge: 0,
    });

    const status = await one('select is_available, current_booking_id from public.driver_status where driver_id = $1', [ride.driver]);
    assert.deepEqual(status, { is_available: true, current_booking_id: null }, 'the driver is free for the next ride');
    const transactions = await sql("select type from public.wallet_transactions where booking_id = $1", [ride.bookingId]);
    assert.deepEqual(transactions, [{ type: 'ride_payment' }], 'one payment, posted once');
  });

  it('cannot be completed twice or paid twice', async () => {
    const ride = await createAcceptedRide();
    await progress(ride, 'completed');
    await expectDbError(call(ride.driver, 'complete_ride', ride.bookingId), { message: 'invalid_booking_state' });
    assert.equal((await wallet(ride.driver, 'driver_earnings')).balance, 850);
  });

  it('enforces the order of the ride: arrive, start, complete', async () => {
    const ride = await createAcceptedRide();
    await expectDbError(call(ride.driver, 'start_ride', ride.bookingId), { message: 'invalid_booking_state' });
    await expectDbError(call(ride.driver, 'complete_ride', ride.bookingId), { message: 'invalid_booking_state' });
    await call(ride.driver, 'driver_arrived', ride.bookingId);
    await expectDbError(call(ride.driver, 'driver_arrived', ride.bookingId), { message: 'invalid_booking_state' });
    await expectDbError(call(ride.driver, 'complete_ride', ride.bookingId), { message: 'invalid_booking_state' });
    await call(ride.driver, 'start_ride', ride.bookingId);
    await expectDbError(call(ride.passenger, 'cancel_booking', ride.bookingId, null), { message: 'invalid_booking_state' });
    assert.equal((await booking(ride.bookingId)).status, 'in_progress');
  });

  it('lets only the assigned driver progress the ride', async () => {
    const ride = await createAcceptedRide();
    const otherDriver = await createApprovedDriver();
    for (const intruder of [otherDriver, ride.passenger]) {
      for (const fn of ['driver_arrived', 'start_ride', 'complete_ride']) {
        await expectDbError(call(intruder, fn, ride.bookingId), { message: 'booking_not_found' });
      }
    }
  });

  it('does not accept an arrival report from far away', async () => {
    const ride = await createAcceptedRide();
    const far = ride.area.north(5000);
    await sql(
      `update public.driver_locations set location = extensions.st_setsrid(extensions.st_makepoint($2, $3), 4326)::extensions.geography
       where driver_id = $1`,
      [ride.driver, far.longitude, far.latitude],
    );
    await expectDbError(call(ride.driver, 'driver_arrived', ride.bookingId), { message: 'too_far_from_pickup' });
  });

  it('adds waiting charges from the estimate terms, never beyond the reservation', async () => {
    const modest = await createAcceptedRide();
    await progress(modest, 'in_progress');
    // Arrived 8 minutes before the start: 3 minutes are free, 5 are charged at 30 per minute.
    await sqlWithoutTriggers("update public.bookings set driver_arrived_at = started_at - interval '8 minutes' where id = $1", [modest.bookingId]);
    await call(modest.driver, 'complete_ride', modest.bookingId);
    const charged = await booking(modest.bookingId);
    assert.equal(charged.final_fare, 1150);
    assert.equal(charged.payment_breakdown.waiting_charge, 150);

    const extreme = await createAcceptedRide();
    await progress(extreme, 'in_progress');
    await sqlWithoutTriggers("update public.bookings set driver_arrived_at = started_at - interval '3 hours' where id = $1", [extreme.bookingId]);
    await call(extreme.driver, 'complete_ride', extreme.bookingId);
    const capped = await booking(extreme.bookingId);
    assert.equal(capped.final_fare, STANDARD_RIDE.reserve, 'capped at what was reserved');
    assert.equal(capped.payment_breakdown.capped_by_reservation, true);
    assert.equal((await wallet(extreme.passenger)).held, 0);
  });

  it('honours a proposed fare that a driver accepted', async () => {
    const ride = await createAcceptedRide({ requestOptions: { proposedFare: 800 } });
    await progress(ride, 'completed');
    const done = await booking(ride.bookingId);
    assert.deepEqual(
      { estimated: done.estimated_fare, proposed: done.proposed_fare, agreed: done.agreed_fare, final: done.final_fare },
      { estimated: 1000, proposed: 800, agreed: 800, final: 800 },
    );
    assert.equal((await wallet(ride.driver, 'driver_earnings')).balance, 680);
  });

  it('records a trail only while the ride is in progress', async () => {
    const ride = await createAcceptedRide();
    const trail = async () => (await sql('select 1 from public.ride_tracking where booking_id = $1', [ride.bookingId])).length;
    const move = (metres) => {
      const point = ride.area.north(metres);
      return sql(
        `update public.driver_locations set location = extensions.st_setsrid(extensions.st_makepoint($2, $3), 4326)::extensions.geography,
                recorded_at = recorded_at + interval '10 seconds' where driver_id = $1`,
        [ride.driver, point.longitude, point.latitude],
      );
    };
    await move(50);
    assert.equal(await trail(), 0, 'nothing before the ride starts');
    await progress(ride, 'in_progress');
    await move(500);
    await move(1000);
    assert.equal(await trail(), 2);
    assert.equal((await queryAs(ride.passenger, 'select 1 from public.ride_tracking where booking_id = $1', [ride.bookingId])).length, 2);
    assert.deepEqual(await queryAs(await createFundedPassenger(0), 'select 1 from public.ride_tracking where booking_id = $1', [ride.bookingId]), []);
  });

  it('produces a receipt for the parties, hiding the commission from the passenger', async () => {
    const ride = await createAcceptedRide();
    await expectDbError(call(ride.passenger, 'booking_receipt', ride.bookingId), { message: 'receipt_not_available' });
    await progress(ride, 'completed');

    const [{ booking_receipt: forPassenger }] = await call(ride.passenger, 'booking_receipt', ride.bookingId);
    assert.equal(forPassenger.final_fare, 1000);
    assert.equal(forPassenger.fare_breakdown.total, 1000);
    assert.equal(forPassenger.fare_breakdown.distance_charge, 500);
    assert.equal(forPassenger.payment.paid_from_cash, 1000);
    assert.equal(forPassenger.payment.commission, undefined);
    assert.equal(forPassenger.parties.driver.vehicle.make, 'Toyota');
    assert.equal(forPassenger.parties.driver.phone, null, 'phone numbers are shared only while the ride is active');

    const [{ booking_receipt: forDriver }] = await call(ride.driver, 'booking_receipt', ride.bookingId);
    assert.equal(forDriver.payment.driver_earnings, 850);
  });
});

describe('paying with reward credit', () => {
  const giveReward = (userId, amount) =>
    sql(
      `select private.post_transaction('adjustment', $3,
         jsonb_build_array(jsonb_build_object('account_id', private.wallet_account($1, 'user_reward'), 'amount', $2::bigint),
                           jsonb_build_object('account_id', private.wallet_account(null, 'platform_promo'), 'amount', -$2::bigint)))`,
      [userId, amount, `test:${randomUUID()}`],
    );

  it('uses credit for at most the configured share of the fare and cash for the rest', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger(5000);
    await giveReward(passenger, 2000);
    const driver = await createOnlineDriver(area.north(100));
    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    assert.deepEqual(
      { reward: (await wallet(passenger, 'user_reward')).held, cash: (await wallet(passenger)).held },
      { reward: 500, cash: 700 },
      'half the fare from credit, the remainder of the 1200 reservation from cash',
    );
    await acceptOffer(driver, (await offersFor(created.id))[0].id);
    await progress({ driver, bookingId: created.id }, 'completed');

    assert.deepEqual(await balances({ passenger, driver }), { cash: 4500, cashHeld: 0, reward: 1500, rewardHeld: 0, earnings: 850 });
    const breakdown = (await booking(created.id)).payment_breakdown;
    assert.deepEqual([breakdown.paid_from_reward, breakdown.paid_from_cash], [500, 500]);
  });

  it('leaves credit untouched when the passenger opts out', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger(5000);
    await giveReward(passenger, 2000);
    await createOnlineDriver(area.north(100));
    await requestRide(passenger, (await createEstimate(passenger, area)).id, { useReward: false });
    assert.deepEqual(
      { reward: (await wallet(passenger, 'user_reward')).held, cash: (await wallet(passenger)).held },
      { reward: 0, cash: 1200 },
    );
  });

  it('cannot cover a ride with credit alone', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger(0);
    await giveReward(passenger, 50_000);
    await expectDbError(requestRide(passenger, (await createEstimate(passenger, area)).id), { message: 'insufficient_funds' });
    assert.equal((await wallet(passenger, 'user_reward')).held, 0);
  });
});

describe('cancelling', () => {
  it('is free while searching and inside the grace period', async () => {
    const ride = await createAcceptedRide({ funds: 5000 });
    await call(ride.passenger, 'cancel_booking', ride.bookingId, 'Changed my mind');
    const cancelled = await booking(ride.bookingId);
    assert.deepEqual(
      { status: cancelled.status, by: cancelled.cancelled_by, fee: cancelled.cancellation_fee, reason: cancelled.cancellation_reason },
      { status: 'cancelled', by: 'passenger', fee: 0, reason: 'Changed my mind' },
    );
    assert.deepEqual(await balances(ride), { cash: 5000, cashHeld: 0, reward: 0, rewardHeld: 0, earnings: 0 });
    const status = await one('select is_available, current_booking_id from public.driver_status where driver_id = $1', [ride.driver]);
    assert.deepEqual(status, { is_available: true, current_booking_id: null });
    // Cancelling again is harmless.
    await call(ride.passenger, 'cancel_booking', ride.bookingId, null);
  });

  it('charges the cancellation fee after the grace period and pays it to the driver', async () => {
    const ride = await createAcceptedRide({ funds: 5000 });
    await sqlWithoutTriggers("update public.bookings set accepted_at = now() - interval '5 minutes' where id = $1", [ride.bookingId]);
    await call(ride.passenger, 'cancel_booking', ride.bookingId, null);
    assert.equal((await booking(ride.bookingId)).cancellation_fee, FARE.cancellation_fee);
    assert.deepEqual(await balances(ride), { cash: 4700, cashHeld: 0, reward: 0, rewardHeld: 0, earnings: 255 });
  });

  it('charges the fee once the driver has arrived, even inside the grace period', async () => {
    const ride = await createAcceptedRide({ funds: 5000 });
    await progress(ride, 'driver_arrived');
    await call(ride.passenger, 'cancel_booking', ride.bookingId, null);
    assert.equal((await wallet(ride.passenger)).balance, 4700);
  });

  it('lets staff with bookings.manage end a ride in progress without charge, with an audit entry', async () => {
    const admin = await createStaff('admin');
    const support = await createStaff('support');
    const ride = await createAcceptedRide({ funds: 5000 });
    await progress(ride, 'in_progress');

    await expectDbError(call(support, 'admin_cancel_booking', ride.bookingId, 'Passenger reported an emergency'), { code: PERMISSION_DENIED });
    await call(admin, 'admin_cancel_booking', ride.bookingId, 'Passenger reported an emergency');

    const cancelled = await booking(ride.bookingId);
    assert.deepEqual({ status: cancelled.status, by: cancelled.cancelled_by }, { status: 'cancelled', by: 'staff' });
    assert.deepEqual(await balances(ride), { cash: 5000, cashHeld: 0, reward: 0, rewardHeld: 0, earnings: 0 });
    assert.equal((await sql("select 1 from public.audit_logs where action = 'booking.cancel' and entity_id = $1 and actor_id = $2", [ride.bookingId, admin])).length, 1);
  });
});

describe('changing the destination', () => {
  it('re-prices the trip and replaces the reservation atomically', async () => {
    const ride = await createAcceptedRide({ funds: 5000 });
    const longer = await createEstimate(ride.passenger, ride.area, {
      dropoffMetres: 9000, routes: [{ distance_m: 9000, duration_s: 1200 }],
    });
    await call(ride.passenger, 'change_destination', ride.bookingId, longer.id);

    const changed = await booking(ride.bookingId);
    assert.deepEqual(
      { estimated: changed.estimated_fare, agreed: changed.agreed_fare, distance: changed.route_distance_m },
      { estimated: 1600, agreed: 1600, distance: 9000 },
    );
    assert.equal((await wallet(ride.passenger)).held, 1920);
    assert.ok((await sql("select 1 from public.notifications where user_id = $1 and type = 'booking.destination_changed'", [ride.driver])).length === 1);

    await progress(ride, 'completed');
    assert.equal((await booking(ride.bookingId)).final_fare, 1600);
    assert.equal((await wallet(ride.passenger)).balance, 3400);
  });

  it('changes nothing when the wallet cannot cover the new fare', async () => {
    const ride = await createAcceptedRide({ funds: 1300 });
    const longer = await createEstimate(ride.passenger, ride.area, { routes: [{ distance_m: 9000, duration_s: 1200 }] });
    await expectDbError(call(ride.passenger, 'change_destination', ride.bookingId, longer.id), { message: 'insufficient_funds' });
    assert.equal((await booking(ride.bookingId)).agreed_fare, 1000);
    assert.equal((await wallet(ride.passenger)).held, STANDARD_RIDE.reserve, 'the original reservation is intact');
  });

  it('requires an estimate from the same pickup point, and is refused once the ride has started', async () => {
    const ride = await createAcceptedRide();
    const elsewhere = await createEstimate(ride.passenger, randomArea());
    await expectDbError(call(ride.passenger, 'change_destination', ride.bookingId, elsewhere.id), { message: 'estimate_mismatch' });

    await progress(ride, 'in_progress');
    const valid = await createEstimate(ride.passenger, ride.area);
    await expectDbError(call(ride.passenger, 'change_destination', ride.bookingId, valid.id), { message: 'invalid_booking_state' });
  });

  it('withdraws outstanding offers and re-offers the new trip while still searching', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const driver = await createOnlineDriver(area.north(100));
    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    const longer = await createEstimate(passenger, area, { routes: [{ distance_m: 9000, duration_s: 1200 }] });
    await call(passenger, 'change_destination', created.id, longer.id);

    const offers = await offersFor(created.id);
    assert.deepEqual(offers.map((offer) => offer.status), ['superseded'], 'a driver is asked once per booking');
    assert.deepEqual(await queryAs(driver, 'select * from public.my_pending_offers()'), []);
  });
});

describe('rewards earned by riding', () => {
  const campaign = (trigger, amount, extra = {}) =>
    sql(
      'insert into public.reward_campaigns (code, name, trigger, amount, per_user_limit) values ($1, $2, $3, $4, $5)',
      [`${trigger}_${randomUUID().slice(0, 8)}`, `Test ${trigger}`, trigger, amount, extra.perUserLimit ?? null],
    );
  const reward = async (userId) => (await wallet(userId, 'user_reward')).balance;

  it('pays the ride and first-ride rewards once per ride', async () => {
    await campaign('ride_completed', 20);
    await campaign('first_ride', 300);
    const ride = await createAcceptedRide();
    await progress(ride, 'completed');
    assert.equal(await reward(ride.passenger), 320);

    // A second ride earns the per-ride reward only.
    const driver = await createOnlineDriver(ride.area.north(100));
    const second = await requestRide(ride.passenger, (await createEstimate(ride.passenger, ride.area)).id);
    const offer = (await offersFor(second.id)).find((row) => row.driver_id === driver);
    await acceptOffer(driver, offer.id);
    await progress({ driver, bookingId: second.id }, 'completed');
    // The 320 already earned paid for half of the second fare.
    const breakdown = (await booking(second.id)).payment_breakdown;
    assert.equal(breakdown.paid_from_reward, 320);
    assert.equal(await reward(ride.passenger), 20);
  });

  it('pays both sides of a referral when the referred passenger completes a first ride', async () => {
    await campaign('referral_referrer', 500);
    await campaign('referral_referee', 200);
    const referrer = await createFundedPassenger(0);
    const [{ my_referral_code: code }] = await call(referrer, 'my_referral_code');
    assert.match(code, /^[A-Z2-9]{8}$/);
    assert.equal((await call(referrer, 'my_referral_code'))[0].my_referral_code, code, 'the code is stable');

    const ride = await createAcceptedRide();
    await expectDbError(call(referrer, 'redeem_referral_code', code), { message: 'cannot_refer_yourself' });
    await expectDbError(call(ride.passenger, 'redeem_referral_code', 'NOPE2345'), { message: 'referral_code_not_found' });
    await call(ride.passenger, 'redeem_referral_code', code.toLowerCase());
    await expectDbError(call(ride.passenger, 'redeem_referral_code', code), { message: 'referral_already_recorded' });
    assert.deepEqual([await reward(referrer), await reward(ride.passenger)], [0, 0], 'recording a referral pays nothing');

    await progress(ride, 'completed');
    assert.deepEqual([await reward(referrer), await reward(ride.passenger)], [500, 200]);
  });

  it('does not accept a referral code after the first ride', async () => {
    const referrer = await createFundedPassenger(0);
    const [{ my_referral_code: code }] = await call(referrer, 'my_referral_code');
    const ride = await createAcceptedRide();
    await progress(ride, 'completed');
    await expectDbError(call(ride.passenger, 'redeem_referral_code', code), { message: 'referral_too_late' });
  });
});

describe('fare calculation', () => {
  const fare = async (category, distance, duration, at) =>
    (await one('select private.compute_fare($1, $2, $3, $4::timestamptz) as fare', [category, distance, duration, at])).fare;

  it('applies the minimum fare and reports that it did', async () => {
    await createEstimate(await createFundedPassenger(0), randomArea()); // ensures the standard rule exists
    const short = await fare('standard', 500, 60, '2026-12-09T12:00:00Z');
    assert.deepEqual(
      { base: short.base_fare, distance: short.distance_charge, time: short.time_charge, total: short.total, minimum: short.minimum_applied },
      { base: 250, distance: 50, time: 20, total: 500, minimum: true },
    );
    assert.deepEqual(short.terms, {
      free_waiting_seconds: 180, waiting_per_minute: 30, cancellation_fee: 300, cancellation_grace_seconds: 120,
    });
  });

  it('adds peak and night surcharges only inside their day and time windows', async () => {
    const admin = await createStaff('admin');
    await sql("update public.fare_rules set is_active = false where vehicle_category = 'xl' and is_active");
    const [rule] = await queryAs(
      admin,
      `insert into public.fare_rules (vehicle_category, currency, base_fare, per_km, per_minute, minimum_fare)
       values ('xl', 'USD', 400, 200, 0, 400) returning id`,
    );
    await queryAs(
      admin,
      `insert into public.fare_surcharges (fare_rule_id, code, label, kind, multiplier, flat_amount, days_of_week, starts_local, ends_local) values
         ($1, 'peak', 'Weekday evening peak', 'multiplier', 1.50, null, '{1,2,3,4,5}', '17:00', '19:00'),
         ($1, 'night', 'Night', 'flat', null, 250, '{0,1,2,3,4,5,6}', '22:00', '05:00')`,
      [rule.id],
    );
    // 5 km: subtotal 400 + 1000 = 1400. Times are UTC, the platform time zone in tests.
    const total = async (at) => {
      const result = await fare('xl', 5000, 600, at);
      return [result.total, result.surcharges.map((s) => s.code)];
    };
    assert.deepEqual(await total('2026-12-09T12:00:00Z'), [1400, []], 'Wednesday noon');
    assert.deepEqual(await total('2026-12-09T17:30:00Z'), [2100, ['peak']], 'Wednesday 17:30');
    assert.deepEqual(await total('2026-12-09T19:00:00Z'), [1400, []], 'the window end is exclusive');
    assert.deepEqual(await total('2026-12-12T17:30:00Z'), [1400, []], 'Saturday is not a peak day');
    assert.deepEqual(await total('2026-12-09T23:30:00Z'), [1650, ['night']], 'before midnight');
    assert.deepEqual(await total('2026-12-10T04:59:00Z'), [1650, ['night']], 'after midnight');

    const audited = await sql("select action from public.audit_logs where actor_id = $1 and action like 'fare_%'", [admin]);
    assert.deepEqual(audited.map((row) => row.action).sort(), ['fare_rules.insert', 'fare_surcharges.insert', 'fare_surcharges.insert']);
  });

  it('can be configured only with pricing.manage', async () => {
    const support = await createStaff('support');
    const passenger = await createFundedPassenger(0);
    for (const user of [support, passenger]) {
      await expectDbError(
        queryAs(user, "insert into public.fare_rules (vehicle_category, currency, base_fare, per_km, per_minute, minimum_fare) values ('standard', 'USD', 1, 1, 1, 1)"),
        { code: PERMISSION_DENIED },
      );
      await queryAs(user, 'update public.fare_rules set base_fare = 1');
    }
    assert.equal((await one("select base_fare from public.fare_rules where vehicle_category = 'standard' and is_active")).base_fare, 250);
    assert.ok((await queryAs(passenger, 'select 1 from public.fare_rules where is_active')).length >= 1, 'active pricing is visible to users');
  });
});
