#!/usr/bin/env bash
# The server for the browser tests, with an empty graph and account store. It
# needs Fluree: `yarn server:fluree`, or another one at FLUREE_URL.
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
 :fluree {:url \"${FLUREE_URL:-http://localhost:8090}\"}
 :datascript {:persist-base-path \"$DATA/persist/\"}
 :assets {:disk {:base-path \"$DATA/assets/\"}}}"
curl -fsS --output /dev/null --retry 120 --retry-delay 1 --retry-all-errors "${FLUREE_URL:-http://localhost:8090}/health"
exec clojure -M:athens
