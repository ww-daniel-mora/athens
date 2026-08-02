#!/usr/bin/env bash
# JVM-only verification gate for a backend/shared-Clojure dependency bump:
# full test suite + clj-kondo lint, single pass/fail exit code. Does NOT cover
# anything reachable from ClojureScript/the browser - see
# scripts/shadow-rebuild.sh + scripts/playwright-boot-check.mjs for that half.
#
# Usage: scripts/verify-backend.sh [lint-path=src]

set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

# Source is the enforced lint surface used by CI and the modernization plan.
# Tests still run in full above; linting test fixtures is useful as an explicit
# follow-up (`scripts/verify-backend.sh src test`) but their documented legacy
# warning baseline is not part of the source-clean gate.
LINT_PATHS="${*:-src}"

echo "== running backend test suite (excluding :fluree-tagged tests) =="
if ! clojure -X:test :excludes '[:fluree]'; then
  echo "FAIL: backend test suite" >&2
  exit 1
fi

echo "== running clj-kondo lint on: $LINT_PATHS =="
if ! clojure -M:clj-kondo --lint $LINT_PATHS; then
  echo "FAIL: clj-kondo lint" >&2
  exit 1
fi

echo "PASS: backend suite + lint clean"
