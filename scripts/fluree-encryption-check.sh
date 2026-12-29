#!/usr/bin/env bash
# Checks helm/athens/files/fluree-start.sh with a real Fluree in Docker: that it encrypts
# a graph that is there, loses nothing, and refuses a key that does not fit.
#
# Usage: scripts/fluree-encryption-check.sh

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
IMAGE="$(scripts/fluree.sh --image)"
WORK="$(mktemp -d)"
NAME="athens-encryption-check-$$"
PORT=18090
KEY="$(openssl rand -base64 32)"

cleanup() {
  docker rm --force "$NAME" > /dev/null 2>&1 || true
  docker volume rm "$NAME" > /dev/null 2>&1 || true
  rm -rf "$WORK"
}
trap cleanup EXIT

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

openssl rand -hex 32 | tr -d '\n' > "$WORK/private-key"
chmod 755 "$WORK"
chmod 644 "$WORK/private-key"
docker volume create "$NAME" > /dev/null
docker run --rm --user 0 --volume "$NAME:/data" --entrypoint chown "$IMAGE" 1000:1000 /data

# start_script KEY MODE [options of docker run]
start_script() {
  local key="$1" mode="$2"
  shift 2
  # Not replaced but written over: the container has this very file.
  printf '%s\n' "$key" > "$WORK/key"
  docker run "$@" --name "$NAME" --user 1000:1000 --read-only --tmpfs /tmp:uid=1000,gid=1000 \
    --env FLUREE_ENCRYPTION_KEY_FILE="${key:+/var/run/secrets/encryption/key}" --env FLUREE_INDEXING_ENABLED=true --publish "127.0.0.1:$PORT:8090" \
    --volume "$NAME:/var/lib/fluree" \
    --volume "$PWD/helm/athens/files/fluree-start.sh:/fluree-start.sh:ro" \
    --volume "$WORK/key:/var/run/secrets/encryption/key:ro" \
    --volume "$WORK/private-key:/var/run/secrets/fluree/private-key:ro" \
    --entrypoint sh "$IMAGE" -e /fluree-start.sh "$mode"
}

serve() {
  start_script "$1" serve --detach > /dev/null
  curl -fsS --output /dev/null --retry 60 --retry-delay 1 --retry-all-errors "http://127.0.0.1:$PORT/health" 2> /dev/null
}

stop() {
  docker stop "$NAME" > /dev/null
  docker rm "$NAME" > /dev/null
}

ask() {
  curl -fsS "http://127.0.0.1:$PORT/v1/fluree/$1" "${@:2}"
}

notes() {
  local ledger
  for ledger in athens athens-meaning; do
    ask "query/$ledger:main" --header 'Content-Type: application/sparql-query' --header 'Accept: application/sparql-results+json' \
      --data 'SELECT ?s ?o { ?s <urn:text> ?o } ORDER BY ?s'
  done
}

# expect_refusal TEXT KEY MODE
expect_refusal() {
  local said
  if said="$(start_script "$2" "$3" --rm 2>&1)"; then fail "started, but should say: $1"; fi
  [[ "$said" == *"$1"* ]] || fail "said \"$said\", but should say: $1"
}

serve ""
for ledger in athens athens-meaning; do
  ask create --output /dev/null --header 'Content-Type: application/json' --data "{\"ledger\": \"$ledger\"}"
  for i in 1 2 3; do
    ask "insert/$ledger:main" --output /dev/null --header 'Content-Type: text/turtle' --data "<urn:$i> <urn:text> \"my secret $i of $ledger\" ."
  done
done
before="$(notes)"
[[ "$before" == *"my secret 3 of athens-meaning"* ]] || fail "the notes are not there to begin with"
stop

# As if it had been stopped halfway once.
docker run --rm --user 1000:1000 --volume "$NAME:/data" --entrypoint sh "$IMAGE" -c 'mkdir -p /data/encrypting/storage && echo half > /data/encrypting/storage/half'
start_script "$KEY" encrypt --rm
start_script "$KEY" encrypt --rm
serve "$KEY"
[ "$(notes)" = "$before" ] || fail "the notes are not the same after encryption"
ask "insert/athens:main" --output /dev/null --header 'Content-Type: text/turtle' --data '<urn:4> <urn:text> "my secret 4" .'
if docker exec "$NAME" grep -rlaE "my secret" encrypted .fluree /tmp; then fail "these files can be read"; fi
docker exec "$NAME" grep -rqa "my secret" storage-before-encryption || fail "the graph from before is gone"
stop

expect_refusal "there is no key" "" serve
expect_refusal "another key" "$(openssl rand -base64 32)" serve
expect_refusal "another key" "$(openssl rand -base64 32)" encrypt
expect_refusal "32 bytes" "short" encrypt
expect_refusal "is empty" " " encrypt
serve "$KEY"
[[ "$(notes)" == *"my secret 4"* ]] || fail "a note is gone after another start"
stop
echo "PASS: the graph is encrypted, and complete"
