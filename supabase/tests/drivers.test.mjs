import assert from 'node:assert/strict';
import { after, describe, it } from 'node:test';
import {
  BUSINESS_RULE,
  PERMISSION_DENIED,
  asUser,
  closePool,
  createApprovedDriver,
  createOnlineDriver,
  createStaff,
  createUser,
  expectDbError,
  one,
  queryAs,
  randomArea,
  sql,
  sqlWithoutTriggers,
} from './helpers/db.mjs';

after(closePool);

const REQUIRED_DOCUMENTS = ['driving_license', 'vehicle_registration', 'insurance', 'identity'];

/** Fill in everything a new driver must provide, through the client-facing tables. */
async function completeOnboarding(driverId, { documents = REQUIRED_DOCUMENTS } = {}) {
  await asUser(driverId, async (db) => {
    await db.query("update public.profiles set full_name = 'Dana Driver', phone = '+14155550111' where id = $1", [driverId]);
    await db.query(
      "update public.driver_profiles set license_number = 'd-123 4567', license_country = 'us', license_expires_on = current_date + 400 where user_id = $1",
      [driverId],
    );
    await db.query(
      `insert into public.vehicles (registration_number, make, model, color, model_year, category)
       values ($1, 'Skoda', 'Octavia', 'Silver', 2022, 'standard')`,
      [`ab-${Math.floor(Math.random() * 90000 + 10000)} c`],
    );
    for (const type of documents) {
      await db.query('insert into public.driver_documents (document_type, storage_path) values ($1, $2)', [
        type,
        `${driverId}/${type}-${Math.random().toString(36).slice(2)}.pdf`,
      ]);
    }
  });
}

const statusOf = async (driverId) =>
  (await one('select verification_status from public.driver_profiles where user_id = $1', [driverId])).verification_status;

