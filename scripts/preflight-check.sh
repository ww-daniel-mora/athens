#!/usr/bin/env bash
# Resource-starvation guard for test runs. This is a shared, heavily-loaded
# machine (k3s, Prometheus, Home Assistant, Jellyfin, Plex, other services,
# multiple concurrent dev sessions) - concurrent headless-Chromium + JVM test
# processes were observed to cause spurious e2e/boot-check timeouts purely
# from memory/swap pressure, not real regressions (confirmed by the same
# tests passing 100% reliably in isolation immediately after). Run this
# before any test cycle (especially e2e/browser tests) to avoid burning a
# cycle on starvation-flakiness instead of a real signal.
#
# Usage: scripts/preflight-check.sh
# Exit code 0 always (advisory) - prints warnings, doesn't block.

set -uo pipefail

echo "== killing stale/orphaned test processes =="
KILLED=0
for pattern in "shadow.cljs.devtools.cli" "playwright" "chromium.*--headless" "Xvfb"; do
  PIDS=$(pgrep -f "$pattern" 2>/dev/null || true)
  if [ -n "$PIDS" ]; then
    echo "  killing '$pattern': $PIDS"
    kill -9 $PIDS 2>/dev/null || true
    KILLED=1
  fi
done
[ "$KILLED" -eq 0 ] && echo "  (none found)"
# A killed/interrupted xvfb-run leaves /tmp/.X99-lock behind, which then
# makes the NEXT xvfb-run fail with "Xvfb failed to start" - not obviously
# connected to the real cause unless you already know to look for this.
if [ -e /tmp/.X99-lock ]; then
  echo "  removing stale /tmp/.X99-lock (orphaned Xvfb display lock)"
  rm -f /tmp/.X99-lock
fi
sleep 1

echo "== orphaned isolated backends (scripts/isolated-backend.sh-tracked) =="
for pidfile in /tmp/athens-isolated-backend-*.pid; do
  [ -f "$pidfile" ] || continue
  PID=$(cat "$pidfile")
  if ! kill -0 "$PID" 2>/dev/null; then
    echo "  removing stale pidfile: $pidfile (pid $PID no longer running)"
    rm -f "$pidfile"
  else
    PORT=$(basename "$pidfile" | sed -E 's/athens-isolated-backend-([0-9]+)\.pid/\1/')
    echo "  still running: port $PORT (pid $PID) - leaving it, stop explicitly with scripts/isolated-backend.sh stop $PORT if unwanted"
  fi
done

echo "== memory check =="
free -h
AVAIL_MB=$(free -m | awk '/^Mem:/{print $7}')
SWAP_FREE_MB=$(free -m | awk '/^Swap:/{print $4}')
if [ "$AVAIL_MB" -lt 2048 ]; then
  echo "WARNING: only ${AVAIL_MB}MB available memory - test runs (especially"
  echo "  multi-worker Playwright + a JVM backend) are likely to see spurious"
  echo "  timeouts here, not real regressions. Consider closing other work on"
  echo "  this machine, or treat a lone e2e failure as suspect until it"
  echo "  reproduces in isolation (see the Dependency upgrade methodology in"
  echo "  MODERNIZATION_PLAN.md)."
fi
if [ "$SWAP_FREE_MB" -lt 100 ]; then
  echo "WARNING: swap nearly exhausted (${SWAP_FREE_MB}MB free) - same caveat as above, more severe."
fi

echo "PASS: preflight complete"
