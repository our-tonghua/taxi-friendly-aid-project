// Guards the API surface as a whole. These tests fail when a migration adds a
// table without RLS, exposes something to anonymous callers, or makes a
// function callable by clients without it being added to the allowlists below.
// Adding an entry here is a deliberate, reviewable act.
import assert from 'node:assert/strict';
import { after, describe, it } from 'node:test';
import { closePool, sql } from './helpers/db.mjs';

after(closePool);

/** Functions in `public` that a signed-in user may call. Each checks its own authorization. */
const CLIENT_FUNCTIONS = [
  'accept_booking_offer(uuid)',
  'admin_adjust_wallet(uuid,wallet_account_kind,bigint,text,text)',
  'admin_cancel_booking(uuid,text)',
  'admin_grant_reward(uuid,uuid,bigint,text,text)',
  'admin_grant_role(uuid,app_role,text)',
  'admin_list_settings()',
  'admin_review_driver(uuid,driver_verification_status,text)',
  'admin_review_driver_document(uuid,boolean,text)',
  'admin_revoke_role(uuid,app_role,text)',
  'admin_set_account_status(uuid,account_status,text)',
  'admin_set_user_permission(uuid,app_permission,boolean,text)',
  'admin_update_setting(text,jsonb,text)',
  'become_driver()',
  'booking_parties(uuid)',
  'booking_receipt(uuid)',
  'cancel_booking(uuid,text)',
  'change_destination(uuid,uuid)',
  'complete_ride(uuid)',
  'decline_booking_offer(uuid)',
  'driver_arrived(uuid)',
  'driver_cancel_booking(uuid,text)',
  'driver_onboarding_status()',
  'driver_set_availability(boolean)',
  'driver_submit_for_review()',
  'driver_update_location(double precision,double precision,integer,real,real)',
  'my_pending_offers()',
  'my_referral_code()',
  'nearby_drivers(double precision,double precision,integer)',
  'redeem_referral_code(text)',
  'register_device_token(text)',
  'request_booking(uuid,uuid,bigint,boolean)',
  'reward_daily_checkin()',
  'start_ride(uuid)',
  'unregister_device_token(text)',
];

/** Functions in `public` reserved for Edge Functions holding the service-role key. */
const SERVICE_ONLY_FUNCTIONS = [
  'service_bootstrap_admin(uuid)',
  'service_claim_pending_pushes(integer)',
  'service_complete_push(uuid,boolean,text[])',
  'service_create_fare_estimates(uuid,vehicle_category,jsonb,jsonb,jsonb)',
  'service_create_payment_intent(uuid,text,text,bigint,text)',
  'service_record_payment_event(text,text,text,text,bigint,text,jsonb)',
];

/** Predicates in `private` that RLS policies call on behalf of the signed-in user. */
const POLICY_PREDICATES = [
  'private.has_permission(uuid,app_permission)',
  'private.has_role(uuid,app_role)',
  'private.is_active(uuid)',
  'private.is_booking_party(uuid)',
  'private.is_staff(uuid)',
  'private.owns_wallet_account(uuid)',
];

/** Direct table writes allowed to signed-in users (always further limited by RLS). */
const CLIENT_WRITES = [
  'driver_documents: DELETE',
  'driver_documents: INSERT (document_type, expires_on, storage_path)',
  'driver_profiles: UPDATE (license_country, license_expires_on, license_number)',
  'fare_rules: INSERT (base_fare, booking_fee, cancellation_fee, cancellation_grace_seconds, currency, free_waiting_seconds, is_active, minimum_fare, per_km, per_minute, vehicle_category, waiting_per_minute)',
  'fare_rules: UPDATE (base_fare, booking_fee, cancellation_fee, cancellation_grace_seconds, free_waiting_seconds, is_active, minimum_fare, per_km, per_minute, waiting_per_minute)',
  'fare_surcharges: DELETE',
  'fare_surcharges: INSERT (code, days_of_week, ends_local, fare_rule_id, flat_amount, is_active, kind, label, multiplier, starts_local)',
  'fare_surcharges: UPDATE (days_of_week, ends_local, flat_amount, is_active, kind, label, multiplier, starts_local)',
  'notifications: UPDATE (read_at)',
  'payment_methods: DELETE',
  'profiles: UPDATE (avatar_path, full_name, locale, phone)',
  'reward_campaigns: INSERT (amount, code, credit_ttl_days, description, ends_at, is_active, name, per_user_limit, starts_at, streak_amounts, total_budget, trigger)',
  'reward_campaigns: UPDATE (amount, credit_ttl_days, description, ends_at, is_active, name, per_user_limit, starts_at, streak_amounts, total_budget)',
  'vehicles: INSERT (category, color, make, model, model_year, registration_number, seats, vin)',
  'vehicles: UPDATE (category, color, is_active, make, model, model_year, registration_number, seats, vin)',
];

const ownFunctions = `
  select p.oid, n.nspname as schema, p.oid::regprocedure::text as signature, p.prosecdef, p.proconfig
  from pg_proc p
  join pg_namespace n on n.oid = p.pronamespace
  where n.nspname in ('public', 'private')
    and not exists (select 1 from pg_depend d where d.objid = p.oid and d.deptype = 'e')`;

