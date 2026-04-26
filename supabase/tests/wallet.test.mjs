import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { after, describe, it } from 'node:test';
import {
  BUSINESS_RULE,
  PERMISSION_DENIED,
  asService,
  assertLedgerConsistent,
  closePool,
  createStaff,
  createUser,
  expectDbError,
  fundWallet,
  one,
  platformAccount,
  pool,
  queryAs,
  sql,
  wallet,
} from './helpers/db.mjs';

after(async () => {
  // Whatever the tests above did, the books must still balance.
  await assertLedgerConsistent();
  await closePool();
});

/** Post a transfer between two accounts through the ledger primitive. */
const transfer = (fromAccount, toAccount, amount, key = randomUUID()) =>
  sql(
    `select private.post_transaction('adjustment', $1,
       jsonb_build_array(jsonb_build_object('account_id', $2::uuid, 'amount', -$4::bigint),
                         jsonb_build_object('account_id', $3::uuid, 'amount', $4::bigint))) as id`,
    [`test:${key}`, fromAccount, toAccount, amount],
  );

const settled = async (promises) => {
  const results = await Promise.allSettled(promises);
  return {
    fulfilled: results.filter((result) => result.status === 'fulfilled'),
    rejected: results.filter((result) => result.status === 'rejected'),
  };
};

describe('wallet accounts', () => {
  it('gives every user separate cash and reward accounts, and drivers an earnings account', async () => {
    const passenger = await createUser();
    const kinds = await sql('select kind, balance, held, currency from public.wallet_accounts where owner_id = $1 order by kind', [passenger]);
    assert.deepEqual(kinds, [
      { kind: 'user_cash', balance: 0, held: 0, currency: 'USD' },
      { kind: 'user_reward', balance: 0, held: 0, currency: 'USD' },
    ]);
    const driver = await createUser({ role: 'driver' });
    assert.ok(await wallet(driver, 'driver_earnings'));
  });

  it('are read-only for their owner and invisible to everyone else', async () => {
    const alice = await createUser();
    const bob = await createUser();
    await fundWallet(alice, 5000);
    const account = await wallet(alice);

    assert.equal((await queryAs(alice, 'select balance from public.wallet_accounts where id = $1', [account.id]))[0].balance, 5000);
    assert.deepEqual(await queryAs(bob, 'select 1 from public.wallet_accounts where id = $1', [account.id]), []);
    assert.deepEqual(await queryAs(bob, 'select 1 from public.wallet_ledger_entries where account_id = $1', [account.id]), []);
    assert.deepEqual(await queryAs(bob, 'select 1 from public.wallet_transactions'), []);
    assert.equal((await queryAs(alice, 'select 1 from public.wallet_transactions')).length, 1);
    assert.equal((await queryAs(alice, 'select 1 from public.wallet_ledger_entries')).length, 1, 'own side of the transaction only');
  });

  it('cannot be modified by a client in any way', async () => {
    const mallory = await createUser();
    const account = await wallet(mallory);
    const attempts = [
      ['update public.wallet_accounts set balance = 1000000 where id = $1', [account.id]],
      ['update public.wallet_accounts set held = 0, is_frozen = false where id = $1', [account.id]],
      ["insert into public.wallet_accounts (owner_id, kind, currency, balance) values ($1, 'driver_earnings', 'USD', 999)", [mallory]],
      ["insert into public.wallet_transactions (type, currency, idempotency_key) values ('topup', 'USD', 'forged-topup-1')", []],
      ['insert into public.wallet_ledger_entries (transaction_id, account_id, amount, balance_after) values (gen_random_uuid(), $1, 5000, 5000)', [account.id]],
      ['insert into public.wallet_holds (account_id, booking_id, amount) values ($1, gen_random_uuid(), 1)', [account.id]],
      ['delete from public.wallet_holds', []],
      ["select private.post_transaction('topup', 'forged-topup-2', '[]'::jsonb)", []],
      ["select public.service_record_payment_event('testpay', 'evt_forged', 'payment.succeeded', 'pi_forged', 5000, 'USD')", []],
      ["select public.service_create_payment_intent($1, 'testpay', 'pi_forged', 5000, 'USD')", [mallory]],
    ];
    for (const [statement, params] of attempts) {
      await expectDbError(queryAs(mallory, statement, params), { code: PERMISSION_DENIED });
    }
    assert.equal((await wallet(mallory)).balance, 0);
  });
});

