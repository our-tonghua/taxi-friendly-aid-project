import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { after, describe, it } from 'node:test';
import {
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
  createEstimates,
  createFundedPassenger,
  createOnlineDriver,
  createUser,
  dispatchTick,
  expectDbError,
  offersFor,
  one,
  queryAs,
  randomArea,
  requestRide,
  sql,
  sqlWithoutTriggers,
  wallet,
} from './helpers/db.mjs';

after(async () => {
  await assertLedgerConsistent();
  await closePool();
});

const driverStatus = (driverId) =>
  one('select is_available, current_booking_id from public.driver_status where driver_id = $1', [driverId]);

describe('requesting a ride', () => {
  it('reserves the fare plus buffer and offers the ride to the nearest eligible drivers', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger(5000);
    const nearest = await createOnlineDriver(area.north(200));
    const second = await createOnlineDriver(area.north(800));
    const third = await createOnlineDriver(area.north(1500));
    const fourth = await createOnlineDriver(area.north(2500)); // outside the first batch of three
    const estimate = await createEstimate(passenger, area);

    const created = await requestRide(passenger, estimate.id);

    assert.equal(created.status, 'searching');
    assert.deepEqual(
      { estimated: created.estimated_fare, agreed: created.agreed_fare, driver: created.driver_id },
      { estimated: STANDARD_RIDE.fare, agreed: STANDARD_RIDE.fare, driver: null },
    );
    const cash = await wallet(passenger);
    assert.deepEqual({ balance: cash.balance, held: cash.held }, { balance: 5000, held: STANDARD_RIDE.reserve });

    const offers = await offersFor(created.id);
    assert.deepEqual(offers.map((offer) => offer.driver_id), [nearest, second, third], 'nearest first, batch of three');
    assert.ok(offers.every((offer) => offer.status === 'pending' && offer.round === 1));
    assert.ok(!offers.some((offer) => offer.driver_id === fourth));
    const pushed = await sql("select user_id from public.notifications where type = 'dispatch.offer' and data ->> 'booking_id' = $1", [created.id]);
    assert.equal(pushed.length, 3);
  });

  it('never offers a ride to drivers who are unavailable, unverified, suspended, stale, busy or in the wrong category', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const eligible = await createOnlineDriver(area.north(900));

    const unavailable = await createOnlineDriver(area.north(100));
    await queryAs(unavailable, 'select public.driver_set_availability(false)');
    const unverified = await createOnlineDriver(area.north(110));
    await sqlWithoutTriggers("update public.driver_profiles set verification_status = 'pending_review' where user_id = $1", [unverified]);
    const suspended = await createOnlineDriver(area.north(120));
    await sqlWithoutTriggers("update public.profiles set status = 'suspended' where id = $1", [suspended]);
    const stale = await createOnlineDriver(area.north(130));
    await sql("update public.driver_locations set recorded_at = now() - interval '5 minutes' where driver_id = $1", [stale]);
    const wrongCategory = await createOnlineDriver(area.north(140), { category: 'comfort' });
    const { driver: busy } = await createAcceptedRide();
    await sql(
      `update public.driver_locations set location = extensions.st_setsrid(extensions.st_makepoint($2, $3), 4326)::extensions.geography, recorded_at = now()
       where driver_id = $1`,
      [busy, area.longitude, area.north(150).latitude],
    );

    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    const offered = (await offersFor(created.id)).map((offer) => offer.driver_id);
    assert.deepEqual(offered, [eligible]);
    for (const excluded of [unavailable, unverified, suspended, stale, wrongCategory, busy]) {
      assert.ok(!offered.includes(excluded));
    }
  });

  it('refuses a request the wallet cannot cover, and reserves nothing', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger(STANDARD_RIDE.reserve - 1);
    const estimate = await createEstimate(passenger, area);
    await expectDbError(requestRide(passenger, estimate.id), { message: 'insufficient_funds' });
    assert.equal((await wallet(passenger)).held, 0);
    assert.deepEqual(await sql('select 1 from public.bookings where passenger_id = $1', [passenger]), []);
  });

  it('treats a retried request as the same booking and blocks a second active booking', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const [first, second] = [await createEstimate(passenger, area), await createEstimate(passenger, area)];
    const clientRequestId = randomUUID();

    const created = await requestRide(passenger, first.id, { clientRequestId });
    const retried = await requestRide(passenger, first.id, { clientRequestId });
    assert.equal(retried.id, created.id);
    assert.equal((await wallet(passenger)).held, STANDARD_RIDE.reserve, 'reserved once');

    await expectDbError(requestRide(passenger, second.id), { message: 'active_booking_exists' });
    assert.equal((await wallet(passenger)).held, STANDARD_RIDE.reserve);
  });

  it('creates one booking when the same request arrives many times at once', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const estimate = await createEstimate(passenger, area);
    const clientRequestId = randomUUID();
    const results = await Promise.all(Array.from({ length: 8 }, () => requestRide(passenger, estimate.id, { clientRequestId })));
    assert.equal(new Set(results.map((row) => row.id)).size, 1);
    assert.equal((await sql('select 1 from public.bookings where passenger_id = $1', [passenger])).length, 1);
    assert.equal((await wallet(passenger)).held, STANDARD_RIDE.reserve);
  });

  it("accepts only the caller's own, unexpired, unused estimate", async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const other = await createFundedPassenger();
    const theirs = await createEstimate(other, area);
    await expectDbError(requestRide(passenger, theirs.id), { message: 'estimate_not_found' });

    const expired = await createEstimate(passenger, area);
    await sql("update public.fare_estimates set expires_at = now() - interval '1 second' where id = $1", [expired.id]);
    await expectDbError(requestRide(passenger, expired.id), { message: 'estimate_expired' });

    const unverified = await createUser({ verified: false });
    await expectDbError(requestRide(unverified, (await createEstimate(unverified, area)).id), { message: 'email_not_verified' });
  });

  it('shows drivers a proposed fare next to the estimate, within configured bounds', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const driver = await createOnlineDriver(area.north(100));
    const estimate = await createEstimate(passenger, area);
    await expectDbError(requestRide(passenger, estimate.id, { proposedFare: 699 }), { message: 'proposed_fare_out_of_range' });
    await expectDbError(requestRide(passenger, estimate.id, { proposedFare: 3001 }), { message: 'proposed_fare_out_of_range' });

    const created = await requestRide(passenger, estimate.id, { proposedFare: 800 });
    assert.deepEqual(
      { estimated: created.estimated_fare, proposed: created.proposed_fare, agreed: created.agreed_fare },
      { estimated: 1000, proposed: 800, agreed: 800 },
    );
    const [offer] = await queryAs(driver, 'select * from public.my_pending_offers()');
    assert.deepEqual(
      { estimated: offer.estimated_fare, proposed: offer.proposed_fare, agreed: offer.agreed_fare, name: offer.passenger_name },
      { estimated: 1000, proposed: 800, agreed: 800, name: 'Pat' },
    );
  });
});

