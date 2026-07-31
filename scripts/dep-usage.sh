#!/usr/bin/env bash
# Reports where a dependency/namespace is actually used, split by JVM-only
# (src/clj) vs browser-reachable (src/cljs, src/cljc). Answers the decision
# tree's "where is this required from" question in one command instead of a
# manual grep-and-squint across three directories.
#
# Usage: scripts/dep-usage.sh <search-string>
#   search-string  a namespace prefix, alias, or substring to grep for
#                  (e.g. "datascript", "posh", "async-flow-fx")

set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

TERM="${1:-}"
if [ -z "$TERM" ]; then
  echo "usage: $0 <search-string>" >&2
  exit 2
fi

echo "== JVM-only (src/clj) =="
grep -rl "$TERM" src/clj 2>/dev/null || echo "  (none)"

echo
echo "== Browser-reachable (src/cljs) =="
grep -rl "$TERM" src/cljs 2>/dev/null || echo "  (none)"

echo
echo "== Shared / reachable from both (src/cljc) =="
grep -rl "$TERM" src/cljc 2>/dev/null || echo "  (none)"

echo
CLJS_HITS=$(grep -rl "$TERM" src/cljs src/cljc 2>/dev/null | wc -l | tr -d ' ')
if [ "$CLJS_HITS" -gt 0 ]; then
  echo "=> Browser-reachable: use scripts/shadow-rebuild.sh + scripts/playwright-boot-check.mjs, not just the backend suite."
else
  echo "=> JVM-only: scripts/verify-backend.sh should be sufficient."
fi