describe('ledger integrity', () => {
  it('rejects a transaction whose entries do not sum to zero', async () => {
    const user = await createUser();
    const account = await wallet(user);
    await expectDbError(
      sql("select private.post_transaction('adjustment', 'test:unbalanced-1', jsonb_build_array(jsonb_build_object('account_id', $1::uuid, 'amount', 100)))", [account.id]),
      { message: 'unbalanced_transaction' },
    );
    // Even bypassing the posting function, the commit-time check catches it.
    const client = await pool.connect();
    try {
      await client.query('begin');
      const { rows } = await client.query("insert into public.wallet_transactions (type, currency, idempotency_key) values ('adjustment', 'USD', $1) returning id", [`test:${randomUUID()}`]);
      await client.query('insert into public.wallet_ledger_entries (transaction_id, account_id, amount, balance_after) values ($1, $2, 100, 0)', [rows[0].id, account.id]);
      await assert.rejects(client.query('commit'), { message: 'unbalanced_transaction' });
    } finally {
      await client.query('rollback').catch(() => {});
      client.release();
    }
    assert.equal((await wallet(user)).balance, 0);
  });

  it('never lets a user account go negative', async () => {
    const alice = await createUser();
    const bob = await createUser();
    await fundWallet(alice, 1000);
    const from = await wallet(alice);
    const to = await wallet(bob);
    await expectDbError(transfer(from.id, to.id, 1001), { code: BUSINESS_RULE, message: 'insufficient_funds' });
    await transfer(from.id, to.id, 1000);
    assert.equal((await wallet(alice)).balance, 0);
    assert.equal((await wallet(bob)).balance, 1000);
  });

  it('posts a transaction once per idempotency key', async () => {
    const alice = await createUser();
    const bob = await createUser();
    await fundWallet(alice, 1000);
    const [from, to] = [await wallet(alice), await wallet(bob)];
    const key = randomUUID();
    const [first] = await transfer(from.id, to.id, 400, key);
    const [replay] = await transfer(from.id, to.id, 400, key);
    assert.equal(replay.id, first.id);
    assert.equal((await wallet(alice)).balance, 600);
  });

  it('keeps transactions and entries immutable, even for the database owner', async () => {
    const user = await createUser();
    await fundWallet(user, 1000);
    const account = await wallet(user);
    for (const statement of [
      'update public.wallet_ledger_entries set amount = 999999 where account_id = $1',
      'delete from public.wallet_ledger_entries where account_id = $1',
      'update public.wallet_transactions set type = \'adjustment\' where id in (select transaction_id from public.wallet_ledger_entries where account_id = $1)',
      'delete from public.wallet_accounts where id = $1',
    ]) {
      await expectDbError(sql(statement, [account.id]), { message: 'immutable_record' });
    }
    await expectDbError(sql('truncate public.wallet_ledger_entries, public.wallet_transactions cascade'), { message: 'immutable_record' });
  });

  it('records the running balance on every entry', async () => {
    const user = await createUser();
    await fundWallet(user, 1000);
    await fundWallet(user, 250);
    const entries = await sql('select amount, balance_after from public.wallet_ledger_entries where account_id = $1 order by balance_after', [(await wallet(user)).id]);
    assert.deepEqual(entries, [{ amount: 1000, balance_after: 1000 }, { amount: 250, balance_after: 1250 }]);
  });
});

describe('double spending', () => {
  it('cannot happen with concurrent debits: the total spent never exceeds the balance', async () => {
    const spender = await createUser();
    const receiver = await createUser();
    await fundWallet(spender, 1000);
    const [from, to] = [await wallet(spender), await wallet(receiver)];

    const { fulfilled, rejected } = await settled(Array.from({ length: 12 }, () => transfer(from.id, to.id, 300)));
    assert.equal(fulfilled.length, 3, 'exactly three 300 debits fit into 1000');
    assert.ok(rejected.every((result) => result.reason.message === 'insufficient_funds'));
    assert.equal((await wallet(spender)).balance, 100);
    assert.equal((await wallet(receiver)).balance, 900);
  });

  it('cannot happen with concurrent reservations for different bookings', async () => {
    const user = await createUser();
    await fundWallet(user, 1000);
    const account = await wallet(user);

    const { fulfilled, rejected } = await settled(
      Array.from({ length: 12 }, () => sql('select private.place_hold($1, gen_random_uuid(), 400)', [account.id])),
    );
    assert.equal(fulfilled.length, 2, 'only two 400 reservations fit into 1000');
    assert.ok(rejected.every((result) => result.reason.message === 'insufficient_funds'));
    assert.deepEqual(await wallet(user), { id: account.id, balance: 1000, held: 800, available: 200, is_frozen: false });
  });

  it('protects reserved funds from every other spend', async () => {
    const user = await createUser();
    const other = await createUser();
    await fundWallet(user, 1000);
    const [account, target] = [await wallet(user), await wallet(other)];
    await sql('select private.place_hold($1, gen_random_uuid(), 800)', [account.id]);

    await expectDbError(transfer(account.id, target.id, 201), { message: 'insufficient_funds' });
    await transfer(account.id, target.id, 200);
    assert.deepEqual(
      { balance: (await wallet(user)).balance, held: (await wallet(user)).held },
      { balance: 800, held: 800 },
    );
  });

  it('releases or captures a reservation exactly once', async () => {
    const user = await createUser();
    await fundWallet(user, 1000);
    const account = await wallet(user);
    const [{ hold: released }] = await sql('select private.place_hold($1, gen_random_uuid(), 300) as hold', [account.id]);
    const [{ hold: captured }] = await sql('select private.place_hold($1, gen_random_uuid(), 500) as hold', [account.id]);

    await sql('select private.resolve_hold($1)', [released]);
    await sql('select private.resolve_hold($1)', [released]); // second call is a no-op
    assert.equal((await wallet(user)).held, 500);

    await expectDbError(sql('select private.resolve_hold($1, 501)', [captured]), { message: 'capture_exceeds_hold' });
    await sql('select private.resolve_hold($1, 450)', [captured]);
    await sql('select private.resolve_hold($1)', [captured]); // cannot be released after capture
    assert.equal((await wallet(user)).held, 0);
    const holds = await sql('select status, captured_amount from public.wallet_holds where account_id = $1 order by amount', [account.id]);
    assert.deepEqual(holds, [{ status: 'released', captured_amount: null }, { status: 'captured', captured_amount: 450 }]);
  });
});

