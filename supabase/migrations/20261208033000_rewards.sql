-- Rewards: campaigns, grants, daily check-in streaks and expiry.
--
-- Reward credits are balances in `user_reward` wallet accounts, so every grant,
-- redemption and expiry is a ledger transaction funded from (or returned to)
-- the `platform_promo` account. This migration adds the rules that decide
-- when credits are issued:
--   * each rewardable event has a unique dedupe key, so it can pay only once;
--   * campaigns carry per-user limits, a total budget and a validity window;
--   * each grant tracks how much of it is left, so the oldest-expiring credits
--     are spent first and expiry removes only what remains;
--   * a check-in is an explicit action by the user, never background tracking.
--
-- No campaign is seeded. Giving credit away is a business decision that an
-- administrator makes by creating one.

create type public.reward_trigger as enum (
  'signup', 'first_ride', 'ride_completed', 'daily_checkin',
  'referral_referrer', 'referral_referee', 'feedback', 'promo'
);

create table public.reward_campaigns (
  id uuid primary key default gen_random_uuid(),
  code text not null unique check (code ~ '^[a-z0-9_]{3,40}$'),
  name text not null check (char_length(btrim(name)) between 1 and 80),
  description text,
  trigger public.reward_trigger not null,
  amount bigint not null default 0 check (amount >= 0),
  streak_amounts bigint[],
  credit_ttl_days integer not null default 90 check (credit_ttl_days between 1 and 3650),
  per_user_limit integer check (per_user_limit is null or per_user_limit > 0),
  total_budget bigint check (total_budget is null or total_budget > 0),
  issued_total bigint not null default 0 check (issued_total >= 0),
  starts_at timestamptz not null default now(),
  ends_at timestamptz,
  is_active boolean not null default true,
  created_by uuid default auth.uid() references public.profiles (id) on delete set null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint window_valid check (ends_at is null or ends_at > starts_at),
  constraint budget_not_exceeded check (total_budget is null or issued_total <= total_budget),
  -- Daily check-in pays by position in the streak: streak_amounts[1] on day 1,
  -- and so on, repeating after the last element (a 7-element array is a weekly cycle).
  constraint streak_schedule_valid check (
    (trigger = 'daily_checkin'
      and streak_amounts is not null
      and cardinality(streak_amounts) between 1 and 31
      and 0 <= all (streak_amounts))
    or (trigger <> 'daily_checkin' and streak_amounts is null)
  )
);
comment on column public.reward_campaigns.per_user_limit is
  'Most grants one user can receive from this campaign. Null means no limit beyond the dedupe key.';

-- Automatic triggers resolve to exactly one campaign. Manual promotions may overlap.
create unique index reward_campaigns_one_active_per_trigger
  on public.reward_campaigns (trigger) where is_active and trigger <> 'promo';

create trigger reward_campaigns_set_updated_at
  before update on public.reward_campaigns
  for each row execute function private.set_updated_at();
create trigger reward_campaigns_audit
  after insert or update or delete on public.reward_campaigns
  for each row execute function private.audit_row_change();

create table public.reward_grants (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles (id) on delete restrict,
  campaign_id uuid not null references public.reward_campaigns (id) on delete restrict,
  dedupe_key text not null unique check (char_length(dedupe_key) between 5 and 200),
  amount bigint not null check (amount > 0),
  remaining bigint not null,
  expires_at timestamptz not null,
  transaction_id uuid not null references public.wallet_transactions (id) on delete restrict,
  created_at timestamptz not null default now(),
  constraint remaining_within_amount check (remaining between 0 and amount)
);
create index reward_grants_user_idx on public.reward_grants (user_id, created_at desc);
create index reward_grants_unspent_idx on public.reward_grants (user_id, expires_at) where remaining > 0;
create index reward_grants_expiry_idx on public.reward_grants (expires_at) where remaining > 0;

