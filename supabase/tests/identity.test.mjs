import assert from 'node:assert/strict';
import { after, describe, it } from 'node:test';
import {
  PERMISSION_DENIED,
  asAnon,
  closePool,
  createUser,
  expectDbError,
  one,
  queryAs,
  sql,
} from './helpers/db.mjs';

after(closePool);

describe('sign-up', () => {
  it('creates a profile and the passenger role by default', async () => {
    const id = await createUser({ name: 'Ada Passenger' });
    const profile = await one('select full_name, status from public.profiles where id = $1', [id]);
    assert.deepEqual(profile, { full_name: 'Ada Passenger', status: 'active' });
    const roles = await sql('select role from public.user_roles where user_id = $1', [id]);
    assert.deepEqual(roles, [{ role: 'passenger' }]);
  });

  it('honours a request to register as a driver', async () => {
    const id = await createUser({ role: 'driver' });
    const roles = await sql('select role from public.user_roles where user_id = $1', [id]);
    assert.deepEqual(roles, [{ role: 'driver' }]);
  });

  for (const requested of ['admin', 'support', 'superuser', '']) {
    it(`ignores a client-supplied request for the "${requested}" role`, async () => {
      const id = await createUser({ role: requested });
      const roles = await sql('select role from public.user_roles where user_id = $1', [id]);
      assert.deepEqual(roles, [{ role: 'passenger' }]);
    });
  }

  it('truncates an over-long name instead of failing the sign-up', async () => {
    const id = await createUser({ name: 'x'.repeat(500) });
    const profile = await one('select char_length(full_name) as length from public.profiles where id = $1', [id]);
    assert.equal(profile.length, 120);
  });
});

describe('profile access', () => {
  it('lets a user read only their own profile', async () => {
    const alice = await createUser({ name: 'Alice' });
    const bob = await createUser({ name: 'Bob' });
    const visible = await queryAs(alice, 'select id from public.profiles where id in ($1, $2)', [alice, bob]);
    assert.deepEqual(visible, [{ id: alice }]);
  });

  it('lets a user edit descriptive fields on their own profile', async () => {
    const alice = await createUser();
    await queryAs(alice, "update public.profiles set full_name = 'Alice B', phone = '+14155550100' where id = $1", [alice]);
    const profile = await one('select full_name, phone from public.profiles where id = $1', [alice]);
    assert.deepEqual(profile, { full_name: 'Alice B', phone: '+14155550100' });
  });

  it('rejects a malformed phone number', async () => {
    const alice = await createUser();
    await expectDbError(
      queryAs(alice, "update public.profiles set phone = '555-0100' where id = $1", [alice]),
      { code: '23514' },
    );
  });

  it('does not let a user change their own account status', async () => {
    const alice = await createUser();
    await sql("update public.profiles set status = 'suspended' where id = $1", [alice]);
    await expectDbError(
      queryAs(alice, "update public.profiles set status = 'active' where id = $1", [alice]),
      { code: PERMISSION_DENIED },
    );
  });

  it("silently affects nothing when editing someone else's profile", async () => {
    const alice = await createUser({ name: 'Alice' });
    const bob = await createUser({ name: 'Bob' });
    await queryAs(alice, "update public.profiles set full_name = 'Hacked' where id = $1", [bob]);
    const profile = await one('select full_name from public.profiles where id = $1', [bob]);
    assert.equal(profile.full_name, 'Bob');
  });

  it('gives an unauthenticated caller no access at all', async () => {
    await expectDbError(asAnon((db) => db.query('select id from public.profiles')), { code: PERMISSION_DENIED });
    await expectDbError(asAnon((db) => db.query('select * from public.user_roles')), { code: PERMISSION_DENIED });
  });
});

describe('roles cannot be self-assigned', () => {
  it('rejects direct writes to user_roles', async () => {
    const mallory = await createUser();
    await expectDbError(
      queryAs(mallory, "insert into public.user_roles (user_id, role) values ($1, 'admin')", [mallory]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(mallory, "update public.user_roles set role = 'admin' where user_id = $1", [mallory]),
      { code: PERMISSION_DENIED },
    );
  });

  it('rejects direct writes to user_permissions', async () => {
    const mallory = await createUser();
    await expectDbError(
      queryAs(mallory, "insert into public.user_permissions (user_id, permission) values ($1, 'wallet.adjust')", [mallory]),
      { code: PERMISSION_DENIED },
    );
  });
});