describe('payment provider events', () => {
  const intent = (userId, amount, reference = `pi_${randomUUID()}`) =>
    asService(async (db) => {
      await db.query("select public.service_create_payment_intent($1, 'testpay', $2, $3, 'USD')", [userId, reference, amount]);
      return reference;
    });
  const event = (type, reference, amount, eventId = `evt_${randomUUID()}`) =>
    asService(async (db) => (await db.one(
      "select public.service_record_payment_event('testpay', $1, $2, $3, $4, 'USD') as outcome",
      [eventId, type, reference, amount],
    )).outcome);

  it('credits a successful top-up against the clearing account', async () => {
    const user = await createUser();
    const clearingBefore = (await platformAccount('platform_clearing')).balance;
    const reference = await intent(user, 2500);
    assert.equal((await wallet(user)).balance, 0, 'creating the intent moves no money');

    assert.equal(await event('payment.succeeded', reference, 2500), 'applied');
    assert.equal((await wallet(user)).balance, 2500);
    assert.equal((await platformAccount('platform_clearing')).balance, clearingBefore - 2500);
    assert.equal((await one('select status from public.payment_intents where provider_reference = $1', [reference])).status, 'succeeded');
  });

  it('applies a redelivered event only once', async () => {
    const user = await createUser();
    const reference = await intent(user, 1000);
    const eventId = `evt_${randomUUID()}`;
    assert.equal(await event('payment.succeeded', reference, 1000, eventId), 'applied');
    assert.equal(await event('payment.succeeded', reference, 1000, eventId), 'duplicate');
    // A different event id for an already-succeeded payment must not credit again either.
    assert.equal(await event('payment.succeeded', reference, 1000), 'ignored:already_succeeded');
    assert.equal((await wallet(user)).balance, 1000);
  });

  it('credits once when the same webhook is delivered many times at the same moment', async () => {
    const user = await createUser();
    const reference = await intent(user, 1000);
    const eventId = `evt_${randomUUID()}`;
    const outcomes = await Promise.all(Array.from({ length: 10 }, () => event('payment.succeeded', reference, 1000, eventId)));
    assert.equal(outcomes.filter((outcome) => outcome === 'applied').length, 1);
    assert.equal(outcomes.filter((outcome) => outcome === 'duplicate').length, 9);
    assert.equal((await wallet(user)).balance, 1000);
    assert.equal((await sql("select 1 from public.payment_events where event_id = $1", [eventId])).length, 1);
  });

  it('refuses to credit an amount or currency that differs from the intent', async () => {
    const user = await createUser();
    const reference = await intent(user, 1000);
    assert.equal(await event('payment.succeeded', reference, 100000), 'rejected:amount_mismatch');
    assert.equal(await event('payment.succeeded', 'pi_does_not_exist', 1000), 'rejected:unknown_payment');
    assert.equal((await wallet(user)).balance, 0);
  });

  it('marks failed payments without moving money', async () => {
    const user = await createUser();
    const reference = await intent(user, 1000);
    assert.equal(await event('payment.failed', reference, null), 'applied');
    assert.equal(await event('payment.succeeded', reference, 1000), 'ignored:already_failed');
    assert.equal((await wallet(user)).balance, 0);
  });

  it('enforces top-up and balance limits', async () => {
    const user = await createUser();
    await expectDbError(intent(user, 99), { message: 'topup_amount_out_of_range' });
    await expectDbError(intent(user, 50001), { message: 'topup_amount_out_of_range' });
    for (let i = 0; i < 4; i += 1) await fundWallet(user, 50000);
    await expectDbError(intent(user, 100), { message: 'wallet_balance_limit' });
  });

  it('reverses a refund from the wallet', async () => {
    const user = await createUser();
    const reference = await fundWallet(user, 3000);
    assert.equal(await event('refund.succeeded', reference, 1200), 'applied');
    assert.equal((await wallet(user)).balance, 1800);
    assert.equal(await event('refund.succeeded', reference, 1801), 'rejected:amount_mismatch', 'cannot refund more than remains');
    assert.equal(await event('refund.succeeded', reference, 1800), 'applied');
    assert.equal((await wallet(user)).balance, 0);
  });

  it('handles a chargeback after the money was spent: loss booked, wallet frozen, account suspended', async () => {
    const user = await createUser();
    const merchant = await createUser();
    const reference = await fundWallet(user, 2000);
    await transfer((await wallet(user)).id, (await wallet(merchant)).id, 1500); // already spent
    const lossBefore = (await platformAccount('platform_loss')).balance;

    assert.equal(await event('dispute.opened', reference, 2000), 'applied');

    assert.deepEqual(
      { balance: (await wallet(user)).balance, frozen: (await wallet(user)).is_frozen },
      { balance: 0, frozen: true },
    );
    assert.equal((await platformAccount('platform_loss')).balance, lossBefore - 1500, 'the spent part is the platform\'s loss');
    assert.equal((await one('select status from public.profiles where id = $1', [user])).status, 'suspended');
    assert.equal((await sql("select 1 from public.audit_logs where action = 'payment.chargeback' and new_data ->> 'user_id' = $1", [user])).length, 1);

    // A frozen wallet cannot reserve funds.
    await expectDbError(sql('select private.place_hold($1, gen_random_uuid(), 1)', [(await wallet(user)).id]), { message: 'wallet_frozen' });
  });
});