create table public.user_streaks (
  user_id uuid primary key references public.profiles (id) on delete cascade,
  current_streak integer not null default 0 check (current_streak >= 0),
  longest_streak integer not null default 0 check (longest_streak >= current_streak),
  last_checkin_on date,
  updated_at timestamptz not null default now()
);

-- ── Granting ────────────────────────────────────────────────────────────────
-- All reward changes for one user run one at a time. An advisory lock is used
-- instead of a row lock so it cannot participate in the ledger's account-lock
-- ordering and cause a deadlock.
create function private.lock_user_rewards(p_user_id uuid)
returns void
language sql
set search_path = ''
as $$
  select pg_advisory_xact_lock(hashtextextended('rewards:' || p_user_id::text, 0))
$$;

-- Issues credit for one event and returns the amount granted. Returns 0, without
-- raising, whenever the event does not qualify: no active campaign, account not
-- active or email not verified, the event was already rewarded, or a limit or
-- budget is exhausted. Callers treat rewards as a side effect that must never
-- fail the action that earned them.
create function private.grant_reward(
  p_user_id uuid,
  p_trigger public.reward_trigger,
  p_dedupe_key text,
  p_amount bigint default null,
  p_campaign_id uuid default null
)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_campaign public.reward_campaigns;
  v_amount bigint;
  v_transaction uuid;
begin
  if not private.is_active(p_user_id)
     or not exists (select 1 from auth.users u where u.id = p_user_id and u.email_confirmed_at is not null) then
    return 0;
  end if;

  perform private.lock_user_rewards(p_user_id);

  if exists (select 1 from public.reward_grants where dedupe_key = p_dedupe_key) then
    return 0;
  end if;

  -- Locking the campaign row keeps the budget check and the issued total consistent.
  select * into v_campaign
  from public.reward_campaigns c
  where c.trigger = p_trigger
    and (p_campaign_id is null or c.id = p_campaign_id)
    and c.is_active
    and c.starts_at <= now()
    and (c.ends_at is null or c.ends_at > now())
  order by c.created_at
  limit 1
  for update;
  if not found then
    return 0;
  end if;

  v_amount := coalesce(p_amount, v_campaign.amount);
  if v_amount <= 0 then
    return 0;
  end if;
  if v_campaign.per_user_limit is not null
     and (select count(*) from public.reward_grants g
          where g.user_id = p_user_id and g.campaign_id = v_campaign.id) >= v_campaign.per_user_limit then
    return 0;
  end if;
  if v_campaign.total_budget is not null and v_campaign.issued_total + v_amount > v_campaign.total_budget then
    return 0;
  end if;

  v_transaction := private.post_transaction(
    'reward_grant', 'reward:' || p_dedupe_key,
    jsonb_build_array(
      jsonb_build_object('account_id', private.wallet_account(p_user_id, 'user_reward'), 'amount', v_amount),
      jsonb_build_object('account_id', private.wallet_account(null, 'platform_promo'), 'amount', -v_amount)),
    null, v_campaign.code, v_campaign.name);

  insert into public.reward_grants (user_id, campaign_id, dedupe_key, amount, remaining, expires_at, transaction_id)
  values (p_user_id, v_campaign.id, p_dedupe_key, v_amount, v_amount,
          now() + make_interval(days => v_campaign.credit_ttl_days), v_transaction);

  update public.reward_campaigns set issued_total = issued_total + v_amount where id = v_campaign.id;

  perform private.notify(p_user_id, 'reward.granted',
    jsonb_build_object('amount', v_amount, 'campaign', v_campaign.code, 'trigger', p_trigger));
  return v_amount;
end
$$;

-- Marks redeemed credit as spent, oldest-expiring grant first. Called by ride
-- settlement in the same transaction that debits the reward account.
create function private.consume_reward_grants(p_user_id uuid, p_amount bigint)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_left bigint := p_amount;
  v_grant record;
  v_take bigint;
