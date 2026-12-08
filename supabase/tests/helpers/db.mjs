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