describe('manual adjustments', () => {
  it('require wallet.adjust, a reason, and leave an audit trail', async () => {
    const admin = await createStaff('admin');
    const support = await createStaff('support');
    const user = await createUser();
    const key = randomUUID();

    await expectDbError(
      queryAs(support, "select public.admin_adjust_wallet($1, 'user_cash', 500, 'Goodwill credit', $2)", [user, key]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(admin, "select public.admin_adjust_wallet($1, 'user_cash', 500, '', $2)", [user, key]),
      { message: 'reason_required' },
    );
    await expectDbError(
      queryAs(admin, "select public.admin_adjust_wallet($1, 'user_cash', 500, 'Paying myself', $2)", [admin, key]),
      { code: PERMISSION_DENIED },
    );
    await expectDbError(
      queryAs(admin, "select public.admin_adjust_wallet($1, 'platform_revenue', 500, 'Wrong account', $2)", [user, key]),
      { message: 'invalid_account_kind' },
    );

    const revenueBefore = (await platformAccount('platform_revenue')).balance;
    await queryAs(admin, "select public.admin_adjust_wallet($1, 'user_cash', 500, 'Compensation for ticket 4411', $2)", [user, key]);
    await queryAs(admin, "select public.admin_adjust_wallet($1, 'user_cash', 500, 'Compensation for ticket 4411', $2)", [user, key]);
    assert.equal((await wallet(user)).balance, 500, 'a retried adjustment is applied once');
    assert.equal((await platformAccount('platform_revenue')).balance, revenueBefore - 500);
    assert.ok((await sql("select 1 from public.audit_logs where action = 'wallet.adjust' and actor_id = $1", [admin])).length >= 1);

    await expectDbError(
      queryAs(admin, "select public.admin_adjust_wallet($1, 'user_cash', -501, 'Correction of duplicate credit', $2)", [user, randomUUID()]),
      { message: 'insufficient_funds' },
    );
  });

  it('funds reward adjustments from the promotion budget, never from cash', async () => {
    const admin = await createStaff('admin');
    const user = await createUser();
    const promoBefore = (await platformAccount('platform_promo')).balance;
    await queryAs(admin, "select public.admin_adjust_wallet($1, 'user_reward', 300, 'Launch promotion make-good', $2)", [user, randomUUID()]);
    assert.equal((await wallet(user, 'user_reward')).balance, 300);
    assert.equal((await wallet(user, 'user_cash')).balance, 0);
    assert.equal((await platformAccount('platform_promo')).balance, promoBefore - 300);
  });
});