describe('accepting a ride', () => {
  it('assigns the ride to exactly one of many drivers accepting at the same moment', async () => {
    await sql("update private.settings set value = '8' where key = 'dispatch.batch_size'");
    try {
      const area = randomArea();
      const passenger = await createFundedPassenger();
      const drivers = [];
      for (let i = 0; i < 8; i += 1) drivers.push(await createOnlineDriver(area.north(100 + i * 50)));
      const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
      const offers = await offersFor(created.id);
      assert.equal(offers.length, 8);

      const results = await Promise.all(offers.map((offer) => acceptOffer(offer.driver_id, offer.id)));

      assert.equal(results.filter((result) => result === 'accepted').length, 1, 'exactly one winner');
      assert.equal(results.filter((result) => result === 'booking_already_taken').length, 7, 'everyone else gets a definite answer');
      const winner = offers[results.indexOf('accepted')].driver_id;
      const assigned = await booking(created.id);
      assert.deepEqual({ status: assigned.status, driver: assigned.driver_id }, { status: 'accepted', driver: winner });

      const finalOffers = await offersFor(created.id);
      assert.equal(finalOffers.filter((offer) => offer.status === 'accepted').length, 1);
      assert.equal(finalOffers.filter((offer) => offer.status === 'superseded').length, 7);
      const busy = await sql('select driver_id from public.driver_status where current_booking_id = $1', [created.id]);
      assert.deepEqual(busy, [{ driver_id: winner }], 'only the winner is marked busy');
    } finally {
      await sql("update private.settings set value = '3' where key = 'dispatch.batch_size'");
    }
  });

  it('is idempotent for the winner and final for the losers', async () => {
    const { driver, offerId, bookingId } = await createAcceptedRide();
    assert.equal(await acceptOffer(driver, offerId), 'accepted', 'a retry after a lost response still says accepted');
    assert.deepEqual(await driverStatus(driver), { is_available: false, current_booking_id: bookingId });
  });

  it('cannot be faked: an offer must exist and belong to the caller', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const offered = await createOnlineDriver(area.north(100));
    const outsider = await createApprovedDriver();
    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    const [offer] = await offersFor(created.id);

    for (const impostor of [outsider, passenger]) {
      await expectDbError(acceptOffer(impostor, offer.id), { message: 'offer_not_found' });
    }
    await expectDbError(acceptOffer(offered, randomUUID()), { message: 'offer_not_found' });
    await expectDbError(
      queryAs(outsider, "insert into public.booking_offers (booking_id, driver_id, round, distance_m, expires_at) values ($1, $2, 1, 0, now() + interval '1 minute')", [created.id, outsider]),
      { code: PERMISSION_DENIED },
    );
    assert.equal((await booking(created.id)).status, 'searching');
  });

  it('rejects an answer that arrives after the offer timed out', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const driver = await createOnlineDriver(area.north(100));
    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    const [offer] = await offersFor(created.id);
    await sql("update public.booking_offers set expires_at = now() - interval '1 second' where id = $1", [offer.id]);
    assert.equal(await acceptOffer(driver, offer.id), 'offer_expired');
    assert.equal((await booking(created.id)).status, 'searching');
  });

  it('tells a driver when the passenger cancelled first', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const driver = await createOnlineDriver(area.north(100));
    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    const [offer] = await offersFor(created.id);
    await queryAs(passenger, 'select public.cancel_booking($1)', [created.id]);
    assert.equal(await acceptOffer(driver, offer.id), 'booking_cancelled');
    assert.equal((await wallet(passenger)).held, 0, 'a free cancellation releases the reservation');
  });
});

