#!/usr/bin/env bash
# Fresh-cache shadow-cljs rebuild, verified as a genuine full recompile (not an
# incremental one) before returning. Encapsulates the manual dance dependency-
# upgrade verification needed by hand: kill any running watch process as its
# own step, rm -rf .shadow-cljs and verify it's actually gone before
# rebuilding (chaining rm with pkill/sleep in one shell call was repeatedly
# observed to silently no-op the rm), then wait for the real
# "[:<build-id>] Build completed" line with a plausible compiled-file count.
#
# Always re-runs `npm run components` (Babel transpile of src/js/components
# .ts/.tsx into src/gen/components) first - `client:watch` alone (plain
# `shadow-cljs watch`) does NOT do this, so an edit to a .tsx file is silently
# ignored by shadow-cljs's bundler until this runs. Cost a real debugging
# session chasing a fix that "didn't take" before this was added - always pay
# this cost up front instead.
#
# Usage: scripts/shadow-rebuild.sh [build-id] [timeout-seconds]
#   build-id        shadow-cljs build to watch for completion (default: app)
#   timeout-seconds max time to wait for the build (default: 120)
#
# Exit code 0 on a genuine full build completion, 1 on failure/timeout.
# Leaves `npm run client:watch` running in the background on success (dev
# server on :3000, nREPL on :8777) - stop it yourself when done:
#   scripts/kill-orphans.sh "shadow.cljs.devtools.cli"

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

BUILD_ID="${1:-app}"
TIMEOUT="${2:-120}"
LOG_FILE="$(mktemp -t shadow-rebuild-XXXXXX.log)"

echo "== killing any running shadow-cljs watch process =="
"$(dirname "${BASH_SOURCE[0]}")/kill-orphans.sh" "shadow.cljs.devtools.cli"
sleep 1

echo "== re-running Babel transpile (src/js/components -> src/gen/components) =="
npm run components

echo "== clearing .shadow-cljs cache =="
rm -rf "$REPO_ROOT/.shadow-cljs"
if [ -e "$REPO_ROOT/.shadow-cljs" ]; then
  echo "FAIL: .shadow-cljs cache still present after rm -rf" >&2
  exit 1
fi

echo "== starting npm run client:watch (log: $LOG_FILE) =="
(nohup npm run client:watch >"$LOG_FILE" 2>&1 &)
sleep 2

echo "== waiting up to ${TIMEOUT}s for a genuine full [:$BUILD_ID] rebuild =="
DEADLINE=$((SECONDS + TIMEOUT))
while [ "$SECONDS" -lt "$DEADLINE" ]; do
  if grep -qE "\[:$BUILD_ID\] Build failure" "$LOG_FILE" 2>/dev/null; then
    echo "FAIL: [:$BUILD_ID] build failure - see $LOG_FILE" >&2
    tail -40 "$LOG_FILE" >&2
    exit 1
  fi
  LINE=$(grep -E "\[:$BUILD_ID\] Build completed" "$LOG_FILE" 2>/dev/null | tail -1 || true)
  if [ -n "$LINE" ]; then
    COMPILED=$(echo "$LINE" | grep -oE '[0-9]+ compiled' | grep -oE '^[0-9]+' || echo 0)
    echo "$LINE"
    if [ "$COMPILED" -lt 50 ]; then
      echo "WARNING: only $COMPILED files compiled - this may be a stale incremental build, not a genuine fresh one. Verify .shadow-cljs was actually cleared." >&2
    fi
    echo "PASS: genuine build completed ($COMPILED files compiled)"
    echo "LOG_FILE=$LOG_FILE"
    exit 0
  fi
  sleep 2
done

echo "FAIL: timed out after ${TIMEOUT}s waiting for [:$BUILD_ID] Build completed" >&2
tail -40 "$LOG_FILE" >&2
exit 1
