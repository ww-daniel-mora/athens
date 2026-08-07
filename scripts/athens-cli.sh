#!/usr/bin/env bash
# Wrapper for `clojure -M:athens-cli` (save/load/recover) that transparently
# runs it under Java 17. fluree/db's client library (Netty's reflective
# access to sun.misc.Unsafe) breaks under newer JDKs - the same constraint
# already documented in docker-compose.yml's fluree service comment and
# applied in verify-fluree.sh/rehearse-fluree-upgrade.sh. Centralized here so
# every athens-cli invocation (npm scripts, ad hoc migrations) gets it
# automatically instead of each caller having to rediscover and set
# JAVA17_HOME/JAVA_HOME/PATH by hand.
#
# Usage: scripts/athens-cli.sh save|load|recover [options...]

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JAVA17_HOME="${JAVA17_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"

if [[ -x "$JAVA17_HOME/bin/java" ]]; then
  export JAVA_HOME="$JAVA17_HOME"
  export PATH="$JAVA_HOME/bin:$PATH"
else
  echo "WARNING: $JAVA17_HOME not found - running athens-cli under the default 'java' on PATH ($(java -version 2>&1 | head -1)), which may hang or fail against Fluree 2.0.3. Set JAVA17_HOME if this doesn't work." >&2
fi

cd "$REPO_ROOT"
exec clojure -M:athens-cli "$@"