describe('declining and the cooldown', () => {
  it('moves on to the next driver and excludes the decliner for the configured time', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    await sql("update private.settings set value = '1' where key = 'dispatch.batch_size'");
    try {
      const decliner = await createOnlineDriver(area.north(100));
      const next = await createOnlineDriver(area.north(600));
      const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
      const [offer] = await offersFor(created.id);
      assert.equal(offer.driver_id, decliner);

      await queryAs(decliner, 'select public.decline_booking_offer($1)', [offer.id]);
      await queryAs(decliner, 'select public.decline_booking_offer($1)', [offer.id]); // repeating changes nothing

      const offers = await offersFor(created.id);
      assert.deepEqual(
        offers.map((row) => [row.driver_id, row.status, row.round]),
        [[decliner, 'declined', 1], [next, 'pending', 2]],
      );
      const exclusion = await one(
        'select reason, extract(epoch from excluded_until - created_at)::int as seconds from public.declined_drivers where driver_id = $1 and passenger_id = $2',
        [decliner, passenger],
      );
      assert.deepEqual(exclusion, { reason: 'declined', seconds: 600 }, 'duration comes from dispatch.decline_cooldown_seconds');

      // The passenger gives up and requests again: the decliner must not be asked during the cooldown.
      await queryAs(passenger, 'select public.cancel_booking($1)', [created.id]);
      const again = await requestRide(passenger, (await createEstimate(passenger, area)).id);
      assert.deepEqual((await offersFor(again.id)).map((row) => row.driver_id), [next]);

      // Once the cooldown has passed, the driver is eligible again.
      await queryAs(passenger, 'select public.cancel_booking($1)', [again.id]);
      await sql("update public.declined_drivers set excluded_until = now() - interval '1 second' where driver_id = $1", [decliner]);
      const later = await requestRide(passenger, (await createEstimate(passenger, area)).id);
      assert.deepEqual((await offersFor(later.id)).map((row) => row.driver_id), [decliner]);
    } finally {
      await sql("update private.settings set value = '3' where key = 'dispatch.batch_size'");
    }
  });

  it("does not exclude the driver from other passengers' requests", async () => {
    const area = randomArea();
    const [first, second] = [await createFundedPassenger(), await createFundedPassenger()];
    const driver = await createOnlineDriver(area.north(100));
    const created = await requestRide(first, (await createEstimate(first, area)).id);
    await queryAs(driver, 'select public.decline_booking_offer($1)', [(await offersFor(created.id))[0].id]);

    const other = await requestRide(second, (await createEstimate(second, area)).id);
    assert.deepEqual((await offersFor(other.id)).map((row) => row.driver_id), [driver]);
  });
});

