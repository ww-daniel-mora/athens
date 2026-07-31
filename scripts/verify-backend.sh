#!/usr/bin/env bash
# JVM-only verification gate for a backend/shared-Clojure dependency bump:
# full test suite + clj-kondo lint, single pass/fail exit code. Does NOT cover
# anything reachable from ClojureScript/the browser - see
# scripts/shadow-rebuild.sh + scripts/playwright-boot-check.mjs for that half.
#
# Usage: scripts/verify-backend.sh [lint-path=src test]

set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

LINT_PATHS="${*:-src test}"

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
