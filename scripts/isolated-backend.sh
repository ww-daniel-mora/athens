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
    # If something else already owns this port, don't just poll it (that
    # reports a false PASS for a process we didn't start). If it's another
    # Athens backend process, it's fair game for this script to reclaim -
    # stop it gracefully first, then take the port. Anything else, leave
    # alone and fail.
    EXISTING_PID=$(lsof -ti ":$PORT" 2>/dev/null || true)
    if [ -n "$EXISTING_PID" ]; then
      EXISTING_CMD=$(ps -p "$EXISTING_PID" -o cmd= 2>/dev/null || true)
      case "$EXISTING_CMD" in
        *athens.self-hosted.core*)
          echo "port $PORT is held by another Athens process (pid $EXISTING_PID) - stopping it gracefully"
          kill "$EXISTING_PID" 2>/dev/null || true
          for i in $(seq 1 10); do
            kill -0 "$EXISTING_PID" 2>/dev/null || break
            sleep 1
          done
          if kill -0 "$EXISTING_PID" 2>/dev/null; then
            echo "pid $EXISTING_PID did not exit after SIGTERM, sending SIGKILL"
            kill -9 "$EXISTING_PID" 2>/dev/null || true
            sleep 1
          fi
          ;;
        *)
          echo "FAIL: port $PORT is already in use by pid $EXISTING_PID, which is not an Athens process ($EXISTING_CMD) - pick a different port" >&2
          exit 1
          ;;
      esac
    fi
    # Derive a private nrepl port from PORT so this never collides with
    # dev/clj/config.edn's default (8877), which any other concurrently
    # running `:athens`-alias process (e.g. a developer's own instance) is
    # very likely already bound to.
    NREPL_PORT=$((PORT + 5000))
    # Pinned (not the random per-process default) so playwright-boot-check.mjs
    # and behavior/run-differential.mjs, which share this fixed value in
    # their own bootstrap credentials, can complete /auth/bootstrap without
    # scraping it out of this process's own log file.
    ATHENS_DEBUG=true \
      CONFIG_EDN="{:http {:port $PORT} :nrepl {:port $NREPL_PORT} :in-memory? true :bootstrap-token \"e2e-test-bootstrap-token-not-for-real-use\"}" \
      nohup clojure -M:athens >"$LOG_FILE" 2>&1 &
    PID=$!
    echo "$PID" >"$PID_FILE"
    disown
    echo "starting on port $PORT (pid $PID, nrepl $NREPL_PORT, log: $LOG_FILE)"
    for i in $(seq 1 30); do
      if ! kill -0 "$PID" 2>/dev/null; then
        echo "FAIL: process died before becoming healthy - see $LOG_FILE" >&2
        tail -20 "$LOG_FILE" >&2
        rm -f "$PID_FILE"
        exit 1
      fi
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
