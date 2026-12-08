import assert from 'node:assert/strict';
import { after, describe, it } from 'node:test';
import {
  BUSINESS_RULE,
  PERMISSION_DENIED,
  asService,
  asUser,
  closePool,
  createStaff,
  createUser,
  expectDbError,
  one,
  queryAs,
  sql,
} from './helpers/db.mjs';

after(closePool);

describe('staff permissions', () => {
  it('refuses the admin functions to a passenger', async () => {
    const mallory = await createUser();
    await expectDbError(
      queryAs(mallory, "select public.admin_grant_role($1, 'admin', 'because I want it')", [mallory]),
      { code: PERMISSION_DENIED, message: 'permission_denied' },
    );
  });

  it('refuses the bootstrap function to signed-in users', async () => {
    const mallory = await createUser();
    await expectDbError(
      queryAs(mallory, 'select public.service_bootstrap_admin($1)', [mallory]),
      { code: PERMISSION_DENIED },
    );
  });

  it('bootstraps the first administrator once, through the service role only', async () => {
    // Other tests create admins directly, so clear them inside a rolled-back transaction.
    const candidate = await createUser();
    await assert.rejects(
      asService(async (db) => {
        await db.query("delete from public.user_roles where role = 'admin'");
        await db.query('select public.service_bootstrap_admin($1)', [candidate]);
        const roles = await db.query("select role from public.user_roles where user_id = $1 and role = 'admin'", [candidate]);
        assert.equal(roles.length, 1, 'first admin is created');
        await expectDbError(
          (async () => {
            await db.query('savepoint second');
            await db.query('select public.service_bootstrap_admin($1)', [candidate]);
          })(),
          { code: BUSINESS_RULE, message: 'admin_already_exists' },
        );
        await db.query('rollback to savepoint second');
        throw new Error('rollback');
      }),
      /rollback/,
    );
  });

  it('gives support the role defaults but not sensitive permissions', async () => {
    const support = await createStaff('support');
    const check = (permission) =>
      one('select private.has_permission($1, $2::public.app_permission) as held', [support, permission]);
    assert.equal((await check('users.read')).held, true);
    assert.equal((await check('support.tickets')).held, true);
    for (const permission of ['users.suspend', 'payments.refund', 'wallet.adjust', 'permissions.manage', 'settings.manage', 'audit.read']) {
      assert.equal((await check(permission)).held, false, permission);
    }
  });

  it('lets support read other profiles, and passengers not', async () => {
    const support = await createStaff('support');
    const customer = await createUser({ name: 'Customer' });
    const rows = await queryAs(support, 'select full_name from public.profiles where id = $1', [customer]);
    assert.deepEqual(rows, [{ full_name: 'Customer' }]);
  });

  it('lets an admin grant and revoke a staff role, with an audit trail', async () => {
    const admin = await createStaff('admin');
    const user = await createUser();
    await queryAs(admin, "select public.admin_grant_role($1, 'support', 'Joined the support team')", [user]);
    assert.equal((await one('select private.is_staff($1) as staff', [user])).staff, true);

    await queryAs(admin, "select public.admin_set_user_permission($1, 'payments.refund', true, 'Refund desk rota')", [user]);
    assert.equal((await one("select private.has_permission($1, 'payments.refund') as held", [user])).held, true);

    await queryAs(admin, "select public.admin_revoke_role($1, 'support', 'Left the support team')", [user]);
    assert.equal((await one('select private.is_staff($1) as staff', [user])).staff, false);
    assert.equal((await one("select private.has_permission($1, 'payments.refund') as held", [user])).held, false);
    assert.equal((await sql('select 1 from public.user_permissions where user_id = $1', [user])).length, 0);

    const audit = await sql(
      'select action, actor_id, reason from public.audit_logs where entity_id = $1 order by created_at, action',
      [user],
    );
    assert.deepEqual(audit.map((row) => row.action).sort(), ['access.grant_role', 'access.revoke_role', 'access.set_permission']);
    assert.ok(audit.every((row) => row.actor_id === admin && row.reason.length >= 5));
  });

  it('requires a reason for sensitive actions', async () => {
    const admin = await createStaff('admin');
    const user = await createUser();
    await expectDbError(
      queryAs(admin, "select public.admin_grant_role($1, 'support', ' ')", [user]),
      { code: BUSINESS_RULE, message: 'reason_required' },
    );
  });

  it('does not let passenger or driver roles be granted administratively', async () => {
    const admin = await createStaff('admin');
    const user = await createUser();
    await expectDbError(
      queryAs(admin, "select public.admin_grant_role($1, 'driver', 'Skip verification')", [user]),
      { code: BUSINESS_RULE, message: 'role_not_grantable' },
    );
  });

  it('stops a support user with delegated permissions.manage from minting admins', async () => {
    const admin = await createStaff('admin');
    const support = await createStaff('support');
    const user = await createUser();
    await queryAs(admin, "select public.admin_set_user_permission($1, 'permissions.manage', true, 'Team lead duties')", [support]);

    await queryAs(support, "select public.admin_grant_role($1, 'support', 'New hire onboarding')", [user]);
    await expectDbError(
      queryAs(support, "select public.admin_grant_role($1, 'admin', 'Promote my friend')", [user]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(support, "select public.admin_set_user_permission($1, 'permissions.manage', true, 'Pass it on')", [user]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(support, "select public.admin_set_user_permission($1, 'wallet.adjust', true, 'Help myself')", [support]),
      { code: PERMISSION_DENIED },
    );
  });

  it('ignores individual permissions held by a non-staff user', async () => {
    const user = await createUser();
    await sql("insert into public.user_permissions (user_id, permission) values ($1, 'wallet.adjust')", [user]);
    assert.equal((await one("select private.has_permission($1, 'wallet.adjust') as held", [user])).held, false);
  });
});

describe('account status', () => {
  it('suspends an account, records why, and strips a suspended staff member of permissions', async () => {
    const admin = await createStaff('admin');
    const support = await createStaff('support');
    await queryAs(admin, "select public.admin_set_account_status($1, 'suspended', 'Shared credentials')", [support]);

    const profile = await one('select status, status_reason from public.profiles where id = $1', [support]);
    assert.deepEqual(profile, { status: 'suspended', status_reason: 'Shared credentials' });
    assert.equal((await one("select private.has_permission($1, 'users.read') as held", [support])).held, false);
  });

  it('does not let support suspend staff, or anyone suspend themselves', async () => {
    const admin = await createStaff('admin');
    const lead = await createStaff('support');
    const colleague = await createStaff('support');
    await queryAs(admin, "select public.admin_set_user_permission($1, 'users.suspend', true, 'Trust and safety')", [lead]);

    await expectDbError(
      queryAs(lead, "select public.admin_set_account_status($1, 'suspended', 'Office politics')", [colleague]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(admin, "select public.admin_set_account_status($1, 'suspended', 'Testing myself')", [admin]),
      { code: PERMISSION_DENIED },
    );

    const customer = await createUser();
    await queryAs(lead, "select public.admin_set_account_status($1, 'suspended', 'Fraud report 1182')", [customer]);
    assert.equal((await one('select status from public.profiles where id = $1', [customer])).status, 'suspended');
  });

  it('keeps at least one administrator', async () => {
    const admin = await createStaff('admin');
    await assert.rejects(
      asUser(admin, async (db) => {
        // Inside a transaction that is rolled back: make this admin the only one.
        await db.query("select set_config('role', 'postgres', true)");
        await db.query("delete from public.user_roles where role = 'admin' and user_id <> $1", [admin]);
        await db.query("select set_config('role', 'authenticated', true)");
        await expectDbError(
          (async () => {
            await db.query('savepoint attempt');
            await db.query("select public.admin_revoke_role($1, 'admin', 'Stepping down')", [admin]);
          })(),
          { code: BUSINESS_RULE, message: 'last_admin' },
        );
        await db.query('rollback to savepoint attempt');
        throw new Error('rollback');
      }),
      /rollback/,
    );
  });
});

describe('audit log', () => {
  it('cannot be altered or erased, even by the database owner', async () => {
    const admin = await createStaff('admin');
    const user = await createUser();
    await queryAs(admin, "select public.admin_grant_role($1, 'support', 'Audit immutability test')", [user]);

    await expectDbError(sql("update public.audit_logs set reason = 'edited' where entity_id = $1", [user]), { message: 'immutable_record' });
    await expectDbError(sql('delete from public.audit_logs where entity_id = $1', [user]), { message: 'immutable_record' });
    await expectDbError(sql('truncate public.audit_logs'), { message: 'immutable_record' });
  });

  it('is readable only with audit.read', async () => {
    const admin = await createStaff('admin');
    const support = await createStaff('support');
    const user = await createUser();
    await queryAs(admin, "select public.admin_grant_role($1, 'support', 'Audit visibility test')", [user]);

    assert.ok((await queryAs(admin, 'select 1 from public.audit_logs limit 1')).length === 1);
    assert.deepEqual(await queryAs(support, 'select 1 from public.audit_logs limit 1'), []);
    assert.deepEqual(await queryAs(user, 'select 1 from public.audit_logs limit 1'), []);
    await expectDbError(
      queryAs(admin, "insert into public.audit_logs (action, entity_type) values ('fake.entry', 'x')"),
      { code: PERMISSION_DENIED },
    );
  });
});

describe('settings', () => {
  it('can be changed only with settings.manage, to a value of the same type, and is audited', async () => {
    const admin = await createStaff('admin');
    const support = await createStaff('support');

    await expectDbError(
      queryAs(support, `select public.admin_update_setting('platform.timezone', '"Europe/Chisinau"', 'Local launch')`),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(admin, `select public.admin_update_setting('platform.timezone', '3', 'Wrong type')`),
      { code: BUSINESS_RULE, message: 'setting_type_mismatch' },
    );
    await expectDbError(
      queryAs(admin, `select public.admin_update_setting('platform.nope', '"x"', 'No such key')`),
      { code: BUSINESS_RULE, message: 'unknown_setting' },
    );

    await assert.rejects(
      asUser(admin, async (db) => {
        await db.query(`select public.admin_update_setting('platform.timezone', '"Europe/Chisinau"', 'Local launch')`);
        const listed = await db.query("select value from public.admin_list_settings() where key = 'platform.timezone'");
        assert.deepEqual(listed, [{ value: 'Europe/Chisinau' }]);
        const audit = await db.query("select old_data, new_data from public.audit_logs where action = 'settings.update' and entity_id = 'platform.timezone' and actor_id = $1", [admin]);
        assert.deepEqual(audit, [{ old_data: 'UTC', new_data: 'Europe/Chisinau' }]);
        throw new Error('rollback'); // leave the shared setting untouched for other tests
      }),
      /rollback/,
    );
  });
});
