#!/usr/bin/env bash
# Run Fluree integration tests against a disposable, exact 2.0.3 server.
# This never uses docker-compose or the repository's athens-data directory.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CONTAINER_NAME="athens-fluree-verification-$$"
DATA_DIR="$(mktemp -d)"
FLUREE_PORT="${FLUREE_TEST_PORT:-18090}"
FLUREE_IMAGE="fluree/ledger:2.0.3@sha256:c066eecae7200a83bcf960a1705476f10050b8dedd43cd806488e4d518e4d3b3"
JAVA17_HOME="${JAVA17_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"

cleanup() {
  docker stop "$CONTAINER_NAME" >/dev/null 2>&1 || true
  docker rm "$CONTAINER_NAME" >/dev/null 2>&1 || true
  case "$DATA_DIR" in
    /tmp/tmp.*) find "$DATA_DIR" -depth -delete ;;
  esac
}
trap cleanup EXIT

cd "$REPO_ROOT"

docker run -d \
  --name "$CONTAINER_NAME" \
  -p "127.0.0.1:${FLUREE_PORT}:8090" \
  -v "$DATA_DIR:/var/lib/fluree" \
  "$FLUREE_IMAGE" >/dev/null

for attempt in $(seq 1 60); do
  if curl -fsS "http://127.0.0.1:${FLUREE_PORT}/fdb/health" >/dev/null 2>&1; then
    break
  fi
  if [[ "$attempt" -eq 60 ]]; then
    docker logs "$CONTAINER_NAME"
    exit 1
  fi
  sleep 1
done

if [[ -x "$JAVA17_HOME/bin/java" ]]; then
  export JAVA_HOME="$JAVA17_HOME"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

export FLUREE_TEST_ADDRESS="http://127.0.0.1:${FLUREE_PORT}"

# Fluree's async HTTP client leaves non-daemon Netty workers alive after its
# connection closes (fluree/db#163). Exit explicitly after the test API returns
# so a successful integration suite is not reported as a timeout.
clojure -J-Dlogback.configurationFile="$REPO_ROOT/src/clj/logback.xml" -M:test -e '
  (require (quote [cognitect.test-runner.api :as test-api]))
  (try
    (test-api/test {:dirs ["test"] :includes [:fluree]})
    (System/exit 0)
    (catch Throwable t
      (.printStackTrace t)
      (System/exit 1)))'
