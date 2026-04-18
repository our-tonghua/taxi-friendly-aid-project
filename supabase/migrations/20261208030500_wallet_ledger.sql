-- Wallet: a double-entry ledger with fund reservation.
--
-- Invariants, each enforced by the database rather than by callers:
--   1. Every transaction's entries sum to zero (deferred constraint trigger).
--   2. An account's balance equals the sum of its entries; the `balance`
--      column is a cache written only by the ledger trigger.
--   3. A user account never goes negative, and reserved funds (`held`) never
--      exceed the balance (CHECK constraints).
--   4. Transactions and entries are immutable. Corrections are new transactions.
--   5. A transaction can be posted only once per idempotency key.
--
-- Money and promotional credit are separate accounts (`user_cash`,
-- `user_reward`) and are never merged.

create type public.wallet_account_kind as enum (
  'user_cash', 'user_reward', 'driver_earnings',
  'platform_clearing', 'platform_revenue', 'platform_promo', 'platform_loss'
);
create type public.wallet_transaction_type as enum (
  'topup', 'topup_refund', 'chargeback',
  'ride_payment', 'cancellation_fee', 'ride_refund',
  'reward_grant', 'reward_expiry',
  'payout', 'adjustment'
);
create type public.wallet_hold_status as enum ('active', 'captured', 'released');

insert into private.settings (key, value, description) values
  ('wallet.commission_percent', '15', 'Share of each fare kept by the platform.'),
  ('wallet.hold_buffer_percent', '20',
   'Reserved on top of the fare when a ride is requested, to cover waiting charges. The final charge never exceeds the reservation.'),
  ('wallet.reward_max_fare_percent', '50', 'Largest share of a fare that reward credits may pay.');

-- ── Accounts ────────────────────────────────────────────────────────────────
create table public.wallet_accounts (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid references public.profiles (id) on delete restrict,
  kind public.wallet_account_kind not null,
  currency char(3) not null check (currency ~ '^[A-Z]{3}$'),
  balance bigint not null default 0,
  held bigint not null default 0,
  available bigint generated always as (balance - held) stored,
  is_frozen boolean not null default false,
  created_at timestamptz not null default now(),
  constraint owner_matches_kind check (
    (owner_id is null) = (kind in ('platform_clearing', 'platform_revenue', 'platform_promo', 'platform_loss'))
  ),
  constraint user_balance_not_negative check (owner_id is null or balance >= 0),
  constraint held_within_balance check (held >= 0 and (owner_id is null or held <= balance))
);
comment on column public.wallet_accounts.balance is
  'Cache of the sum of this account''s ledger entries. Written only by the ledger trigger.';
comment on column public.wallet_accounts.held is
  'Funds reserved for bookings in progress. They cannot be spent on anything else.';

create unique index wallet_accounts_user_unique
  on public.wallet_accounts (owner_id, kind, currency) where owner_id is not null;
create unique index wallet_accounts_platform_unique
  on public.wallet_accounts (kind, currency) where owner_id is null;

-- ── Transactions and entries ────────────────────────────────────────────────
create table public.wallet_transactions (
  id uuid primary key default gen_random_uuid(),
  type public.wallet_transaction_type not null,
  currency char(3) not null check (currency ~ '^[A-Z]{3}$'),
  idempotency_key text not null unique check (char_length(idempotency_key) between 8 and 200),
  booking_id uuid,
  reference text,
  description text,
  metadata jsonb not null default '{}'::jsonb,
  created_by uuid references public.profiles (id) on delete restrict,
  created_at timestamptz not null default now()
);
create index wallet_transactions_booking_idx on public.wallet_transactions (booking_id) where booking_id is not null;

create table public.wallet_ledger_entries (
  id uuid primary key default gen_random_uuid(),
  transaction_id uuid not null references public.wallet_transactions (id) on delete restrict,
  account_id uuid not null references public.wallet_accounts (id) on delete restrict,
  amount bigint not null check (amount <> 0),
  balance_after bigint not null,
  created_at timestamptz not null default now()
);
comment on column public.wallet_ledger_entries.amount is
  'Signed change to the account balance in minor units. Positive credits the account.';
