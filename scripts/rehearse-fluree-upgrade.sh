#!/usr/bin/env bash
# Replay an Athens EDN event export into a disposable Fluree 2.0.3 ledger and
# prove that exporting it again yields the identical ordered event stream.
# This never uses docker-compose or the repository's athens-data directory.

set -euo pipefail

if [[ "$#" -ne 1 || ! -f "$1" ]]; then
  echo "Usage: $0 /absolute/path/to/events.edn" >&2
  exit 2
fi

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SOURCE_EXPORT="$(realpath "$1")"
CONTAINER_NAME="athens-fluree-rehearsal-$$"
DATA_DIR="$(mktemp -d)"
REPLAY_EXPORT="$DATA_DIR/replayed-events.edn"
FLUREE_PORT="${FLUREE_REHEARSAL_PORT:-18091}"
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

FLUREE_ADDRESS="http://127.0.0.1:${FLUREE_PORT}"

clojure -J-Dlogback.configurationFile="$REPO_ROOT/src/clj/logback.xml" -M:athens-cli \
  --fluree-address "$FLUREE_ADDRESS" \
  --filename "$SOURCE_EXPORT" \
  load

clojure -J-Dlogback.configurationFile="$REPO_ROOT/src/clj/logback.xml" -M:athens-cli \
  --fluree-address "$FLUREE_ADDRESS" \
  --filename "$REPLAY_EXPORT" \
  save

SOURCE_EXPORT="$SOURCE_EXPORT" REPLAY_EXPORT="$REPLAY_EXPORT" \
  clojure -M -e '
    (require (quote clojure.edn))
    (let [source-file (System/getenv "SOURCE_EXPORT")
          replay-file (System/getenv "REPLAY_EXPORT")
          source      (clojure.edn/read-string (slurp source-file))
          replay      (clojure.edn/read-string (slurp replay-file))
          summary     (fn [events]
                        {:count    (count events)
                         :first-id (ffirst events)
                         :last-id  (first (last events))})]
      (prn {:source (summary source) :replay (summary replay)})
      (when-not (= source replay)
        (binding [*out* *err*]
          (println "Replay mismatch: ordered EDN event streams differ."))
        (System/exit 1)))'

sha256sum "$SOURCE_EXPORT" "$REPLAY_EXPORT"
echo "Fluree 2.0.3 replay preserved the complete ordered event stream."
