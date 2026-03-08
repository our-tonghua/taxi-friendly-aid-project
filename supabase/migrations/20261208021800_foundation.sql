-- Foundation: extensions, the private schema, default privileges, shared
-- helper functions and the settings store. Everything later builds on this.

create extension if not exists postgis with schema extensions;

-- ── Private schema ──────────────────────────────────────────────────────────
-- Internal functions and settings live here. PostgREST does not expose this
-- schema, so nothing in it is callable over the API. `authenticated` needs
-- USAGE only so that RLS policies can call the permission predicates.
create schema if not exists private;
revoke all on schema private from public;
grant usage on schema private to authenticated, service_role;

-- ── Default privileges: deny by default ─────────────────────────────────────
-- Supabase grants new tables and functions in `public` to anon and
-- authenticated automatically. This project grants access explicitly instead,
-- so a new object is never reachable from a client by accident.
alter default privileges revoke execute on functions from public;
alter default privileges in schema public revoke all on tables from anon, authenticated;
alter default privileges in schema public revoke all on functions from anon, authenticated;
alter default privileges in schema public revoke all on sequences from anon, authenticated;
alter default privileges in schema public grant all on tables to service_role;
alter default privileges in schema public grant execute on functions to service_role;
alter default privileges in schema public grant all on sequences to service_role;

-- ── Error helpers ───────────────────────────────────────────────────────────
-- Business-rule failures use SQLSTATE P0001 with a stable snake_case message
-- that clients switch on. Authorization failures use 42501.
create function private.fail(p_code text, p_detail text default null)
returns void
language plpgsql
set search_path = ''
as $$
begin
  raise exception '%', p_code using errcode = 'P0001', detail = coalesce(p_detail, '');
end
$$;

create function private.deny(p_detail text default null)
returns void
language plpgsql
set search_path = ''
as $$
begin
  raise exception 'permission_denied' using errcode = '42501', detail = coalesce(p_detail, '');
end
$$;

-- ── Trigger helpers ─────────────────────────────────────────────────────────
create function private.set_updated_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  new.updated_at := now();
  return new;
end
$$;

-- Attached to append-only tables (ledger, events, audit) for UPDATE, DELETE
-- and TRUNCATE. Corrections are made by appending, never by rewriting.
create function private.reject_mutation()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  raise exception 'immutable_record' using
    errcode = 'P0001',
    detail = format('%s on %I.%I is not allowed', tg_op, tg_table_schema, tg_table_name);
end
$$;

-- ── Settings ────────────────────────────────────────────────────────────────
-- Tunable platform parameters. Each migration seeds the settings its feature
-- needs. Changes go through an audited admin function (see the audit migration).
create table private.settings (
  key text primary key check (key ~ '^[a-z]+(\.[a-z_]+)+$'),
  value jsonb not null,
  description text not null,
  updated_at timestamptz not null default now(),
  updated_by uuid
);

create function private.setting(p_key text)
returns jsonb
language plpgsql
stable
set search_path = ''
as $$
declare
  v_value jsonb;
begin
  select value into v_value from private.settings where key = p_key;
  if v_value is null then
    raise exception 'missing_setting' using errcode = 'P0002', detail = p_key;
  end if;
  return v_value;
end
$$;

create function private.setting_int(p_key text)
returns integer
language sql
stable
set search_path = ''
as $$ select (private.setting(p_key) #>> '{}')::integer $$;

create function private.setting_numeric(p_key text)
returns numeric
language sql
stable
set search_path = ''
as $$ select (private.setting(p_key) #>> '{}')::numeric $$;

create function private.setting_text(p_key text)
returns text
language sql
stable
set search_path = ''
as $$ select private.setting(p_key) #>> '{}' $$;

insert into private.settings (key, value, description) values
  ('platform.currency', '"USD"', 'ISO 4217 currency for all fares and wallets in this deployment.'),
  ('platform.timezone', '"UTC"', 'IANA time zone used for time-of-day pricing and daily reward streaks.');
