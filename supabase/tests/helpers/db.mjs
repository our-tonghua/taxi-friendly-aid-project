// Shared database access for the integration tests.
//
// Tests talk to a real PostgreSQL. `sql` runs as the superuser (test setup and
// assertions). `asUser`, `asAnon` and `asService` run a callback inside a
// transaction that has switched to the same database role and JWT claims that
// PostgREST would set for that caller, so RLS and grants apply exactly as they
// do in production.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import pg from 'pg';

const connectionString = process.env.DATABASE_URL;
if (!connectionString) {
  throw new Error('DATABASE_URL is not set. Run the suite with scripts/db-local.sh test');
}

// bigint columns (money in minor units) arrive as strings by default. Amounts in
// this system fit comfortably in a double, and numbers keep assertions readable.
pg.types.setTypeParser(pg.types.builtins.INT8, (value) => Number(value));

export const pool = new pg.Pool({ connectionString, max: 40 });
export const closePool = () => pool.end();

/** Run a statement as the superuser. Returns the rows. */
export async function sql(text, params = []) {
  return (await pool.query(text, params)).rows;
}

/**
 * Run one statement as the superuser with triggers disabled. For putting data
 * into a state that only the passage of time produces (an expired licence, an
 * old timestamp) without the triggers that guard normal edits reacting to it.
 */
export async function sqlWithoutTriggers(text, params = []) {
  const client = await pool.connect();
  try {
    await client.query('begin');
    await client.query("set local session_replication_role = 'replica'");
    const { rows } = await client.query(text, params);
    await client.query('commit');
    return rows;
  } catch (error) {
    await client.query('rollback').catch(() => {});
    throw error;
  } finally {
    client.release();
  }
}

/** First row of a superuser query, or undefined. */
export async function one(text, params = []) {
  return (await sql(text, params))[0];
}

async function withRole(role, claims, fn) {
  const client = await pool.connect();
  try {
    await client.query('begin');
    await client.query(
      "select set_config('role', $1, true), set_config('request.jwt.claims', $2, true)",
      [role, JSON.stringify(claims)],
    );
    const db = {
      client,
      query: async (text, params = []) => (await client.query(text, params)).rows,
      one: async (text, params = []) => (await client.query(text, params)).rows[0],
    };
    const result = await fn(db);
    await client.query('commit');
    return result;
  } catch (error) {
    await client.query('rollback').catch(() => {});
    throw error;
  } finally {
    client.release();
  }
}

/** Run `fn` as a signed-in user, exactly as a request carrying that user's JWT would. */
export const asUser = (userId, fn) =>
  withRole('authenticated', { sub: userId, role: 'authenticated' }, fn);

/** Run `fn` as an unauthenticated caller. */
export const asAnon = (fn) => withRole('anon', { role: 'anon' }, fn);

/** Run `fn` as an Edge Function holding the service-role key. */
export const asService = (fn) => withRole('service_role', { role: 'service_role' }, fn);

/** One-statement shorthand for `asUser`. */
export const queryAs = (userId, text, params = []) => asUser(userId, (db) => db.query(text, params));

/**
 * Assert that a promise rejects with a database error.
 * `expected.message` matches the stable error code the functions raise
 * (for example `insufficient_funds`); `expected.code` matches the SQLSTATE.
 */
export async function expectDbError(promise, expected) {
  await assert.rejects(promise, (error) => {
    if (expected.code) assert.equal(error.code, expected.code, `SQLSTATE of: ${error.message}`);
    if (expected.message) assert.equal(error.message, expected.message);
    return true;
  });
}

export const PERMISSION_DENIED = '42501';
export const BUSINESS_RULE = 'P0001';

// ── Factories ───────────────────────────────────────────────────────────────

/** Sign a user up the way Supabase Auth would: a row in auth.users with metadata. */
export async function createUser({ role = 'passenger', name = 'Test User', verified = true, metadata = {} } = {}) {
  const id = randomUUID();
  await sql(
    `insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data)
     values ($1, $2, $3, $4)`,
    [
      id,
      `${id}@example.test`,
      verified ? new Date() : null,
      JSON.stringify({ requested_role: role, full_name: name, ...metadata }),
    ],
  );
  return id;
}