create index wallet_ledger_entries_account_idx on public.wallet_ledger_entries (account_id, created_at desc);
create index wallet_ledger_entries_transaction_idx on public.wallet_ledger_entries (transaction_id);

create table public.wallet_holds (
  id uuid primary key default gen_random_uuid(),
  account_id uuid not null references public.wallet_accounts (id) on delete restrict,
  booking_id uuid not null,
  amount bigint not null check (amount > 0),
  status public.wallet_hold_status not null default 'active',
  captured_amount bigint,
  created_at timestamptz not null default now(),
  resolved_at timestamptz,
  unique (booking_id, account_id),
  constraint captured_amount_valid check (
    (status = 'captured' and captured_amount between 0 and amount) or (status <> 'captured' and captured_amount is null)
  ),
  constraint resolved_when_closed check ((status = 'active') = (resolved_at is null))
);
create index wallet_holds_account_active_idx on public.wallet_holds (account_id) where status = 'active';

-- ── Ledger triggers ─────────────────────────────────────────────────────────
-- Applies an entry to its account. The account row lock taken here is what
-- serializes concurrent spends; the CHECK constraints then reject an overdraft.
create function private.apply_ledger_entry()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_account public.wallet_accounts;
  v_transaction public.wallet_transactions;
begin
  select * into v_transaction from public.wallet_transactions where id = new.transaction_id;
  select * into v_account from public.wallet_accounts where id = new.account_id for update;
  if not found then
    raise exception 'wallet_account_not_found' using errcode = 'P0001';
  end if;
  if v_account.currency <> v_transaction.currency then
    raise exception 'currency_mismatch' using errcode = 'P0001';
  end if;
  -- A frozen wallet can still be debited by the platform (chargebacks, refunds,
  -- adjustments), but its owner cannot spend from it.
  if new.amount < 0 and v_account.is_frozen
     and v_transaction.type not in ('chargeback', 'topup_refund', 'adjustment', 'reward_expiry') then
    raise exception 'wallet_frozen' using errcode = 'P0001';
  end if;

  update public.wallet_accounts
  set balance = balance + new.amount
  where id = new.account_id
  returning balance into new.balance_after;
  return new;
end
$$;

create trigger wallet_ledger_entries_apply
  before insert on public.wallet_ledger_entries
  for each row execute function private.apply_ledger_entry();

-- Checked at commit, so entries can be inserted one by one inside a transaction.
create function private.assert_transaction_balanced()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if (select coalesce(sum(amount), 0) from public.wallet_ledger_entries where transaction_id = new.transaction_id) <> 0 then
    raise exception 'unbalanced_transaction' using
      errcode = 'P0001', detail = format('transaction %s does not sum to zero', new.transaction_id);
  end if;
  return null;
end
$$;

create constraint trigger wallet_ledger_entries_balanced
  after insert on public.wallet_ledger_entries
  deferrable initially deferred
  for each row execute function private.assert_transaction_balanced();

create trigger wallet_transactions_immutable
  before update or delete on public.wallet_transactions
  for each row execute function private.reject_mutation();
create trigger wallet_transactions_no_truncate
  before truncate on public.wallet_transactions
  for each statement execute function private.reject_mutation();
create trigger wallet_ledger_entries_immutable
  before update or delete on public.wallet_ledger_entries
  for each row execute function private.reject_mutation();
create trigger wallet_ledger_entries_no_truncate
  before truncate on public.wallet_ledger_entries
  for each statement execute function private.reject_mutation();
create trigger wallet_accounts_no_delete
  before delete on public.wallet_accounts
  for each row execute function private.reject_mutation();

-- ── Accounts: creation and lookup ───────────────────────────────────────────
create function private.wallet_account(p_owner_id uuid, p_kind public.wallet_account_kind)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_currency char(3) := private.setting_text('platform.currency');
  v_id uuid;
