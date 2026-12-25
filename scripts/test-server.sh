#!/usr/bin/env bash
# The server for the browser tests: in memory, with an empty account store and
# no data from an earlier run.
#
# Usage: scripts/test-server.sh [port=3000] [nrepl-port=8300]

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
DATA="$(mktemp -d)"

export ATHENS_DEBUG=true
export CONFIG_EDN="{:http {:port ${1:-3000}}
 :nrepl {:port ${2:-8300}}
 :in-memory? true
 :bootstrap-token \"e2e-test-bootstrap-token-not-for-real-use\"
 :secure-store {:path \"$DATA/athens.sqlite\"}
 :op-log {:path \"$DATA/op-log.sqlite\"}
 :datascript {:persist-base-path \"$DATA/persist/\"}
 :assets {:disk {:base-path \"$DATA/assets/\"}}}"
exec clojure -M:athens
