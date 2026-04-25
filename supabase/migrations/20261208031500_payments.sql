-- Payment provider integration: the only path by which external money enters
-- or leaves the ledger.
--
-- The provider is behind an abstraction in the edge functions. They verify the
-- webhook signature, translate provider-specific events into the neutral event
-- types below, and call these service-role functions. Nothing here trusts a
-- client, and no card number or CVV is ever stored: only provider references
-- and display data.

create type public.payment_intent_status as enum (
  'pending', 'succeeded', 'failed', 'canceled', 'refunded', 'disputed'
);

insert into private.settings (key, value, description) values
  ('wallet.topup_min', '100', 'Smallest top-up, in minor currency units.'),
  ('wallet.topup_max', '50000', 'Largest single top-up, in minor currency units.'),
  ('wallet.max_cash_balance', '200000',
   'Largest cash balance a wallet may hold after a top-up, in minor units. Stored-value limits are regulated; confirm per market.');

create table public.payment_intents (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles (id) on delete restrict,
  provider text not null check (provider ~ '^[a-z0-9_]{2,30}$'),
  provider_reference text not null check (char_length(provider_reference) between 1 and 200),
  amount bigint not null check (amount > 0),
  currency char(3) not null check (currency ~ '^[A-Z]{3}$'),
  status public.payment_intent_status not null default 'pending',
  refunded_amount bigint not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (provider, provider_reference),
  constraint refunded_within_amount check (refunded_amount between 0 and amount)
);
create index payment_intents_user_idx on public.payment_intents (user_id, created_at desc);

create trigger payment_intents_set_updated_at
  before update on public.payment_intents
  for each row execute function private.set_updated_at();

create table public.payment_events (
  id uuid primary key default gen_random_uuid(),
  provider text not null,
  event_id text not null check (char_length(event_id) between 1 and 200),
  event_type text not null,
  payment_intent_id uuid references public.payment_intents (id) on delete restrict,
  outcome text not null,
  payload jsonb not null default '{}'::jsonb,
  received_at timestamptz not null default now(),
  unique (provider, event_id)
);
comment on table public.payment_events is
  'Every verified provider event, stored once. `outcome` records what the ledger did with it.';

create trigger payment_events_immutable
  before update or delete on public.payment_events
  for each row execute function private.reject_mutation();
create trigger payment_events_no_truncate
  before truncate on public.payment_events
  for each statement execute function private.reject_mutation();

create table public.payment_methods (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles (id) on delete cascade,
  provider text not null check (provider ~ '^[a-z0-9_]{2,30}$'),
  provider_reference text not null check (char_length(provider_reference) between 1 and 200),
  brand text check (brand is null or char_length(brand) <= 30),
  last_four char(4) check (last_four is null or last_four ~ '^[0-9]{4}$'),
  expires_month smallint check (expires_month is null or expires_month between 1 and 12),
  expires_year smallint check (expires_year is null or expires_year between 2000 and 2100),
  created_at timestamptz not null default now(),
  unique (provider, provider_reference)
);
comment on table public.payment_methods is
  'Provider tokens and display data only. Card numbers and CVVs never reach this system.';
create index payment_methods_user_idx on public.payment_methods (user_id);

