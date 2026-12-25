#!/usr/bin/env bash
# Kills processes left behind by a dead test run or build of this checkout.
#
# Left behind means that what started it is gone: its parent is init or the
# user's service manager. Anything that still has its parent belongs to a run
# in progress, here or in another worktree, and is not touched. Killing by name
# alone once ended a build in mid-compile, which then reported success, and the
# tests after it ran against the old bundle.
#
# Usage: scripts/kill-orphans.sh PATTERN...   (patterns are for pgrep -f)
set -uo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)

is_orphan() {
  local parent
  parent=$(ps -o ppid= -p "$1" 2>/dev/null | tr -d ' ')
  [ -n "$parent" ] || return 1
  [ "$parent" = 1 ] || [ "$(ps -o comm= -p "$parent" 2>/dev/null)" = systemd ]
}

kill_tree() {
  local child
  for child in $(pgrep -P "$1" 2>/dev/null); do kill_tree "$child"; done
  kill -9 "$1" 2>/dev/null || true
}

found=0
for pattern in "$@"; do
  for pid in $(pgrep -u "$(id -u)" -f -- "$pattern" 2>/dev/null); do
    [ "$pid" = $$ ] && continue
    [ "$(readlink "/proc/$pid/cwd" 2>/dev/null)" = "$ROOT" ] || continue
    is_orphan "$pid" || continue
    echo "  killing orphan $pid ($pattern)"
    kill_tree "$pid"
    found=1
  done
done
[ "$found" -eq 0 ] && echo "  (none found)"
exit 0