/** A staff member. Roles are inserted directly: tests of the grant functions use the real path. */
export async function createStaff(role = 'admin') {
  const id = await createUser({ name: `Test ${role}` });
  await sql('insert into public.user_roles (user_id, role) values ($1, $2)', [id, role]);
  return id;
}

// ── Geography ───────────────────────────────────────────────────────────────

/**
 * A random spot on the map for one test. Dispatch and nearby queries are
 * spatial, so each test works in its own area and cannot see drivers created
 * by another test.
 */
export function randomArea() {
  const latitude = Number((Math.random() * 100 - 50).toFixed(3));
  const longitude = Number((Math.random() * 300 - 150).toFixed(3));
  return {
    latitude,
    longitude,
    /** A point `metres` north of the centre (1 degree of latitude is about 111.32 km). */
    north: (metres) => ({ latitude: latitude + metres / 111_320, longitude }),
  };
}

// ── Driver factories ────────────────────────────────────────────────────────

let plateCounter = 0;
const uniquePlate = () => `T${Date.now().toString(36).toUpperCase().slice(-6)}${(plateCounter++).toString(36).toUpperCase()}`;

/**
 * A driver who has passed verification. Set up directly in SQL for speed; the
 * onboarding and review functions have their own tests that use the real path.
 */
export async function createApprovedDriver({ category = 'standard', name = 'Test Driver' } = {}) {
  const id = await createUser({ role: 'driver', name });
  await sql("update public.profiles set phone = '+14155550123' where id = $1", [id]);
  await sql(
    `insert into public.vehicles (driver_id, registration_number, make, model, color, category)
     values ($1, $2, 'Toyota', 'Prius', 'White', $3)`,
    [id, uniquePlate(), category],
  );
  await sql(
    `insert into public.driver_documents (driver_id, document_type, storage_path, status)
     select $1::uuid, t::public.driver_document_type, $1::text || '/' || t || '-' || gen_random_uuid() || '.pdf', 'approved'
     from jsonb_array_elements_text(private.setting('driver.required_documents')) as t`,
    [id],
  );
  await sql(
    `update public.driver_profiles
     set license_number = 'DL' || upper(substr(md5($1::text), 1, 8)), license_country = 'US',
         license_expires_on = current_date + 365, verification_status = 'approved'
     where user_id = $1::uuid`,
    [id],
  );
  return id;
}

/** Put a driver on the road at a position, through the real client functions. */
export async function goOnline(driverId, { latitude, longitude }) {
  await asUser(driverId, async (db) => {
    await db.query('select public.driver_set_availability(true)');
    await db.query('select public.driver_update_location($1, $2)', [latitude, longitude]);
  });
}

/** An approved driver who is available at the given position. */
export async function createOnlineDriver(position, options = {}) {
  const id = await createApprovedDriver(options);
  await goOnline(id, position);
  return id;
}

// ── Wallet helpers ──────────────────────────────────────────────────────────

/** Balance, reserved and available amounts of one of a user's wallet accounts. */
export async function wallet(userId, kind = 'user_cash') {
  return one(
    'select id, balance, held, available, is_frozen from public.wallet_accounts where owner_id = $1 and kind = $2',
    [userId, kind],
  );
}

export const platformAccount = (kind) =>
  one('select id, balance from public.wallet_accounts where owner_id is null and kind = $1', [kind]);

/**
 * Add money to a wallet the way production does: a payment intent, then the
 * provider's success event, both through the service-role functions.
 */
export async function fundWallet(userId, amount) {
  const reference = `pi_${randomUUID()}`;
  return asService(async (db) => {
    await db.query("select public.service_create_payment_intent($1, 'testpay', $2, $3, 'USD')", [userId, reference, amount]);
    const [{ outcome }] = await db.query(
      "select public.service_record_payment_event('testpay', $1, 'payment.succeeded', $2, $3, 'USD') as outcome",
      [`evt_${randomUUID()}`, reference, amount],
    );
    assert.equal(outcome, 'applied');
    return reference;
  });
}

/** Asserts the ledger is internally consistent. Call at the end of money tests. */
export async function assertLedgerConsistent() {
  assert.deepEqual(await sql('select * from private.ledger_discrepancies()'), []);
}

// ── Fares and bookings ──────────────────────────────────────────────────────

