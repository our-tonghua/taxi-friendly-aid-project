#!/usr/bin/env bash
# Throwaway local PostgreSQL for backend development and tests.
#
# Starts a private cluster (never touches an existing PostgreSQL install), loads
# the Supabase shim, applies every migration from scratch and runs the tests.
# Requires PostgreSQL 15+ with PostGIS and Node.js 22+. No Docker needed.
#
#   scripts/db-local.sh up      start the cluster
#   scripts/db-local.sh reset   recreate the database: shim + all migrations
#   scripts/db-local.sh test    reset, then run supabase/tests (extra args go to node --test)
#   scripts/db-local.sh psql    open a shell on the test database
#   scripts/db-local.sh url     print the connection string
#   scripts/db-local.sh down    stop the cluster
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PORT="${TFA_PG_PORT:-54329}"
DB="${TFA_PG_DB:-tfa_test}"
DATA_DIR="${TFA_PG_DATA:-${TMPDIR:-/tmp}/tfa-pg-${PORT}}"
URL="postgresql://postgres@127.0.0.1:${PORT}/${DB}"

find_bindir() {
  if command -v pg_ctl >/dev/null 2>&1; then dirname "$(command -v pg_ctl)"; return; fi
  if command -v pg_config >/dev/null 2>&1 && [ -x "$(pg_config --bindir)/pg_ctl" ]; then
    pg_config --bindir; return
  fi
  local candidate
  candidate="$(ls -d /usr/lib/postgresql/*/bin 2>/dev/null | sort -V | tail -1 || true)"
  if [ -n "$candidate" ]; then echo "$candidate"; return; fi
  echo "PostgreSQL server binaries not found (need initdb, pg_ctl)." >&2; exit 1
}
BIN="$(find_bindir)"

# PostgreSQL refuses to run as root; fall back to the `postgres` OS user there.
as_pg() {
  if [ "$(id -u)" -eq 0 ]; then runuser -u postgres -- "$@"; else "$@"; fi
}

q() { "$BIN/psql" -X -q -v ON_ERROR_STOP=1 "$@"; }

is_up() { "$BIN/pg_isready" -q -h 127.0.0.1 -p "$PORT"; }

cmd_up() {
  if is_up; then return; fi
  if [ ! -f "$DATA_DIR/PG_VERSION" ]; then
    mkdir -p "$DATA_DIR"
    if [ "$(id -u)" -eq 0 ]; then chown postgres "$DATA_DIR"; fi
    as_pg "$BIN/initdb" -D "$DATA_DIR" -U postgres --auth=trust -E UTF8 --locale=C >/dev/null
  fi
  as_pg "$BIN/pg_ctl" -D "$DATA_DIR" -w -l "$DATA_DIR/server.log" \
    -o "-p $PORT -c listen_addresses=127.0.0.1 -c unix_socket_directories='' -c max_connections=200 -c wal_level=logical -c fsync=off" \
    start >/dev/null
  echo "PostgreSQL started on 127.0.0.1:${PORT} (data: ${DATA_DIR})"
}

cmd_down() {
  if [ -f "$DATA_DIR/postmaster.pid" ]; then as_pg "$BIN/pg_ctl" -D "$DATA_DIR" -m fast -w stop >/dev/null; fi
  echo "PostgreSQL stopped"
}

cmd_reset() {
  cmd_up
  local admin="postgresql://postgres@127.0.0.1:${PORT}/postgres"
  q "$admin" -c "drop database if exists ${DB} with (force)" -c "create database ${DB}"
  q "$URL" -f "$ROOT/supabase/tests/shim/supabase-shim.sql"
  local count=0
  for file in "$ROOT"/supabase/migrations/*.sql; do
    [ -e "$file" ] || continue
    q "$URL" --single-transaction -f "$file" || { echo "Migration failed: $(basename "$file")" >&2; exit 1; }
    count=$((count + 1))
  done
  echo "Database ${DB} rebuilt: shim + ${count} migration(s)"
}

cmd_test() {
  cmd_reset
  cd "$ROOT/supabase/tests"
  if [ ! -d node_modules ]; then npm ci --no-audit --no-fund >/dev/null; fi
  DATABASE_URL="$URL" node --test --test-concurrency=1 "$@"
}

case "${1:-}" in
  up) cmd_up ;;
  down) cmd_down ;;
  reset) cmd_reset ;;
  test) shift; cmd_test "$@" ;;
  psql) cmd_up; shift; exec "$BIN/psql" -X "$URL" "$@" ;;
  url) echo "$URL" ;;
  *) sed -n '2,13p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 1 ;;
esac