begin
  if p_amount is null or p_amount <= 0 then
    return;
  end if;
  perform private.lock_user_rewards(p_user_id);
  for v_grant in
    select id, remaining from public.reward_grants
    where user_id = p_user_id and remaining > 0
    order by expires_at, created_at, id
    for update
  loop
    exit when v_left <= 0;
    v_take := least(v_grant.remaining, v_left);
    update public.reward_grants set remaining = remaining - v_take where id = v_grant.id;
    v_left := v_left - v_take;
  end loop;
end
$$;

-- Returns expired, unspent credit to the promotion budget. Credit that is
-- currently reserved for a ride is left alone and picked up by a later run.
-- Returns the number of grants touched. Scheduled by pg_cron in production.
create function private.expire_reward_grants(p_limit integer default 500)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_grant record;
  v_account uuid;
  v_available bigint;
  v_expire bigint;
  v_count integer := 0;
begin
  for v_grant in
    select id, user_id, remaining from public.reward_grants
    where remaining > 0 and expires_at <= now()
    order by expires_at
    limit greatest(p_limit, 1)
    for update skip locked
  loop
    perform private.lock_user_rewards(v_grant.user_id);
    v_account := private.wallet_account(v_grant.user_id, 'user_reward');
    select available into v_available from public.wallet_accounts where id = v_account;
    -- Re-read under the user lock: a redemption may have spent part of it meanwhile.
    select least(g.remaining, greatest(v_available, 0)) into v_expire
    from public.reward_grants g where g.id = v_grant.id;
    continue when v_expire <= 0;

    perform private.post_transaction(
      'reward_expiry', 'reward_expiry:' || v_grant.id::text || ':' || v_grant.remaining::text,
      jsonb_build_array(
        jsonb_build_object('account_id', v_account, 'amount', -v_expire),
        jsonb_build_object('account_id', private.wallet_account(null, 'platform_promo'), 'amount', v_expire)),
      null, v_grant.id::text, 'Reward credit expired');
    update public.reward_grants set remaining = remaining - v_expire where id = v_grant.id;
    v_count := v_count + 1;
  end loop;
  return v_count;
end
$$;

-- ── Sign-up reward ──────────────────────────────────────────────────────────
-- Paid when the email address is confirmed, not when the account is created,
-- so unverified throwaway accounts earn nothing. A failure here must never
-- block sign-up or email confirmation.
create function private.on_user_email_confirmed()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if new.email_confirmed_at is not null
     and (tg_op = 'INSERT' or old.email_confirmed_at is null) then
    begin
      perform private.grant_reward(new.id, 'signup', 'signup:' || new.id::text);
    exception when others then
      raise warning 'sign-up reward failed for %: %', new.id, sqlerrm;
    end;
  end if;
  return new;
end
$$;

-- Named to sort after on_auth_user_created, which creates the profile and wallets.
create trigger on_auth_user_email_confirmed
  after insert or update on auth.users
  for each row execute function private.on_user_email_confirmed();

-- ── Daily check-in ──────────────────────────────────────────────────────────
-- The user taps "check in". The day is decided by the platform time zone on the
-- server, so changing the device clock achieves nothing.
create function public.reward_daily_checkin()
returns table (granted bigint, current_streak integer, already_checked_in boolean)
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
  v_today date := (now() at time zone private.setting_text('platform.timezone'))::date;
  v_streak public.user_streaks;
  v_new_streak integer;
  v_schedule bigint[];
  v_amount bigint;
