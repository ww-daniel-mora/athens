#!/usr/bin/env bash
# Usage: scripts/athens-cli.sh save|load --file FILE
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
exec clojure -M:athens-cli "$@"