/**
 * The pricing used by booking tests. A 5 km, 10 minute standard ride costs
 * exactly 1000: 250 base + 500 distance + 200 time + 50 booking fee.
 */
export const FARE = {
  base_fare: 250, per_km: 100, per_minute: 20, minimum_fare: 500, booking_fee: 50,
  free_waiting_seconds: 180, waiting_per_minute: 30, cancellation_fee: 300, cancellation_grace_seconds: 120,
};
export const STANDARD_RIDE = { distance: 5000, duration: 600, fare: 1000, reserve: 1200, commission: 150 };

/** Make sure the standard and comfort categories have the test pricing. Safe to call repeatedly. */
export async function ensureFareRules() {
  for (const category of ['standard', 'comfort']) {
    await sql(
      `insert into public.fare_rules
         (vehicle_category, currency, base_fare, per_km, per_minute, minimum_fare, booking_fee,
          free_waiting_seconds, waiting_per_minute, cancellation_fee, cancellation_grace_seconds)
       select $1, 'USD', $2, $3, $4, $5, $6, $7, $8, $9, $10
       where not exists (select 1 from public.fare_rules where vehicle_category = $1 and is_active)`,
      [category, FARE.base_fare, FARE.per_km, FARE.per_minute, FARE.minimum_fare, FARE.booking_fee,
        FARE.free_waiting_seconds, FARE.waiting_per_minute, FARE.cancellation_fee, FARE.cancellation_grace_seconds],
    );
  }
}

/** A passenger with a confirmed email and money in the wallet. */
export async function createFundedPassenger(amount = 10_000) {
  const id = await createUser({ name: 'Pat Passenger' });
  if (amount > 0) await fundWallet(id, amount);
  return id;
}

/**
 * Price a trip the way the estimate-fare edge function does. Returns the
 * stored estimates, one per route option.
 */
export async function createEstimates(passengerId, area, { category = 'standard', routes, dropoffMetres = 5000 } = {}) {
  await ensureFareRules();
  const pickup = { latitude: area.latitude, longitude: area.longitude, address: '1 Pickup Street' };
  const dropoff = { ...area.north(dropoffMetres), address: '99 Dropoff Avenue' };
  return asService((db) =>
    db.query('select * from public.service_create_fare_estimates($1, $2, $3, $4, $5)', [
      passengerId, category, JSON.stringify(pickup), JSON.stringify(dropoff),
      JSON.stringify(routes ?? [{ distance_m: STANDARD_RIDE.distance, duration_s: STANDARD_RIDE.duration, traffic_aware: true }]),
    ]),
  );
}

export const createEstimate = async (passengerId, area, options) => (await createEstimates(passengerId, area, options))[0];

/** Request a ride as the passenger. Returns the booking row. */
export function requestRide(passengerId, estimateId, { proposedFare = null, useReward = true, clientRequestId = randomUUID() } = {}) {
  return asUser(passengerId, (db) =>
    db.one('select * from public.request_booking($1, $2, $3, $4)', [estimateId, clientRequestId, proposedFare, useReward]),
  );
}

export const offersFor = (bookingId) =>
  sql('select id, driver_id, status, round, distance_m from public.booking_offers where booking_id = $1 order by distance_m, offered_at', [bookingId]);

export const acceptOffer = async (driverId, offerId) =>
  (await asUser(driverId, (db) => db.one('select public.accept_booking_offer($1) as result', [offerId]))).result;

export const booking = (bookingId) => one('select * from public.bookings where id = $1', [bookingId]);

/**
 * A booking that one driver has accepted: funded passenger, online driver at
 * the pickup point, estimate, request, acceptance. Returns everything involved.
 */
export async function createAcceptedRide({ funds = 10_000, requestOptions = {} } = {}) {
  const area = randomArea();
  const passenger = await createFundedPassenger(funds);
  const driver = await createOnlineDriver(area.north(100));
  const estimate = await createEstimate(passenger, area);
  const requested = await requestRide(passenger, estimate.id, requestOptions);
  const [offer] = await offersFor(requested.id);
  assert.equal(await acceptOffer(driver, offer.id), 'accepted');
  return { area, passenger, driver, estimate, bookingId: requested.id, offerId: offer.id };
}

/** Run the periodic dispatch job, as pg_cron does in production. */
export const dispatchTick = () => sql('select private.dispatch_tick()');
