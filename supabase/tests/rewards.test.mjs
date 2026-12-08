import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { after, afterEach, describe, it } from 'node:test';
import {
  PERMISSION_DENIED,
  asUser,
  assertLedgerConsistent,
  closePool,
  createStaff,
  createUser,
  expectDbError,
  one,
  platformAccount,
  queryAs,
  sql,
  wallet,
} from './helpers/db.mjs';

// Automatic campaigns are global (one active per trigger), so every test
// creates what it needs and this hook switches everything off again.
afterEach(() => sql('update public.reward_campaigns set is_active = false where is_active'));

after(async () => {
  await assertLedgerConsistent();
  await closePool();
});

const WEEK = [10, 20, 30, 40, 50, 60, 150];

async function createCampaign(trigger, options = {}) {
  const row = await one(
    `insert into public.reward_campaigns
       (code, name, trigger, amount, streak_amounts, credit_ttl_days, per_user_limit, total_budget)
     values ($1, $2, $3, $4, $5, $6, $7, $8) returning id`,
    [
      `${trigger}_${randomUUID().slice(0, 8)}`,
      `Test ${trigger}`,
      trigger,
      options.amount ?? 0,
      options.streakAmounts ?? null,
      options.ttlDays ?? 90,
      options.perUserLimit ?? null,
      options.totalBudget ?? null,
    ],
  );
  return row.id;
}

const rewardBalance = async (userId) => (await wallet(userId, 'user_reward')).balance;
const checkIn = (userId) => asUser(userId, (db) => db.one('select * from public.reward_daily_checkin()'));
const grant = (userId, trigger, key, amount = null) =>
  one('select private.grant_reward($1, $2, $3, $4) as granted', [userId, trigger, key, amount]);

/**
 * Give a user a check-in history as if they had been checking in on earlier
 * days: `streak` consecutive days, the last one `daysAgo` days before today.
 */
const seedStreak = (userId, streak, daysAgo) =>
  sql(
    `insert into public.user_streaks (user_id, current_streak, longest_streak, last_checkin_on)
     values ($1, $2, $2, (now() at time zone private.setting_text('platform.timezone'))::date - $3::int)`,
    [userId, streak, daysAgo],
  );

describe('sign-up reward', () => {
  it('is paid once, when the email address is confirmed', async () => {
    await createCampaign('signup', { amount: 500 });
    const unverified = await createUser({ verified: false });
    assert.equal(await rewardBalance(unverified), 0, 'nothing for an unconfirmed address');

    await sql('update auth.users set email_confirmed_at = now() where id = $1', [unverified]);
    assert.equal(await rewardBalance(unverified), 500);

    await sql('update auth.users set updated_at = now() where id = $1', [unverified]);
    await sql('update auth.users set email_confirmed_at = now() where id = $1', [unverified]);
    assert.equal(await rewardBalance(unverified), 500, 'later updates do not pay again');

    const verifiedAtSignUp = await createUser({ verified: true });
    assert.equal(await rewardBalance(verifiedAtSignUp), 500);
    assert.equal(await (async () => (await wallet(verifiedAtSignUp)).balance)(), 0, 'reward credit never lands in the cash account');
  });

  it('is funded from the promotion budget and announced to the user', async () => {
    await createCampaign('signup', { amount: 500 });
    const promoBefore = (await platformAccount('platform_promo')).balance;
    const user = await createUser();
    assert.equal((await platformAccount('platform_promo')).balance, promoBefore - 500);
    const grants = await queryAs(user, 'select amount, remaining from public.reward_grants');
    assert.deepEqual(grants, [{ amount: 500, remaining: 500 }]);
    assert.ok((await sql("select 1 from public.notifications where user_id = $1 and type = 'reward.granted'", [user])).length === 1);
  });

  it('pays nothing when no campaign is active', async () => {
    const user = await createUser();
    assert.equal(await rewardBalance(user), 0);
  });
});