begin
  perform private.lock_user_rewards(v_uid);

  insert into public.user_streaks (user_id) values (v_uid) on conflict do nothing;
  select * into v_streak from public.user_streaks where user_id = v_uid for update;

  if v_streak.last_checkin_on = v_today then
    return query select 0::bigint, v_streak.current_streak, true;
    return;
  end if;

  v_new_streak := case when v_streak.last_checkin_on = v_today - 1 then v_streak.current_streak + 1 else 1 end;
  update public.user_streaks
  set current_streak = v_new_streak,
      longest_streak = greatest(longest_streak, v_new_streak),
      last_checkin_on = v_today,
      updated_at = now()
  where user_id = v_uid;

  select c.streak_amounts into v_schedule
  from public.reward_campaigns c
  where c.trigger = 'daily_checkin' and c.is_active and c.starts_at <= now() and (c.ends_at is null or c.ends_at > now());

  if v_schedule is null then
    v_amount := 0;
  else
    v_amount := private.grant_reward(
      v_uid, 'daily_checkin', 'checkin:' || v_uid::text || ':' || v_today::text,
      v_schedule[((v_new_streak - 1) % cardinality(v_schedule)) + 1]);
  end if;

  return query select v_amount, v_new_streak, false;
end
$$;

-- ── Staff: manual promotional grant ─────────────────────────────────────────
create function public.admin_grant_reward(
  p_user_id uuid,
  p_campaign_id uuid,
  p_amount bigint,
  p_reason text,
  p_idempotency_key text
)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('rewards.manage');
  v_reason text := private.require_reason(p_reason);
  v_granted bigint;
begin
  if p_user_id = v_actor then
    perform private.deny('cannot grant rewards to yourself');
  end if;
  if p_amount is null or p_amount <= 0 then
    perform private.fail('invalid_amount');
  end if;
  if not exists (select 1 from public.reward_campaigns where id = p_campaign_id and trigger = 'promo') then
    perform private.fail('campaign_not_found', 'Manual grants need a promo campaign.');
  end if;

  v_granted := private.grant_reward(
    p_user_id, 'promo', 'promo:' || p_campaign_id::text || ':' || p_idempotency_key, p_amount, p_campaign_id);
  if v_granted > 0 then
    perform private.audit('rewards.manual_grant', 'profiles', p_user_id::text, null,
      jsonb_build_object('amount', v_granted, 'campaign_id', p_campaign_id), v_reason);
  end if;
  return v_granted;
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.reward_campaigns enable row level security;
alter table public.reward_grants enable row level security;
alter table public.user_streaks enable row level security;

create policy reward_campaigns_select_active on public.reward_campaigns
  for select to authenticated
  using (is_active and starts_at <= now() and (ends_at is null or ends_at > now()));
create policy reward_campaigns_select_managers on public.reward_campaigns
  for select to authenticated using (private.has_permission((select auth.uid()), 'rewards.manage'));
create policy reward_campaigns_insert_managers on public.reward_campaigns
  for insert to authenticated with check (private.has_permission((select auth.uid()), 'rewards.manage'));
create policy reward_campaigns_update_managers on public.reward_campaigns
  for update to authenticated
  using (private.has_permission((select auth.uid()), 'rewards.manage'))
  with check (private.has_permission((select auth.uid()), 'rewards.manage'));

create policy reward_grants_select_own on public.reward_grants
  for select to authenticated using (user_id = (select auth.uid()));
create policy reward_grants_select_managers on public.reward_grants
  for select to authenticated using (private.has_permission((select auth.uid()), 'rewards.manage'));

create policy user_streaks_select_own on public.user_streaks
  for select to authenticated using (user_id = (select auth.uid()));

grant select on public.reward_campaigns, public.reward_grants, public.user_streaks to authenticated;
-- Campaign managers edit configuration; the issued total is maintained by the system only.
grant insert (code, name, description, trigger, amount, streak_amounts, credit_ttl_days,
              per_user_limit, total_budget, starts_at, ends_at, is_active)
  on public.reward_campaigns to authenticated;
grant update (name, description, amount, streak_amounts, credit_ttl_days,
              per_user_limit, total_budget, starts_at, ends_at, is_active)
  on public.reward_campaigns to authenticated;

grant execute on function
  public.reward_daily_checkin(),
  public.admin_grant_reward(uuid, uuid, bigint, text, text)
to authenticated;