describe('driver onboarding', () => {
  it('starts every driver as an unverified draft with a status row', async () => {
    const driver = await createUser({ role: 'driver' });
    assert.equal(await statusOf(driver), 'draft');
    const status = await one('select is_available, current_booking_id from public.driver_status where driver_id = $1', [driver]);
    assert.deepEqual(status, { is_available: false, current_booking_id: null });
  });

  it('lets a passenger start driver onboarding on the same account', async () => {
    const user = await createUser();
    await queryAs(user, 'select public.become_driver()');
    await queryAs(user, 'select public.become_driver()'); // idempotent
    assert.equal(await statusOf(user), 'draft');
    const roles = await sql('select role from public.user_roles where user_id = $1 order by role', [user]);
    assert.deepEqual(roles.map((row) => row.role), ['passenger', 'driver']);
  });

  it('refuses a vehicle from someone who is not a driver', async () => {
    const passenger = await createUser();
    await expectDbError(
      queryAs(passenger, "insert into public.vehicles (registration_number, make, model, color) values ('XY12345', 'A', 'B', 'C')"),
      { code: '23503' },
    );
  });

  it('stores plates and licence numbers in canonical form', async () => {
    const driver = await createUser({ role: 'driver' });
    await completeOnboarding(driver);
    const profile = await one('select license_number, license_country from public.driver_profiles where user_id = $1', [driver]);
    assert.deepEqual(profile, { license_number: 'D-1234567', license_country: 'US' });
    const vehicle = await one('select registration_number from public.vehicles where driver_id = $1', [driver]);
    assert.match(vehicle.registration_number, /^AB\d{5}C$/);
  });

  it('reports what is missing and blocks submission until it is provided', async () => {
    const driver = await createUser({ role: 'driver', name: '' });
    const before = await asUser(driver, (db) => db.one('select * from public.driver_onboarding_status()'));
    assert.equal(before.verification_status, 'draft');
    assert.deepEqual(before.missing, [
      'name_and_phone', 'license_details', 'valid_license_expiry', 'active_vehicle',
      ...REQUIRED_DOCUMENTS.map((type) => `document:${type}`),
    ]);
    await expectDbError(queryAs(driver, 'select public.driver_submit_for_review()'), {
      code: BUSINESS_RULE, message: 'requirements_missing',
    });

    await completeOnboarding(driver, { documents: REQUIRED_DOCUMENTS.slice(1) });
    const partial = await asUser(driver, (db) => db.one('select missing from public.driver_onboarding_status()'));
    assert.deepEqual(partial.missing, ['document:driving_license']);
  });

  it('does not let a driver verify themselves', async () => {
    const driver = await createUser({ role: 'driver' });
    await completeOnboarding(driver);
    await expectDbError(
      queryAs(driver, "update public.driver_profiles set verification_status = 'approved' where user_id = $1", [driver]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(driver, "update public.driver_profiles set rating_average = 5, rating_count = 999 where user_id = $1", [driver]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(driver, "insert into public.driver_documents (document_type, storage_path, status) values ('insurance', $1, 'approved')", [`${driver}/self-approved-insurance.pdf`]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(driver, "update public.driver_documents set status = 'approved' where driver_id = $1", [driver]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(driver, "select public.admin_review_driver($1, 'approved')", [driver]),
      { code: PERMISSION_DENIED },
    );
  });

  it("rejects a document that points into another user's folder", async () => {
    const driver = await createUser({ role: 'driver' });
    const victim = await createUser({ role: 'driver' });
    await expectDbError(
      queryAs(driver, "insert into public.driver_documents (document_type, storage_path) values ('identity', $1)", [`${victim}/stolen-identity-document.pdf`]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(driver, "insert into public.driver_documents (driver_id, document_type, storage_path) values ($1, 'identity', $2)", [victim, `${victim}/planted-identity-document.pdf`]),
      { code: PERMISSION_DENIED },
    );
  });

  it("keeps one driver's profile, vehicle and documents invisible to another", async () => {
    const driver = await createUser({ role: 'driver' });
    const other = await createUser({ role: 'driver' });
    await completeOnboarding(driver);
    for (const table of ['driver_profiles', 'vehicles', 'driver_documents', 'driver_status']) {
      const key = table === 'driver_profiles' ? 'user_id' : 'driver_id';
      assert.deepEqual(await queryAs(other, `select 1 from public.${table} where ${key} = $1`, [driver]), [], table);
    }
  });
});

describe('driver verification by staff', () => {
  it('approves a driver only after every required document is approved', async () => {
    const admin = await createStaff('admin');
    const driver = await createUser({ role: 'driver' });
    await completeOnboarding(driver);
    await queryAs(driver, 'select public.driver_submit_for_review()');
    assert.equal(await statusOf(driver), 'pending_review');

    await expectDbError(queryAs(admin, "select public.admin_review_driver($1, 'approved')", [driver]), {
      code: BUSINESS_RULE, message: 'requirements_not_approved',
    });

    const documents = await sql('select id from public.driver_documents where driver_id = $1', [driver]);
    for (const { id } of documents) {
      await queryAs(admin, 'select public.admin_review_driver_document($1, true)', [id]);
    }
    await queryAs(admin, "select public.admin_review_driver($1, 'approved')", [driver]);
    assert.equal(await statusOf(driver), 'approved');
    assert.equal((await one('select private.driver_ineligibility($1) as reason', [driver])).reason, null);

    const audit = await sql("select action from public.audit_logs where actor_id = $1 and action like 'driver.%'", [admin]);
    assert.equal(audit.filter((row) => row.action === 'driver.review_document').length, documents.length);
    assert.equal(audit.filter((row) => row.action === 'driver.review').length, 1);

    const notices = await sql('select type from public.notifications where user_id = $1', [driver]);
    assert.ok(notices.some((row) => row.type === 'driver.verification_approved'));
  });

  it('requires a reason to reject, and lets the driver fix and resubmit', async () => {
    const admin = await createStaff('admin');
    const driver = await createUser({ role: 'driver' });
    await completeOnboarding(driver);
    await queryAs(driver, 'select public.driver_submit_for_review()');

    await expectDbError(queryAs(admin, "select public.admin_review_driver($1, 'rejected')", [driver]), {
      code: BUSINESS_RULE, message: 'reason_required',
    });
    await queryAs(admin, "select public.admin_review_driver($1, 'rejected', 'Insurance document is unreadable')", [driver]);
    assert.equal(await statusOf(driver), 'rejected');

    await queryAs(driver, 'select public.driver_submit_for_review()');
    assert.equal(await statusOf(driver), 'pending_review');
  });

  it('does not count an expired or rejected document', async () => {
    const admin = await createStaff('admin');
    const driver = await createUser({ role: 'driver' });
    await completeOnboarding(driver);
    await sql("update public.driver_documents set expires_on = current_date - 1 where driver_id = $1 and document_type = 'insurance'", [driver]);
    await expectDbError(queryAs(driver, 'select public.driver_submit_for_review()'), { message: 'requirements_missing' });

    await sql("update public.driver_documents set expires_on = null where driver_id = $1", [driver]);
    await queryAs(driver, 'select public.driver_submit_for_review()');
    const identity = await one("select id from public.driver_documents where driver_id = $1 and document_type = 'identity'", [driver]);
    await queryAs(admin, "select public.admin_review_driver_document($1, false, 'Photo does not match the licence')", [identity.id]);
    await expectDbError(
      queryAs(admin, 'select public.admin_review_driver_document($1, true)', [identity.id]),
      { message: 'document_already_reviewed' },
    );
    await sql("update public.driver_documents set status = 'approved' where driver_id = $1 and status = 'pending'", [driver]);
    await expectDbError(queryAs(admin, "select public.admin_review_driver($1, 'approved')", [driver]), {
      message: 'requirements_not_approved',
    });
  });

  it('is closed to support staff without drivers.verify, who can still read', async () => {
    const support = await createStaff('support');
    const driver = await createUser({ role: 'driver' });
    await completeOnboarding(driver);
    await queryAs(driver, 'select public.driver_submit_for_review()');

    assert.equal((await queryAs(support, 'select 1 from public.driver_documents where driver_id = $1', [driver])).length, REQUIRED_DOCUMENTS.length);
    await expectDbError(queryAs(support, "select public.admin_review_driver($1, 'rejected', 'Not my call')", [driver]), {
      code: PERMISSION_DENIED,
    });
  });

  it('sends an approved driver back to review when an identifying detail changes', async () => {
    const licenceChanger = await createApprovedDriver();
    await queryAs(licenceChanger, "update public.driver_profiles set license_number = 'NEW99887' where user_id = $1", [licenceChanger]);
    assert.equal(await statusOf(licenceChanger), 'pending_review');

    const plateChanger = await createApprovedDriver();
    await queryAs(plateChanger, "update public.vehicles set color = 'Blue' where driver_id = $1", [plateChanger]);
    assert.equal(await statusOf(plateChanger), 'approved', 'a cosmetic change does not need review');
    await queryAs(plateChanger, "update public.vehicles set registration_number = 'ZZ99ZZZ' where driver_id = $1", [plateChanger]);
    assert.equal(await statusOf(plateChanger), 'pending_review');
  });

  it('does not let two drivers be active on the same plate', async () => {
    const first = await createApprovedDriver();
    const second = await createUser({ role: 'driver' });
    const plate = (await one('select registration_number from public.vehicles where driver_id = $1', [first])).registration_number;
    await expectDbError(
      queryAs(second, "insert into public.vehicles (registration_number, make, model, color) values ($1, 'A', 'B', 'C')", [plate]),
      { code: '23505' },
    );
  });
});

describe('availability and location', () => {
  it('lets only an eligible driver go available', async () => {
    const draft = await createUser({ role: 'driver' });
    await expectDbError(queryAs(draft, 'select public.driver_set_availability(true)'), { message: 'driver_not_verified' });

    const expired = await createApprovedDriver();
    await sqlWithoutTriggers('update public.driver_profiles set license_expires_on = current_date where user_id = $1', [expired]);
    await expectDbError(queryAs(expired, 'select public.driver_set_availability(true)'), { message: 'license_expired' });

    const passenger = await createUser();
    await expectDbError(queryAs(passenger, 'select public.driver_set_availability(true)'), { message: 'not_a_driver' });

    const driver = await createApprovedDriver();
    await queryAs(driver, 'select public.driver_set_availability(true)');
    assert.equal((await one('select is_available from public.driver_status where driver_id = $1', [driver])).is_available, true);
  });

  it('accepts positions only while available, and throttles them', async () => {
    const area = randomArea();
    const driver = await createApprovedDriver();
    await expectDbError(
      queryAs(driver, 'select public.driver_update_location($1, $2)', [area.latitude, area.longitude]),
      { code: BUSINESS_RULE, message: 'location_not_expected' },
    );

    await queryAs(driver, 'select public.driver_set_availability(true)');
    const [first] = await queryAs(driver, 'select public.driver_update_location($1, $2, 725, 12.5, 4) as stored', [area.latitude, area.longitude]);
    const [second] = await queryAs(driver, 'select public.driver_update_location($1, $2) as stored', [area.latitude + 0.01, area.longitude]);
    assert.deepEqual([first.stored, second.stored], [true, false], 'second update inside the minimum interval is dropped');

    const stored = await one(
      `select round(extensions.st_y(location::extensions.geometry)::numeric, 3)::float as latitude, heading_deg
       from public.driver_locations where driver_id = $1`,
      [driver],
    );
    assert.deepEqual(stored, { latitude: area.latitude, heading_deg: 5 });

    await expectDbError(queryAs(driver, 'select public.driver_update_location(91, 0)'), { message: 'invalid_coordinates' });
  });

  it('deletes the stored position when the driver goes unavailable', async () => {
    const driver = await createOnlineDriver(randomArea());
    assert.equal((await sql('select 1 from public.driver_locations where driver_id = $1', [driver])).length, 1);
    await queryAs(driver, 'select public.driver_set_availability(false)');
    assert.equal((await sql('select 1 from public.driver_locations where driver_id = $1', [driver])).length, 0);
  });

  it('takes a driver off the road when verification or the account is suspended', async () => {
    const admin = await createStaff('admin');
    const suspendedDriver = await createOnlineDriver(randomArea());
    await queryAs(admin, "select public.admin_review_driver($1, 'suspended', 'Passenger safety complaint')", [suspendedDriver]);
    const afterReview = await one('select is_available from public.driver_status where driver_id = $1', [suspendedDriver]);
    assert.equal(afterReview.is_available, false);
    assert.equal((await sql('select 1 from public.driver_locations where driver_id = $1', [suspendedDriver])).length, 0);
    await expectDbError(queryAs(suspendedDriver, 'select public.driver_set_availability(true)'), { message: 'driver_not_verified' });

    const bannedDriver = await createOnlineDriver(randomArea());
    await queryAs(admin, "select public.admin_set_account_status($1, 'suspended', 'Fraud investigation')", [bannedDriver]);
    assert.equal((await one('select is_available from public.driver_status where driver_id = $1', [bannedDriver])).is_available, false);
    await expectDbError(queryAs(bannedDriver, 'select public.driver_set_availability(true)'), { message: 'account_not_active' });

    const editedDriver = await createOnlineDriver(randomArea());
    await queryAs(editedDriver, "update public.driver_profiles set license_number = 'CHANGED123' where user_id = $1", [editedDriver]);
    assert.equal((await one('select is_available from public.driver_status where driver_id = $1', [editedDriver])).is_available, false,
      'an edit that triggers re-verification also ends availability');
  });

  it("never exposes a driver's position to other users directly", async () => {
    const driver = await createOnlineDriver(randomArea());
    const passenger = await createUser();
    const otherDriver = await createApprovedDriver();
    assert.equal((await queryAs(driver, 'select 1 from public.driver_locations')).length, 1, 'own row only');
    assert.deepEqual(await queryAs(passenger, 'select 1 from public.driver_locations where driver_id = $1', [driver]), []);
    assert.deepEqual(await queryAs(otherDriver, 'select 1 from public.driver_locations where driver_id = $1', [driver]), []);
    await expectDbError(
      queryAs(driver, 'update public.driver_locations set recorded_at = now() where driver_id = $1', [driver]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(driver, 'update public.driver_status set is_available = true where driver_id = $1', [driver]),
      { code: PERMISSION_DENIED },
    );
  });
});

describe('nearby drivers for the passenger map', () => {
  it('returns coarse, anonymous points for drivers who can take a ride, nearest first', async () => {
    const area = randomArea();
    const passenger = await createUser();
    const near = await createOnlineDriver(area.north(300), { category: 'comfort' });
    const far = await createOnlineDriver(area.north(1500));
    await createOnlineDriver(area.north(9000)); // beyond the radius cap
    const offline = await createOnlineDriver(area.north(500));
    await queryAs(offline, 'select public.driver_set_availability(false)');
    const stale = await createOnlineDriver(area.north(600));
    await sql("update public.driver_locations set recorded_at = now() - interval '10 minutes' where driver_id = $1", [stale]);
    const suspended = await createOnlineDriver(area.north(700));
    await sql("update public.profiles set status = 'suspended' where id = $1", [suspended]);
    await sql('update public.driver_status set is_available = true, available_since = now() where driver_id = $1', [suspended]);

    const rows = await queryAs(passenger, 'select * from public.nearby_drivers($1, $2, 100000)', [area.latitude, area.longitude]);
    assert.equal(rows.length, 2, 'only the two eligible drivers inside the capped radius');
    assert.deepEqual(Object.keys(rows[0]).sort(), ['category', 'heading_deg', 'latitude', 'longitude'], 'no identifiers');
    assert.deepEqual(rows.map((row) => row.category), ['comfort', 'standard'], 'nearest first');
    for (const row of rows) {
      assert.equal(row.latitude, Number(row.latitude.toFixed(3)), 'latitude is rounded to 3 decimals');
    }
    assert.ok(near && far);
  });

  it('does not show a driver their own marker and requires a signed-in, active user', async () => {
    const area = randomArea();
    const driver = await createOnlineDriver(area);
    assert.deepEqual(await queryAs(driver, 'select * from public.nearby_drivers($1, $2)', [area.latitude, area.longitude]), []);

    const banned = await createUser();
    await sql("update public.profiles set status = 'suspended' where id = $1", [banned]);
    await expectDbError(
      queryAs(banned, 'select * from public.nearby_drivers($1, $2)', [area.latitude, area.longitude]),
      { message: 'account_not_active' },
    );
  });
});

describe('verification document storage', () => {
  const upload = (userId, name) =>
    queryAs(userId, "insert into storage.objects (bucket_id, name, owner_id) values ('driver-documents', $1, $2)", [name, userId]);

  it("lets a driver upload and read only inside their own folder", async () => {
    const driver = await createUser({ role: 'driver' });
    const other = await createUser({ role: 'driver' });
    await upload(driver, `${driver}/licence.jpg`);
    await expectDbError(upload(driver, `${other}/licence.jpg`), { code: PERMISSION_DENIED });

    assert.equal((await queryAs(driver, "select 1 from storage.objects where bucket_id = 'driver-documents'")).length, 1);
    assert.deepEqual(await queryAs(other, "select 1 from storage.objects where bucket_id = 'driver-documents' and name like $1", [`${driver}/%`]), []);
  });

  it('lets staff with drivers.read open the files, and passengers not', async () => {
    const driver = await createUser({ role: 'driver' });
    const support = await createStaff('support');
    const passenger = await createUser();
    await upload(driver, `${driver}/insurance.pdf`);
    const visible = (userId) => queryAs(userId, "select 1 from storage.objects where name = $1", [`${driver}/insurance.pdf`]);
    assert.equal((await visible(support)).length, 1);
    assert.equal((await visible(passenger)).length, 0);
  });
});