describe('daily check-in streak', () => {
  it('pays the first day and only once per day', async () => {
    await createCampaign('daily_checkin', { streakAmounts: WEEK });
    const user = await createUser();

    assert.deepEqual(await checkIn(user), { granted: 10, current_streak: 1, already_checked_in: false });
    assert.deepEqual(await checkIn(user), { granted: 0, current_streak: 1, already_checked_in: true });
    assert.equal(await rewardBalance(user), 10);
  });

  const progressions = [
    { name: 'day 2 pays the increased amount', streak: 1, daysAgo: 1, expected: { streak: 2, granted: 20 } },
    { name: 'day 7 pays the weekly milestone', streak: 6, daysAgo: 1, expected: { streak: 7, granted: 150 } },
    { name: 'day 8 starts the weekly cycle again', streak: 7, daysAgo: 1, expected: { streak: 8, granted: 10 } },
    { name: 'a missed day resets the streak', streak: 5, daysAgo: 2, expected: { streak: 1, granted: 10 } },
    { name: 'a long absence resets the streak', streak: 30, daysAgo: 45, expected: { streak: 1, granted: 10 } },
  ];
  for (const { name, streak, daysAgo, expected } of progressions) {
    it(name, async () => {
      await createCampaign('daily_checkin', { streakAmounts: WEEK });
      const user = await createUser();
      await seedStreak(user, streak, daysAgo);

      assert.deepEqual(await checkIn(user), {
        granted: expected.granted, current_streak: expected.streak, already_checked_in: false,
      });
      assert.equal(await rewardBalance(user), expected.granted);
      const row = await one('select longest_streak from public.user_streaks where user_id = $1', [user]);
      assert.equal(row.longest_streak, Math.max(streak, expected.streak), 'the best streak is remembered');
    });
  }

  it('pays once when many check-ins arrive at the same moment', async () => {
    await createCampaign('daily_checkin', { streakAmounts: WEEK });
    const user = await createUser();
    const results = await Promise.all(Array.from({ length: 10 }, () => checkIn(user)));
    assert.equal(results.filter((result) => result.granted === 10).length, 1);
    assert.equal(results.filter((result) => result.already_checked_in).length, 9);
    assert.equal(await rewardBalance(user), 10);
    assert.equal((await sql('select 1 from public.reward_grants where user_id = $1', [user])).length, 1);
  });

  it('still tracks the streak when no campaign is active, and pays nothing', async () => {
    const user = await createUser();
    assert.deepEqual(await checkIn(user), { granted: 0, current_streak: 1, already_checked_in: false });
    assert.equal(await rewardBalance(user), 0);
  });
});