describe('tables', () => {
  it('all have row-level security enabled', async () => {
    const unprotected = await sql(`
      select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
      where n.nspname = 'public' and c.relkind in ('r', 'p') and not c.relrowsecurity
        and not exists (select 1 from pg_depend d where d.objid = c.oid and d.deptype = 'e')`);
    assert.deepEqual(unprotected.map((row) => row.relname), []);
  });

  it('grant nothing to anonymous callers', async () => {
    const exposed = await sql(`
      select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
      where n.nspname in ('public', 'private') and c.relkind in ('r', 'p', 'v', 'm', 'S')
        and not exists (select 1 from pg_depend d where d.objid = c.oid and d.deptype = 'e')
        and (has_table_privilege('anon', c.oid, 'SELECT, INSERT, UPDATE, DELETE, TRUNCATE')
          or (c.relkind <> 'S' and has_any_column_privilege('anon', c.oid, 'SELECT, INSERT, UPDATE')))`);
    assert.deepEqual(exposed.map((row) => row.relname), []);
  });

  it('are writable by signed-in users only where explicitly intended', async () => {
    const writes = await sql(`
      select c.relname as table_name, priv.privilege,
        case when priv.privilege in ('INSERT', 'UPDATE') then
          (select string_agg(a.attname, ', ' order by a.attname)
           from pg_attribute a
           where a.attrelid = c.oid and a.attnum > 0 and not a.attisdropped
             and has_column_privilege('authenticated', c.oid, a.attnum, priv.privilege))
        end as columns,
        has_table_privilege('authenticated', c.oid, priv.privilege) as whole_table
      from pg_class c
      join pg_namespace n on n.oid = c.relnamespace
      cross join (values ('INSERT'), ('UPDATE'), ('DELETE'), ('TRUNCATE')) as priv (privilege)
      where n.nspname in ('public', 'private') and c.relkind in ('r', 'p')
        and not exists (select 1 from pg_depend d where d.objid = c.oid and d.deptype = 'e')`);
    const actual = writes
      .filter((row) => row.whole_table || row.columns)
      .map((row) =>
        ['DELETE', 'TRUNCATE'].includes(row.privilege)
          ? `${row.table_name}: ${row.privilege}`
          : `${row.table_name}: ${row.privilege} (${row.columns})`,
      )
      .sort();
    assert.deepEqual(actual, [...CLIENT_WRITES].sort());
  });

  it('in the private schema are unreadable by clients', async () => {
    const readable = await sql(`
      select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
      where n.nspname = 'private' and c.relkind in ('r', 'p', 'v', 'm')
        and (has_table_privilege('authenticated', c.oid, 'SELECT') or has_table_privilege('service_role', c.oid, 'SELECT'))`);
    assert.deepEqual(readable.map((row) => row.relname), []);
  });
});

describe('functions', () => {
  it('are not callable anonymously', async () => {
    const callable = await sql(`select signature from (${ownFunctions}) f where has_function_privilege('anon', f.oid, 'EXECUTE')`);
    assert.deepEqual(callable.map((row) => row.signature), []);
  });

  it('callable by signed-in users match the allowlist exactly', async () => {
    const callable = await sql(`
      select signature from (${ownFunctions}) f
      where f.schema = 'public' and has_function_privilege('authenticated', f.oid, 'EXECUTE')
      order by signature`);
    assert.deepEqual(callable.map((row) => row.signature), [...CLIENT_FUNCTIONS].sort());
  });

  it('for the service role exist and are closed to signed-in users', async () => {
    for (const signature of SERVICE_ONLY_FUNCTIONS) {
      const [row] = await sql(
        `select has_function_privilege('service_role', $1::regprocedure, 'EXECUTE') as service,
                has_function_privilege('authenticated', $1::regprocedure, 'EXECUTE') as client`,
        [`public.${signature}`],
      );
      assert.deepEqual(row, { service: true, client: false }, signature);
    }
    const unexpected = await sql(`
      select signature from (${ownFunctions}) f
      where f.schema = 'public' and f.signature like 'service\\_%' and f.signature <> all ($1::text[])`,
      [SERVICE_ONLY_FUNCTIONS]);
    assert.deepEqual(unexpected.map((row) => row.signature), [], 'service_ functions missing from the allowlist');
  });

  it('in the private schema are closed to clients, except policy predicates', async () => {
    const callable = await sql(`
      select signature from (${ownFunctions}) f
      where f.schema = 'private' and has_function_privilege('authenticated', f.oid, 'EXECUTE')
      order by signature`);
    assert.deepEqual(callable.map((row) => row.signature), [...POLICY_PREDICATES].sort());
  });

  it('all pin an empty search_path', async () => {
    const unpinned = await sql(`
      select signature from (${ownFunctions}) f
      where not coalesce(f.proconfig @> array['search_path=""'], false)`);
    assert.deepEqual(unpinned.map((row) => row.signature), []);
  });
});