describe('when things go wrong', () => {
  it('keeps searching with no drivers, then expires and releases the reservation', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    assert.deepEqual(await offersFor(created.id), []);

    await dispatchTick();
    assert.equal((await booking(created.id)).status, 'searching');

    await sqlWithoutTriggers("update public.bookings set search_expires_at = now() - interval '1 second' where id = $1", [created.id]);
    await dispatchTick();
    const expired = await booking(created.id);
    assert.deepEqual({ status: expired.status, reason: expired.expiry_reason }, { status: 'expired', reason: 'no_drivers_available' });
    assert.equal((await wallet(passenger)).held, 0);
    assert.ok((await sql("select 1 from public.notifications where user_id = $1 and type = 'booking.expired'", [passenger])).length === 1);
  });

  it('offers the ride to other drivers when an offer is ignored', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    await sql("update private.settings set value = '1' where key = 'dispatch.batch_size'");
    try {
      const silent = await createOnlineDriver(area.north(100));
      const next = await createOnlineDriver(area.north(700));
      const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
      await sql("update public.booking_offers set expires_at = now() - interval '1 second' where booking_id = $1", [created.id]);

      await dispatchTick();
      const offers = await offersFor(created.id);
      assert.deepEqual(offers.map((row) => [row.driver_id, row.status]), [[silent, 'expired'], [next, 'pending']]);
    } finally {
      await sql("update private.settings set value = '3' where key = 'dispatch.batch_size'");
    }
  });

  it('withdraws the offer of a driver who goes unavailable', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const driver = await createOnlineDriver(area.north(100));
    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    await queryAs(driver, 'select public.driver_set_availability(false)');
    assert.deepEqual((await offersFor(created.id)).map((row) => row.status), ['expired']);
    assert.deepEqual(await queryAs(driver, 'select * from public.my_pending_offers()'), []);
  });

  it('returns the ride to dispatch when the driver cancels, and excludes that driver', async () => {
    const { area, passenger, driver, bookingId } = await createAcceptedRide();
    const replacement = await createOnlineDriver(area.north(400));

    await expectDbError(queryAs(driver, 'select public.driver_cancel_booking($1, $2)', [bookingId, '']), { message: 'reason_required' });
    await queryAs(driver, 'select public.driver_cancel_booking($1, $2)', [bookingId, 'Vehicle breakdown']);

    const reopened = await booking(bookingId);
    assert.deepEqual({ status: reopened.status, driver: reopened.driver_id }, { status: 'searching', driver: null });
    assert.deepEqual(await driverStatus(driver), { is_available: true, current_booking_id: null });
    const pending = (await offersFor(bookingId)).filter((offer) => offer.status === 'pending');
    assert.deepEqual(pending.map((offer) => offer.driver_id), [replacement]);
    assert.equal((await wallet(passenger)).held, STANDARD_RIDE.reserve, 'the reservation stays in place while searching');
    assert.equal((await one('select reason from public.declined_drivers where driver_id = $1', [driver])).reason, 'cancelled');
  });

  it('unassigns a driver who goes silent before pickup', async () => {
    const { driver, bookingId } = await createAcceptedRide();
    await sql("update public.driver_status set last_seen_at = now() - interval '10 minutes' where driver_id = $1", [driver]);
    await dispatchTick();
    assert.equal((await booking(bookingId)).status, 'searching');
    assert.deepEqual(await driverStatus(driver), { is_available: false, current_booking_id: null });
    assert.deepEqual(await sql('select 1 from public.driver_locations where driver_id = $1', [driver]), []);
  });
});

