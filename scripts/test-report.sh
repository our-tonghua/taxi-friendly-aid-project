#!/usr/bin/env bash
# Runs the backend suite with a readable reporter and prints only the summary
# and any failures. Use `scripts/db-local.sh test` for the full TAP output.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
"$ROOT/scripts/db-local.sh" reset
cd "$ROOT/supabase/tests"
[ -d node_modules ] || npm ci --no-audit --no-fund >/dev/null
out="$(DATABASE_URL="$("$ROOT/scripts/db-local.sh" url)" node --test --test-concurrency=1 --test-reporter=spec "$@" 2>&1)"; status=$?
if [ $status -ne 0 ]; then echo "$out" | sed -n '/failing tests:/,$p'; fi
echo "$out" | grep -E '^ℹ (tests|suites|pass|fail|skipped|duration_ms)'
exit $status