begin
  select id into v_id from public.wallet_accounts
  where owner_id is not distinct from p_owner_id and kind = p_kind and currency = v_currency;
  if v_id is null then
    insert into public.wallet_accounts (owner_id, kind, currency)
    values (p_owner_id, p_kind, v_currency)
    on conflict do nothing
    returning id into v_id;
    if v_id is null then
      select id into v_id from public.wallet_accounts
      where owner_id is not distinct from p_owner_id and kind = p_kind and currency = v_currency;
    end if;
  end if;
  return v_id;
end
$$;

create function private.create_user_wallets()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  perform private.wallet_account(new.id, 'user_cash');
  perform private.wallet_account(new.id, 'user_reward');
  return new;
end
$$;

create trigger profiles_create_wallets
  after insert on public.profiles
  for each row execute function private.create_user_wallets();

create function private.create_driver_wallet()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  perform private.wallet_account(new.user_id, 'driver_earnings');
  return new;
end
$$;

create trigger driver_profiles_create_wallet
  after insert on public.driver_profiles
  for each row execute function private.create_driver_wallet();

-- Accounts for users who registered before this migration, and the platform's own.
select private.wallet_account(p.id, 'user_cash'), private.wallet_account(p.id, 'user_reward')
from public.profiles p;
select private.wallet_account(d.user_id, 'driver_earnings') from public.driver_profiles d;
select private.wallet_account(null, k)
from unnest(array['platform_clearing', 'platform_revenue', 'platform_promo', 'platform_loss']::public.wallet_account_kind[]) k;

