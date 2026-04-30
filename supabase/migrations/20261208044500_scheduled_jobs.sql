-- Scheduled jobs.
--
-- Dispatch needs a heartbeat: offers time out, searches expire and silent
-- drivers are unassigned even when no client calls in. pg_cron provides it on
-- Supabase. Where pg_cron is not installed (the local test harness) this
-- migration does nothing and the tests call the same functions directly.

do $$
begin
  if not exists (select 1 from pg_available_extensions where name = 'pg_cron') then
    raise notice 'pg_cron is not available: dispatch_tick and reward expiry are not scheduled';
    return;
  end if;

  execute 'create extension if not exists pg_cron';

  -- Sub-minute schedules need pg_cron 1.5 or newer.
  perform cron.schedule('tfa-dispatch-tick', '10 seconds', 'select private.dispatch_tick()');
  perform cron.schedule('tfa-reward-expiry', '17 * * * *', 'select private.expire_reward_grants()');
end
$$;
