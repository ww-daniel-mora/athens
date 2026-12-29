# Starts Fluree, and before that encrypts a graph that is not encrypted yet.
#
# Usage: sh -e fluree-start.sh encrypt|serve
#
# FLUREE_ENCRYPTION_KEY_FILE names the file with the key, 32 bytes in Base64. It is empty for
# no encryption. In the folder of the volume, the working directory:
#
#   .fluree/storage             the graph when it is not encrypted, where Fluree has it by itself
#   encrypted                   the graph when it is encrypted
#   encrypted.key-id            a hash of the key, to tell another one before it does harm
#   storage-before-encryption   the graph as it was before it was encrypted, for a way back

plain=.fluree/storage
encrypted=encrypted
before=storage-before-encryption

fail() {
  echo "$*" >&2
  exit 1
}

# The setting of Fluree for a graph in the folder $1.
connection() {
  cat <<JSON
{"@context": {"@base": "https://ns.flur.ee/config/connection/", "@vocab": "https://ns.flur.ee/system#"},
 "@graph": [{"@id": "storage", "@type": "Storage", "filePath": "$PWD/$1", "AES256Key": {"envVar": "FLUREE_ENCRYPTION_KEY"}},
            {"@id": "connection", "@type": "Connection", "indexStorage": {"@id": "storage"}}]}
JSON
}

key_id() {
  printf %s "$FLUREE_ENCRYPTION_KEY" | base64 -d | sha256sum | cut -d ' ' -f 1
}

check_key() {
  if [ -z "$FLUREE_ENCRYPTION_KEY" ]; then
    [ ! -e "$encrypted" ] || fail "The graph is encrypted, and there is no key. Set encryption.secretProviderClass to where it is."
    return 0
  fi
  [ "$(printf %s "$FLUREE_ENCRYPTION_KEY" | base64 -d 2>/dev/null | wc -c)" = 32 ] ||
    fail "The encryption key has to be 32 bytes in Base64, as \"openssl rand -base64 32\" makes them."
  [ ! -e "$encrypted" ] || [ "$(cat "$encrypted.key-id")" = "$(key_id)" ] ||
    fail "The graph was encrypted with another key. Fluree needs the key that it was encrypted with."
}

# The names of the ledgers in the plain storage, each with its branch.
ledgers() {
  [ -d "$plain/ns@v3" ] || return 0
  (cd "$plain/ns@v3" && find . -name '*.json' ! -name '@*' ! -name '*.index.json' | sed 's|^\./||; s|/\([^/]*\)\.json$|:\1|' | sort)
}

# Copies the graph into an encrypted one, which gets its place only when it is complete.
encrypt() {
  names="$(ledgers)"
  key_id > "$encrypted.key-id"
  if [ -z "$names" ]; then
    mkdir "$encrypted"
    return
  fi
  echo "Encrypting the graph. This needs free space of about twice its size."
  rm -rf encrypting
  mkdir encrypting
  connection encrypting/storage > /tmp/encrypting.json
  # A server of its own that only this script can reach.
  (
    mkdir -p /tmp/encrypting && cd /tmp/encrypting && fluree init > /dev/null
    exec env FLUREE_INDEXING_ENABLED=false FLUREE_DATA_AUTH_MODE=none FLUREE_EVENTS_AUTH_MODE=none FLUREE_ADMIN_AUTH_MODE=none \
      fluree server run --connection-config /tmp/encrypting.json --listen-addr 127.0.0.1:8091 > /tmp/encrypting.log 2>&1
  ) &
  server=$!
  curl -fsS --output /dev/null --retry 60 --retry-delay 1 --retry-all-errors http://127.0.0.1:8091/health 2> /dev/null ||
    { cat /tmp/encrypting.log >&2; fail "Fluree did not start to encrypt the graph."; }
  # Left there when this was stopped halfway.
  fluree remote remove encrypting > /dev/null 2>&1 || true
  fluree remote add encrypting http://127.0.0.1:8091 > /dev/null
  for name in $names; do
    fluree --direct export "$name" --format ledger -o encrypting/ledger.flpack
    # Fluree checks the hash of each part that it takes in.
    fluree create "$name" --remote encrypting --from encrypting/ledger.flpack
    rm encrypting/ledger.flpack
    # The newest change has the hash of the one before it, and so of all of them.
    old="$(fluree --direct verify "$name" | sed -n 's/^Head: *t=\([0-9]* [a-z0-9]*\).*/\1/p')"
    new="$(curl -fsS "http://127.0.0.1:8091/v1/fluree/info/$name" | sed -n 's/.*"commit-t":\([0-9]*\),.*"commitId":"\([a-z0-9]*\)".*/\1 \2/p')"
    [ -n "$old" ] && [ "$old" = "$new" ] || fail "The encrypted copy of $name is not the same: $old, $new. The graph is as it was."
  done
  fluree remote remove encrypting > /dev/null
  kill "$server"
  wait "$server" || true
  sync
  mv encrypting/storage "$encrypted"
  rm -rf encrypting
  echo "The graph is encrypted. The one from before is still in $PWD/$before, for a way back."
}

FLUREE_ENCRYPTION_KEY=
if [ -n "$FLUREE_ENCRYPTION_KEY_FILE" ]; then
  FLUREE_ENCRYPTION_KEY="$(tr -d "[:space:]" < "$FLUREE_ENCRYPTION_KEY_FILE")"
  [ -n "$FLUREE_ENCRYPTION_KEY" ] || fail "The file with the encryption key is empty."
fi
# Fluree takes the key only from a variable.
export FLUREE_ENCRYPTION_KEY
[ -d .fluree ] || fluree init > /dev/null
check_key
case "$1" in
  encrypt)
    if [ -n "$FLUREE_ENCRYPTION_KEY" ]; then
      [ -e "$encrypted" ] || encrypt
      # Out of the way, so that nothing opens the old graph by mistake.
      if [ -n "$(ledgers)" ]; then
        [ ! -e "$before" ] || fail "There is a graph in $plain and another one in $before. Move one of them away."
        mv "$plain" "$before"
      fi
    fi
    ;;
  serve)
    # Fluree trusts tokens by the public key of who signed them.
    issuer="$(fluree token create --all --output json --private-key @/var/run/secrets/fluree/private-key | sed -n 's/^  "issuer": "\(.*\)",$/\1/p')"
    [ -n "$issuer" ]
    export FLUREE_DATA_AUTH_TRUSTED_ISSUERS="$issuer" FLUREE_EVENTS_AUTH_TRUSTED_ISSUERS="$issuer" FLUREE_ADMIN_AUTH_TRUSTED_ISSUERS="$issuer"
    if [ -z "$FLUREE_ENCRYPTION_KEY" ]; then
      exec /usr/local/bin/fluree-entrypoint.sh
    fi
    [ -e "$encrypted" ] || fail "There is no encrypted graph."
    connection "$encrypted" > /tmp/connection.json
    exec /usr/local/bin/fluree-entrypoint.sh --connection-config /tmp/connection.json
    ;;
esac
