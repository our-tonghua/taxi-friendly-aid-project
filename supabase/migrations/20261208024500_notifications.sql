-- Notifications: the in-app inbox and the push outbox in one table.
--
-- A notification stores a machine-readable type and a data payload, not
-- display text. The app renders the message from its own string resources, so
-- notifications are localized on the device. Realtime delivers new rows to a
-- foregrounded app; the send-push edge function drains pending rows to FCM for
-- a backgrounded one.

create type public.push_status as enum ('pending', 'sent', 'failed', 'skipped');

create table public.notifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles (id) on delete cascade,
  type text not null check (type ~ '^[a-z_]+(\.[a-z_]+)+$'),
  data jsonb not null default '{}'::jsonb check (jsonb_typeof(data) = 'object'),
  read_at timestamptz,
  push_status public.push_status not null default 'pending',
  push_attempts smallint not null default 0,
  created_at timestamptz not null default now()
);
create index notifications_user_idx on public.notifications (user_id, created_at desc);
create index notifications_push_queue_idx on public.notifications (created_at) where push_status = 'pending';

create table public.device_tokens (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles (id) on delete cascade,
  token text not null unique check (char_length(token) between 20 and 4096),
  platform text not null default 'android' check (platform in ('android')),
  created_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now()
);
create index device_tokens_user_idx on public.device_tokens (user_id);

create function private.notify(p_user_id uuid, p_type text, p_data jsonb default '{}'::jsonb)
returns void
language sql
security definer
set search_path = ''
as $$
  insert into public.notifications (user_id, type, data) values (p_user_id, p_type, coalesce(p_data, '{}'::jsonb))
$$;

-- ── Client functions ────────────────────────────────────────────────────────
-- A device belongs to whoever is signed in on it now, so a token moves with
-- the session: registering it for one account removes it from any other.
create function public.register_device_token(p_token text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := private.require_active_user();
begin
  insert into public.device_tokens (user_id, token)
  values (v_uid, p_token)
  on conflict (token) do update set user_id = excluded.user_id, last_seen_at = now();
end
$$;

-- Called on sign-out so the previous user stops receiving pushes on this device.
create function public.unregister_device_token(p_token text)
returns void
language sql
security definer
set search_path = ''
as $$
  delete from public.device_tokens where token = p_token and user_id = private.uid()
$$;

-- ── Service functions (send-push edge function) ─────────────────────────────
-- Claims a batch with SKIP LOCKED so concurrent invocations never send the
-- same notification twice. Rows without a registered device are closed as
-- `skipped` instead of being retried forever.
create function public.service_claim_pending_pushes(p_limit integer default 100)
returns table (notification_id uuid, user_id uuid, type text, data jsonb, tokens text[])
language plpgsql
security definer
set search_path = ''
as $$
begin
  return query
  with claimed as (
    select n.id
    from public.notifications n
    where n.push_status = 'pending'
    order by n.created_at
    limit least(greatest(p_limit, 1), 500)
    for update skip locked
  ),
  updated as (
    update public.notifications n
    set push_attempts = n.push_attempts + 1,
        push_status = case
          when exists (select 1 from public.device_tokens d where d.user_id = n.user_id) then n.push_status
          else 'skipped'::public.push_status
        end
    from claimed c
    where n.id = c.id
    returning n.id, n.user_id, n.type, n.data, n.push_status
  )
  select u.id, u.user_id, u.type, u.data,
         array(select d.token from public.device_tokens d where d.user_id = u.user_id)
  from updated u
  where u.push_status = 'pending';
end
$$;

-- Records the outcome. Tokens that FCM reports as unregistered are removed.
create function public.service_complete_push(
  p_notification_id uuid,
  p_delivered boolean,
  p_invalid_tokens text[] default '{}'
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_max_attempts constant smallint := 5;
begin
  delete from public.device_tokens where token = any (coalesce(p_invalid_tokens, '{}'));

  update public.notifications
  set push_status = case
        when p_delivered then 'sent'::public.push_status
        when push_attempts >= v_max_attempts then 'failed'::public.push_status
        else 'pending'::public.push_status
      end
  where id = p_notification_id and push_status = 'pending';
end
$$;

-- ── Row-level security and privileges ───────────────────────────────────────
alter table public.notifications enable row level security;
alter table public.device_tokens enable row level security;

create policy notifications_select_own on public.notifications
  for select to authenticated
  using (user_id = (select auth.uid()));

create policy notifications_mark_read_own on public.notifications
  for update to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

grant select on public.notifications to authenticated;
grant update (read_at) on public.notifications to authenticated;

grant execute on function
  public.register_device_token(text),
  public.unregister_device_token(text)
to authenticated;

alter publication supabase_realtime add table public.notifications;
