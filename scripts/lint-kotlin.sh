#!/usr/bin/env bash
# Checks Kotlin style with ktlint, using the rules in .editorconfig.
# Uses `ktlint` from PATH when present; otherwise runs a pinned ktlint through npx.
#
#   scripts/lint-kotlin.sh           check
#   scripts/lint-kotlin.sh --format  fix what can be fixed automatically
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
if command -v ktlint >/dev/null 2>&1; then
  runner=(ktlint)
else
  # @naturalcycles/ktlint 1.16.1 bundles ktlint 1.8.0 and needs only Node and a JRE.
  runner=(npx --yes @naturalcycles/ktlint@1.16.1)
fi
exec "${runner[@]}" "$@" "android/**/*.kt" "android/**/*.kts" "!android/**/build/**"