describe('booking privacy and tamper resistance', () => {
  it("hides a booking from everyone except its passenger and its assigned driver", async () => {
    const { area, passenger, driver, bookingId } = await createAcceptedRide();
    const stranger = await createFundedPassenger();
    const otherDriver = await createOnlineDriver(area.north(5000));

    const visibleTo = async (userId) => (await queryAs(userId, 'select 1 from public.bookings where id = $1', [bookingId])).length;
    assert.deepEqual(
      [await visibleTo(passenger), await visibleTo(driver), await visibleTo(stranger), await visibleTo(otherDriver)],
      [1, 1, 0, 0],
    );
    assert.deepEqual(await queryAs(stranger, 'select 1 from public.booking_events where booking_id = $1', [bookingId]), []);
    assert.deepEqual(await queryAs(stranger, 'select 1 from public.wallet_holds where booking_id = $1', [bookingId]), []);
    await expectDbError(queryAs(stranger, 'select public.booking_parties($1)', [bookingId]), { message: 'booking_not_found' });
    await expectDbError(queryAs(stranger, 'select public.booking_receipt($1)', [bookingId]), { message: 'booking_not_found' });
  });

  it('shows an offered driver the trip details but not the booking row', async () => {
    const area = randomArea();
    const passenger = await createFundedPassenger();
    const driver = await createOnlineDriver(area.north(100));
    const created = await requestRide(passenger, (await createEstimate(passenger, area)).id);
    assert.equal((await queryAs(driver, 'select * from public.my_pending_offers()')).length, 1);
    assert.deepEqual(await queryAs(driver, 'select 1 from public.bookings where id = $1', [created.id]), []);
  });

  it("reveals the driver's exact position to the passenger only while the ride is active", async () => {
    const { passenger, driver, bookingId } = await createAcceptedRide();
    const stranger = await createUser();
    const seenBy = async (userId) => (await queryAs(userId, 'select 1 from public.driver_locations where driver_id = $1', [driver])).length;
    assert.deepEqual([await seenBy(passenger), await seenBy(stranger)], [1, 0]);

    await queryAs(passenger, 'select public.cancel_booking($1)', [bookingId]);
    assert.equal(await seenBy(passenger), 0, 'no longer visible once the booking is closed');
  });

  it('gives clients no way to change a booking directly', async () => {
    const { passenger, driver, bookingId } = await createAcceptedRide();
    for (const user of [passenger, driver]) {
      for (const statement of [
        "update public.bookings set status = 'completed', final_fare = 1 where id = $1",
        'update public.bookings set agreed_fare = 1 where id = $1',
        'delete from public.bookings where id = $1',
      ]) {
        await expectDbError(queryAs(user, statement, [bookingId]), { code: PERMISSION_DENIED });
      }
    }
    await expectDbError(
      queryAs(driver, "update public.booking_offers set status = 'pending' where booking_id = $1", [bookingId]),
      { code: PERMISSION_DENIED },
    );
  });

  it('rejects status transitions that skip the state machine, even from privileged code', async () => {
    const { bookingId } = await createAcceptedRide();
    for (const illegal of ['in_progress', 'completed', 'expired']) {
      await expectDbError(
        sql(`update public.bookings set status = '${illegal}', final_fare = 1, completed_at = now() where id = $1`, [bookingId]),
        { message: 'invalid_status_transition' },
      );
    }
    await expectDbError(sql('update public.bookings set passenger_id = $2 where id = $1', [bookingId, await createUser()]), {
      message: 'booking_field_immutable',
    });
  });

  it('freezes a closed booking and its event log', async () => {
    const { passenger, bookingId } = await createAcceptedRide();
    await queryAs(passenger, 'select public.cancel_booking($1)', [bookingId]);
    await expectDbError(sql("update public.bookings set cancellation_reason = 'edited later' where id = $1", [bookingId]), { message: 'booking_closed' });
    await expectDbError(sql('delete from public.bookings where id = $1', [bookingId]), { message: 'immutable_record' });
    await expectDbError(sql("update public.booking_events set event_type = 'tampered' where booking_id = $1", [bookingId]), { message: 'immutable_record' });

    const events = await sql('select event_type, from_status, to_status from public.booking_events where booking_id = $1 order by created_at', [bookingId]);
    assert.deepEqual(
      events.filter((event) => event.event_type !== 'dispatch_round').map((event) => [event.from_status, event.to_status]),
      [[null, 'searching'], ['searching', 'accepted'], ['accepted', 'cancelled']],
    );
  });
});

describe('route options', () => {
  it('labels routes by what was measured and prices each one', async () => {
    const passenger = await createFundedPassenger();
    const estimates = await createEstimates(passenger, randomArea(), {
      routes: [
        { distance_m: 5000, duration_s: 900, traffic_aware: true },
        { distance_m: 6500, duration_s: 600, traffic_aware: true },
        { distance_m: 7000, duration_s: 1000 },
      ],
    });
    assert.deepEqual(estimates.map((row) => [row.route_label, row.total]), [
      ['shortest', 250 + 500 + 300 + 50],
      ['fastest', 250 + 650 + 200 + 50],
      ['alternative', 250 + 700 + 333 + 50],
    ]);
    const single = await createEstimates(passenger, randomArea());
    assert.equal(single[0].route_label, 'only', 'one route is not called fastest or shortest');
    assert.equal((await asUser(passenger, (db) => db.query('select 1 from public.fare_estimates'))).length, 4);
  });
});