-- ── Posting ─────────────────────────────────────────────────────────────────
-- The only way value moves. `p_entries` is a JSON array of
-- {"account_id": uuid, "amount": bigint}. Returns the transaction id; when the
-- idempotency key was already used it returns the original transaction and
-- changes nothing.
create function private.post_transaction(
  p_type public.wallet_transaction_type,
  p_idempotency_key text,
  p_entries jsonb,
  p_booking_id uuid default null,
  p_reference text default null,
  p_description text default null,
  p_metadata jsonb default '{}'::jsonb,
  p_created_by uuid default null
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_id uuid;
  v_sum bigint;
  v_count integer;
  v_currencies integer;
  v_currency char(3);
  v_entry record;
begin
  select coalesce(sum((e ->> 'amount')::bigint), 0), count(*)
  into v_sum, v_count
  from jsonb_array_elements(p_entries) e
  where (e ->> 'amount')::bigint <> 0;

  if v_count < 2 or v_sum <> 0 then
    raise exception 'unbalanced_transaction' using errcode = 'P0001';
  end if;

  select count(distinct a.currency), min(a.currency)
  into v_currencies, v_currency
  from jsonb_array_elements(p_entries) e
  join public.wallet_accounts a on a.id = (e ->> 'account_id')::uuid;
  if v_currencies <> 1 then
    raise exception 'currency_mismatch' using errcode = 'P0001';
  end if;

  insert into public.wallet_transactions
    (type, currency, idempotency_key, booking_id, reference, description, metadata, created_by)
  values
    (p_type, v_currency, p_idempotency_key, p_booking_id, p_reference, p_description,
     coalesce(p_metadata, '{}'::jsonb), p_created_by)
  on conflict (idempotency_key) do nothing
  returning id into v_id;

  if v_id is null then
    select id into v_id from public.wallet_transactions where idempotency_key = p_idempotency_key;
    return v_id;
  end if;

  -- Accounts are touched in id order so two transactions over the same
  -- accounts always lock them in the same sequence and cannot deadlock.
  begin
    for v_entry in
      select (e ->> 'account_id')::uuid as account_id, sum((e ->> 'amount')::bigint) as amount
      from jsonb_array_elements(p_entries) e
      group by 1
      having sum((e ->> 'amount')::bigint) <> 0
      order by 1
    loop
      insert into public.wallet_ledger_entries (transaction_id, account_id, amount, balance_after)
      values (v_id, v_entry.account_id, v_entry.amount, 0);
    end loop;
  exception
    when check_violation then
      raise exception 'insufficient_funds' using errcode = 'P0001';
  end;

  return v_id;
end
$$;

-- ── Holds ───────────────────────────────────────────────────────────────────
-- Reserves funds for a booking. The single UPDATE is the double-spend guard:
-- it succeeds only while the unreserved balance covers the amount, and the
-- row lock makes concurrent reservations queue up behind each other.
create function private.place_hold(p_account_id uuid, p_booking_id uuid, p_amount bigint)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_id uuid;
begin
  if p_amount is null or p_amount <= 0 then
    raise exception 'invalid_amount' using errcode = 'P0001';
  end if;

  update public.wallet_accounts
  set held = held + p_amount
  where id = p_account_id and not is_frozen and balance - held >= p_amount;
  if not found then
    if exists (select 1 from public.wallet_accounts where id = p_account_id and is_frozen) then
      raise exception 'wallet_frozen' using errcode = 'P0001';
    end if;
    raise exception 'insufficient_funds' using errcode = 'P0001';
  end if;

  insert into public.wallet_holds (account_id, booking_id, amount)
  values (p_account_id, p_booking_id, p_amount)
  returning id into v_id;
  return v_id;
end
$$;

-- Ends a hold. With p_capture_amount the reservation is consumed: the caller
-- posts the matching ledger transaction in the same database transaction.
-- Without it the funds simply become available again. Safe to call twice.
create function private.resolve_hold(p_hold_id uuid, p_capture_amount bigint default null)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_hold public.wallet_holds;
begin
  select * into v_hold from public.wallet_holds where id = p_hold_id for update;
  if not found then
    raise exception 'hold_not_found' using errcode = 'P0001';
  end if;
  if v_hold.status <> 'active' then
    return;
  end if;
  if p_capture_amount is not null and (p_capture_amount < 0 or p_capture_amount > v_hold.amount) then
    raise exception 'capture_exceeds_hold' using errcode = 'P0001';
  end if;

  update public.wallet_accounts set held = held - v_hold.amount where id = v_hold.account_id;
  update public.wallet_holds
  set status = case when p_capture_amount is null then 'released' else 'captured' end::public.wallet_hold_status,
      captured_amount = p_capture_amount,
      resolved_at = now()
  where id = p_hold_id;
end
$$;

-- ── Reconciliation ──────────────────────────────────────────────────────────
-- Every row returned is a defect: a cached balance that disagrees with the
-- ledger, a `held` total that disagrees with the active holds, an unbalanced
-- transaction, or a ledger that does not sum to zero overall.
create function private.ledger_discrepancies()
returns table (problem text, subject uuid, expected bigint, actual bigint)
language sql
stable
security definer
set search_path = ''
as $$
  select 'balance_mismatch', a.id, coalesce(e.total, 0), a.balance
  from public.wallet_accounts a
  left join (select account_id, sum(amount) as total from public.wallet_ledger_entries group by 1) e
    on e.account_id = a.id
  where a.balance <> coalesce(e.total, 0)
  union all
  select 'held_mismatch', a.id, coalesce(h.total, 0), a.held
  from public.wallet_accounts a
  left join (select account_id, sum(amount) as total from public.wallet_holds where status = 'active' group by 1) h
    on h.account_id = a.id
  where a.held <> coalesce(h.total, 0)
  union all
  select 'unbalanced_transaction', e.transaction_id, 0, sum(e.amount)::bigint
  from public.wallet_ledger_entries e
  group by e.transaction_id
  having sum(e.amount) <> 0
  union all
  select 'ledger_not_zero_sum', null, 0, t.total
  from (select coalesce(sum(amount), 0)::bigint as total from public.wallet_ledger_entries) t
  where t.total <> 0
$$;

-- ── Staff: manual adjustment ────────────────────────────────────────────────
-- Goodwill credits and corrections. Cash adjustments are funded from platform
-- revenue and reward adjustments from the promotion budget, so the ledger
-- still balances and the cost is visible.
create function public.admin_adjust_wallet(
  p_user_id uuid,
  p_kind public.wallet_account_kind,
  p_amount bigint,
  p_reason text,
  p_idempotency_key text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_actor uuid := private.require_permission('wallet.adjust');
  v_reason text := private.require_reason(p_reason);
  v_account uuid;
  v_counterparty uuid;
  v_transaction uuid;
begin
  if p_kind not in ('user_cash', 'user_reward', 'driver_earnings') then
    perform private.fail('invalid_account_kind');
  end if;
  if p_amount is null or p_amount = 0 then
    perform private.fail('invalid_amount');
  end if;
  if p_user_id = v_actor then
    perform private.deny('cannot adjust your own wallet');
  end if;

  select id into v_account from public.wallet_accounts
  where owner_id = p_user_id and kind = p_kind and currency = private.setting_text('platform.currency');
  if v_account is null then
    perform private.fail('wallet_account_not_found');
  end if;
  v_counterparty := private.wallet_account(
    null, case when p_kind = 'user_reward' then 'platform_promo' else 'platform_revenue' end::public.wallet_account_kind);

  v_transaction := private.post_transaction(
    'adjustment', 'adjust:' || p_idempotency_key,
    jsonb_build_array(
      jsonb_build_object('account_id', v_account, 'amount', p_amount),
      jsonb_build_object('account_id', v_counterparty, 'amount', -p_amount)),
    null, null, v_reason, '{}'::jsonb, v_actor);

  perform private.audit('wallet.adjust', 'wallet_accounts', v_account::text, null,
    jsonb_build_object('amount', p_amount, 'kind', p_kind, 'transaction_id', v_transaction), v_reason);
  return v_transaction;
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.wallet_accounts enable row level security;
alter table public.wallet_transactions enable row level security;
alter table public.wallet_ledger_entries enable row level security;
alter table public.wallet_holds enable row level security;

create function private.owns_wallet_account(p_account_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.wallet_accounts where id = p_account_id and owner_id = auth.uid()
  )
$$;

create policy wallet_accounts_select_own on public.wallet_accounts
  for select to authenticated using (owner_id = (select auth.uid()));
create policy wallet_accounts_select_staff on public.wallet_accounts
  for select to authenticated using (private.has_permission((select auth.uid()), 'payments.read'));

create policy wallet_ledger_entries_select_own on public.wallet_ledger_entries
  for select to authenticated using (private.owns_wallet_account(account_id));
create policy wallet_ledger_entries_select_staff on public.wallet_ledger_entries
  for select to authenticated using (private.has_permission((select auth.uid()), 'payments.read'));

-- A user sees a transaction when one of its entries touches an account they own.
create policy wallet_transactions_select_own on public.wallet_transactions
  for select to authenticated
  using (
    exists (
      select 1 from public.wallet_ledger_entries e
      where e.transaction_id = wallet_transactions.id and private.owns_wallet_account(e.account_id)
    )
  );
create policy wallet_transactions_select_staff on public.wallet_transactions
  for select to authenticated using (private.has_permission((select auth.uid()), 'payments.read'));

create policy wallet_holds_select_own on public.wallet_holds
  for select to authenticated using (private.owns_wallet_account(account_id));
create policy wallet_holds_select_staff on public.wallet_holds
  for select to authenticated using (private.has_permission((select auth.uid()), 'payments.read'));

-- Read-only for clients. There is deliberately no INSERT, UPDATE or DELETE grant.
grant select on public.wallet_accounts, public.wallet_transactions, public.wallet_ledger_entries, public.wallet_holds
  to authenticated;

grant execute on function private.owns_wallet_account(uuid) to authenticated;
grant execute on function public.admin_adjust_wallet(uuid, public.wallet_account_kind, bigint, text, text) to authenticated;
