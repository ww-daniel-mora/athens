#!/usr/bin/env bash
# Start/stop/check a disposable, in-memory Athens backend for isolated
# verification - never touches the live athens-data/ volume, Fluree, or the
# production :3010 instance. Use this instead of hand-tracking pids via
# `ps aux`/`lsof` each time.
#
# Usage:
#   scripts/isolated-backend.sh start  [port=3013]
#   scripts/isolated-backend.sh stop   [port=3013]
#   scripts/isolated-backend.sh status [port=3013]

set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

ACTION="${1:-}"
PORT="${2:-3013}"
PID_FILE="/tmp/athens-isolated-backend-${PORT}.pid"
LOG_FILE="/tmp/athens-isolated-backend-${PORT}.log"

case "$ACTION" in
  start)
    if [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
      echo "already running on port $PORT (pid $(cat "$PID_FILE"))"
      exit 0
    fi
    CONFIG_EDN="{:http {:port $PORT} :in-memory? true}" \
      nohup clojure -M:athens >"$LOG_FILE" 2>&1 &
    echo $! >"$PID_FILE"
    disown
    echo "starting on port $PORT (pid $(cat "$PID_FILE"), log: $LOG_FILE)"
    for i in $(seq 1 30); do
      CODE=$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$PORT/health-check" 2>/dev/null || echo 000)
      if [ "$CODE" = "200" ]; then
        echo "PASS: healthy after ~$((i * 2))s"
        exit 0
      fi
      sleep 2
    done
    echo "FAIL: did not become healthy within 60s - see $LOG_FILE" >&2
    exit 1
    ;;
  stop)
    if [ -f "$PID_FILE" ]; then
      kill -9 "$(cat "$PID_FILE")" 2>/dev/null || true
      rm -f "$PID_FILE"
      echo "stopped port $PORT"
    else
      PID=$(lsof -ti ":$PORT" 2>/dev/null || true)
      if [ -n "$PID" ]; then
        kill -9 "$PID"
        echo "stopped pid $PID on port $PORT (no pid file, found by port)"
      else
        echo "nothing running on port $PORT"
      fi
    fi
    ;;
  status)
    if [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
      echo "running (pid $(cat "$PID_FILE")): $(curl -s "http://localhost:$PORT/health-check" 2>/dev/null || echo 'no response')"
    else
      echo "not running"
    fi
    ;;
  *)
    echo "usage: $0 {start|stop|status} [port=3013]" >&2
    exit 2
    ;;
esac