-- ── Service functions ───────────────────────────────────────────────────────
-- Called after the edge function has created the payment with the provider.
create function public.service_create_payment_intent(
  p_user_id uuid,
  p_provider text,
  p_provider_reference text,
  p_amount bigint,
  p_currency text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_id uuid;
  v_balance bigint;
begin
  if not private.is_active(p_user_id) then
    perform private.fail('account_not_active');
  end if;
  if upper(p_currency) <> private.setting_text('platform.currency') then
    perform private.fail('currency_not_supported');
  end if;
  if p_amount is null
     or p_amount < private.setting_int('wallet.topup_min')
     or p_amount > private.setting_int('wallet.topup_max') then
    perform private.fail('topup_amount_out_of_range');
  end if;

  select balance into v_balance from public.wallet_accounts
  where owner_id = p_user_id and kind = 'user_cash' and currency = upper(p_currency);
  if v_balance is null then
    perform private.fail('wallet_account_not_found');
  end if;
  if exists (select 1 from public.wallet_accounts where owner_id = p_user_id and is_frozen) then
    perform private.fail('wallet_frozen');
  end if;
  if v_balance + p_amount > private.setting_int('wallet.max_cash_balance') then
    perform private.fail('wallet_balance_limit');
  end if;

  insert into public.payment_intents (user_id, provider, provider_reference, amount, currency)
  values (p_user_id, p_provider, p_provider_reference, p_amount, upper(p_currency))
  returning id into v_id;
  return v_id;
end
$$;

-- Applies one verified provider event exactly once and returns what was done:
--   applied                 the ledger or the intent was updated
--   duplicate               this (provider, event_id) was already processed
--   ignored:<reason>        a valid event that needs no action
--   rejected:<reason>       an event that does not match our records; needs a human
--
-- Events for one payment are serialized by locking its intent row, and the
-- ledger transaction carries the event id as its idempotency key, so a
-- redelivered or concurrently delivered webhook can never credit twice.
create function public.service_record_payment_event(
  p_provider text,
  p_event_id text,
  p_event_type text,
  p_provider_reference text,
  p_amount bigint default null,
  p_currency text default null,
  p_payload jsonb default '{}'::jsonb
)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_intent public.payment_intents;
  v_outcome text;
  v_cash uuid;
  v_clearing uuid;
  v_loss uuid;
  v_available bigint;
  v_from_user bigint;
  v_refundable bigint;
  v_entries jsonb;
  v_key text := 'payment:' || p_provider || ':' || p_event_id;
begin
  select * into v_intent from public.payment_intents
  where provider = p_provider and provider_reference = p_provider_reference
  for update;

  if exists (select 1 from public.payment_events where provider = p_provider and event_id = p_event_id) then
    return 'duplicate';
  end if;

  if v_intent.id is null then
    v_outcome := 'rejected:unknown_payment';
  elsif p_event_type = 'payment.succeeded' then
    if v_intent.status <> 'pending' then
      v_outcome := 'ignored:already_' || v_intent.status::text;
    elsif p_amount is distinct from v_intent.amount or upper(p_currency) is distinct from v_intent.currency then
      -- Never credit an amount other than the one we asked the provider to collect.
      v_outcome := 'rejected:amount_mismatch';
    else
      v_cash := private.wallet_account(v_intent.user_id, 'user_cash');
      v_clearing := private.wallet_account(null, 'platform_clearing');
      perform private.post_transaction(
        'topup', v_key,
        jsonb_build_array(
          jsonb_build_object('account_id', v_cash, 'amount', v_intent.amount),
          jsonb_build_object('account_id', v_clearing, 'amount', -v_intent.amount)),
        null, v_intent.id::text, 'Wallet top-up');
      update public.payment_intents set status = 'succeeded' where id = v_intent.id;
      perform private.notify(v_intent.user_id, 'wallet.topup_succeeded',
        jsonb_build_object('amount', v_intent.amount, 'currency', v_intent.currency));
      v_outcome := 'applied';
    end if;
  elsif p_event_type in ('payment.failed', 'payment.canceled') then
    if v_intent.status <> 'pending' then
      v_outcome := 'ignored:already_' || v_intent.status::text;
    else
      update public.payment_intents
      set status = case when p_event_type = 'payment.failed' then 'failed' else 'canceled' end::public.payment_intent_status
      where id = v_intent.id;
      perform private.notify(v_intent.user_id, 'wallet.topup_failed', jsonb_build_object('amount', v_intent.amount));
      v_outcome := 'applied';
    end if;
  elsif p_event_type in ('refund.succeeded', 'dispute.opened') then
    v_refundable := v_intent.amount - v_intent.refunded_amount;
    if v_intent.status not in ('succeeded', 'refunded') then
      v_outcome := 'ignored:not_captured';
    elsif p_amount is null or p_amount <= 0 or p_amount > v_refundable then
      v_outcome := 'rejected:amount_mismatch';
    else
      -- The money has already left at the provider. Take back what the user
      -- still has unreserved; anything already spent is the platform's loss.
      v_cash := private.wallet_account(v_intent.user_id, 'user_cash');
      v_clearing := private.wallet_account(null, 'platform_clearing');
      v_loss := private.wallet_account(null, 'platform_loss');
      select available into v_available from public.wallet_accounts where id = v_cash for update;
      v_from_user := least(p_amount, greatest(v_available, 0));
      v_entries := jsonb_build_array(
        jsonb_build_object('account_id', v_clearing, 'amount', p_amount),
        jsonb_build_object('account_id', v_cash, 'amount', -v_from_user),
        jsonb_build_object('account_id', v_loss, 'amount', -(p_amount - v_from_user)));
      perform private.post_transaction(
        case when p_event_type = 'dispute.opened' then 'chargeback' else 'topup_refund' end::public.wallet_transaction_type,
        v_key, v_entries, null, v_intent.id::text,
        case when p_event_type = 'dispute.opened' then 'Chargeback' else 'Top-up refund' end,
        jsonb_build_object('shortfall', p_amount - v_from_user));

      update public.payment_intents
      set refunded_amount = refunded_amount + p_amount,
          status = case when p_event_type = 'dispute.opened' then 'disputed' else 'refunded' end::public.payment_intent_status
      where id = v_intent.id;

      if p_event_type = 'dispute.opened' then
        -- A chargeback is treated as possible fraud until a person has looked at it.
        update public.wallet_accounts set is_frozen = true where owner_id = v_intent.user_id;
        update public.profiles
        set status = 'suspended', status_reason = 'Payment dispute under review', status_changed_at = now()
        where id = v_intent.user_id and status = 'active';
        perform private.audit('payment.chargeback', 'payment_intents', v_intent.id::text, null,
          jsonb_build_object('amount', p_amount, 'shortfall', p_amount - v_from_user, 'user_id', v_intent.user_id),
          'Chargeback reported by payment provider');
      end if;
      v_outcome := 'applied';
    end if;
  else
    v_outcome := 'ignored:unhandled_event_type';
  end if;

  insert into public.payment_events (provider, event_id, event_type, payment_intent_id, outcome, payload)
  values (p_provider, p_event_id, p_event_type, v_intent.id, v_outcome, coalesce(p_payload, '{}'::jsonb))
  on conflict (provider, event_id) do nothing;
  if not found then
    -- Lost a race on an event with no intent to lock: the other delivery recorded it.
    return 'duplicate';
  end if;
  return v_outcome;
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.payment_intents enable row level security;
alter table public.payment_events enable row level security;
alter table public.payment_methods enable row level security;

create policy payment_intents_select_own on public.payment_intents
  for select to authenticated using (user_id = (select auth.uid()));
create policy payment_intents_select_staff on public.payment_intents
  for select to authenticated using (private.has_permission((select auth.uid()), 'payments.read'));

create policy payment_events_select_staff on public.payment_events
  for select to authenticated using (private.has_permission((select auth.uid()), 'payments.read'));

create policy payment_methods_select_own on public.payment_methods
  for select to authenticated using (user_id = (select auth.uid()));
create policy payment_methods_delete_own on public.payment_methods
  for delete to authenticated using (user_id = (select auth.uid()));

grant select on public.payment_intents, public.payment_events, public.payment_methods to authenticated;
grant delete on public.payment_methods to authenticated;