describe('duplicate and abuse protection', () => {
  it('rewards one event once, even under concurrent attempts', async () => {
    await createCampaign('ride_completed', { amount: 100 });
    const user = await createUser();
    const key = `ride:${randomUUID()}`;
    const results = await Promise.all(Array.from({ length: 10 }, () => grant(user, 'ride_completed', key)));
    assert.deepEqual(results.map((row) => row.granted).sort((a, b) => b - a), [100, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
    assert.equal(await rewardBalance(user), 100);
  });

  it('enforces the per-user limit', async () => {
    await createCampaign('feedback', { amount: 50, perUserLimit: 2 });
    const user = await createUser();
    const granted = [];
    for (let i = 0; i < 4; i += 1) granted.push((await grant(user, 'feedback', `feedback:${randomUUID()}`)).granted);
    assert.deepEqual(granted, [50, 50, 0, 0]);
  });

  it('never issues more than the campaign budget, even when users race for the last of it', async () => {
    const campaign = await createCampaign('ride_completed', { amount: 100, totalBudget: 350 });
    const users = await Promise.all(Array.from({ length: 8 }, () => createUser()));
    const results = await Promise.all(users.map((user) => grant(user, 'ride_completed', `ride:${randomUUID()}`)));
    assert.equal(results.filter((row) => row.granted === 100).length, 3, 'three grants of 100 fit into 350');
    assert.equal((await one('select issued_total from public.reward_campaigns where id = $1', [campaign])).issued_total, 300);
  });

  it('pays nothing to suspended or unverified accounts', async () => {
    await createCampaign('ride_completed', { amount: 100 });
    const suspended = await createUser();
    await sql("update public.profiles set status = 'suspended' where id = $1", [suspended]);
    const unverified = await createUser({ verified: false });
    assert.equal((await grant(suspended, 'ride_completed', `ride:${randomUUID()}`)).granted, 0);
    assert.equal((await grant(unverified, 'ride_completed', `ride:${randomUUID()}`)).granted, 0);
  });

  it('gives clients no way to create or alter rewards', async () => {
    await createCampaign('ride_completed', { amount: 100 });
    const mallory = await createUser();
    const attempts = [
      ["select private.grant_reward($1, 'ride_completed', 'ride:forged-by-client')", [mallory]],
      ["insert into public.reward_grants (user_id, campaign_id, dedupe_key, amount, remaining, expires_at, transaction_id) select $1, id, 'forged-grant', 9999, 9999, now() + interval '1 year', gen_random_uuid() from public.reward_campaigns limit 1", [mallory]],
      ['update public.reward_grants set remaining = 9999', []],
      ['insert into public.user_streaks (user_id, current_streak, longest_streak) values ($1, 6, 6)', [mallory]],
      ['update public.user_streaks set current_streak = 6', []],
      ["insert into public.reward_campaigns (code, name, trigger, amount) values ('free_money', 'Free money', 'promo', 100000)", []],
    ];
    for (const [statement, params] of attempts) {
      await expectDbError(queryAs(mallory, statement, params), { code: PERMISSION_DENIED });
    }
    assert.equal(await rewardBalance(mallory), 0);
  });

  it("keeps one user's grants and streak private", async () => {
    await createCampaign('daily_checkin', { streakAmounts: WEEK });
    const alice = await createUser();
    const bob = await createUser();
    await checkIn(alice);
    assert.deepEqual(await queryAs(bob, 'select 1 from public.reward_grants'), []);
    assert.deepEqual(await queryAs(bob, 'select 1 from public.user_streaks'), []);
    assert.equal((await queryAs(alice, 'select 1 from public.user_streaks')).length, 1);
  });
});

describe('expiry and redemption order', () => {
  it('spends the credit that expires soonest first', async () => {
    await createCampaign('ride_completed', { amount: 100 });
    const user = await createUser();
    await grant(user, 'ride_completed', `ride:${randomUUID()}`);
    await grant(user, 'ride_completed', `ride:${randomUUID()}`);
    const [later, sooner] = await sql('select id from public.reward_grants where user_id = $1 order by created_at', [user]);
    await sql("update public.reward_grants set expires_at = now() + interval '5 days' where id = $1", [sooner.id]);

    await sql('select private.consume_reward_grants($1, 130)', [user]);
    const remaining = await sql('select id, remaining from public.reward_grants where user_id = $1', [user]);
    assert.equal(remaining.find((row) => row.id === sooner.id).remaining, 0);
    assert.equal(remaining.find((row) => row.id === later.id).remaining, 70);
  });

  it('returns expired, unspent credit to the promotion budget', async () => {
    await createCampaign('ride_completed', { amount: 100 });
    const user = await createUser();
    await grant(user, 'ride_completed', `ride:${randomUUID()}`);
    await grant(user, 'ride_completed', `ride:${randomUUID()}`);
    const [expired] = await sql('select id from public.reward_grants where user_id = $1 order by created_at limit 1', [user]);
    await sql("update public.reward_grants set expires_at = now() - interval '1 minute' where id = $1", [expired.id]);
    const promoBefore = (await platformAccount('platform_promo')).balance;

    await sql('select private.expire_reward_grants()');
    await sql('select private.expire_reward_grants()'); // running again changes nothing

    assert.equal(await rewardBalance(user), 100);
    assert.equal((await platformAccount('platform_promo')).balance, promoBefore + 100);
    assert.equal((await one('select remaining from public.reward_grants where id = $1', [expired.id])).remaining, 0);
  });

  it('does not expire credit that is reserved for a ride in progress', async () => {
    await createCampaign('ride_completed', { amount: 100 });
    const user = await createUser();
    await grant(user, 'ride_completed', `ride:${randomUUID()}`);
    const account = await wallet(user, 'user_reward');
    await sql('select private.place_hold($1, gen_random_uuid(), 60)', [account.id]);
    await sql("update public.reward_grants set expires_at = now() - interval '1 minute' where user_id = $1", [user]);

    await sql('select private.expire_reward_grants()');
    assert.deepEqual(
      { balance: (await wallet(user, 'user_reward')).balance, held: (await wallet(user, 'user_reward')).held },
      { balance: 60, held: 60 },
      'only the unreserved 40 expired',
    );
  });
});

describe('campaign management', () => {
  const insertCampaign = (userId, code, extra = '') =>
    queryAs(userId, `insert into public.reward_campaigns (code, name, trigger, amount${extra ? ', issued_total' : ''}) values ($1, 'Spring promo', 'promo', 250${extra})`, [code]);

  it('is open to staff with rewards.manage only, and audited', async () => {
    const admin = await createStaff('admin');
    const support = await createStaff('support');
    const code = `spring_${randomUUID().slice(0, 8)}`;

    await expectDbError(insertCampaign(support, `${code}_s`), { code: PERMISSION_DENIED });
    await insertCampaign(admin, code);
    await expectDbError(insertCampaign(admin, `${code}_x`, ', 0'), { code: PERMISSION_DENIED });

    const audit = await sql("select actor_id, new_data ->> 'code' as code from public.audit_logs where action = 'reward_campaigns.insert' and new_data ->> 'code' = $1", [code]);
    assert.deepEqual(audit, [{ actor_id: admin, code }]);

    await queryAs(admin, 'update public.reward_campaigns set amount = 300 where code = $1', [code]);
    await expectDbError(
      queryAs(admin, 'update public.reward_campaigns set issued_total = 0 where code = $1', [code]),
      { code: PERMISSION_DENIED },
    );
  });

  it('allows only one active campaign per automatic trigger', async () => {
    await createCampaign('signup', { amount: 100 });
    await expectDbError(createCampaign('signup', { amount: 999 }), { code: '23505' });
  });

  it('rejects a check-in campaign without a streak schedule', async () => {
    await expectDbError(createCampaign('daily_checkin', {}), { code: '23514' });
    await expectDbError(createCampaign('signup', { amount: 10, streakAmounts: [1, 2] }), { code: '23514' });
  });

  it('lets a manager grant promotional credit once per request, with a reason', async () => {
    const admin = await createStaff('admin');
    const user = await createUser();
    const campaign = await createCampaign('promo', { amount: 0 });
    const key = randomUUID();
    const call = (target, amount, reason) =>
      asUser(admin, (db) => db.one('select public.admin_grant_reward($1, $2, $3, $4, $5) as granted', [target, campaign, amount, reason, key]));

    await expectDbError(call(user, 400, ''), { message: 'reason_required' });
    await expectDbError(call(admin, 400, 'A gift to myself'), { code: PERMISSION_DENIED });
    assert.equal((await call(user, 400, 'Apology for outage on 3 Dec')).granted, 400);
    assert.equal((await call(user, 400, 'Apology for outage on 3 Dec')).granted, 0, 'retry does not pay twice');
    assert.equal(await rewardBalance(user), 400);
    assert.equal((await sql("select 1 from public.audit_logs where action = 'rewards.manual_grant' and entity_id = $1", [user])).length, 1);
  });
});
