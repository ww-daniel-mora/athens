#!/usr/bin/env bash
# Local-first behavioral gate. All services use disposable processes,
# containers, ports, and data. This script must never call docker compose or
# mount the repository's athens-data directory.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

MODE="${1:-quick}"
REPORT_ROOT="$REPO_ROOT/target/behavior"
CURRENT_PORT="${ATHENS_BEHAVIOR_CURRENT_PORT:-4311}"
UPSTREAM_PORT="${ATHENS_BEHAVIOR_UPSTREAM_PORT:-4312}"
ORACLE_REF="$(tr -d '[:space:]' < behavior/upstream-ref)"

select_node_toolchain() {
  if command -v npm >/dev/null 2>&1 && command -v yarn >/dev/null 2>&1; then
    return
  fi
  local candidate
  candidate="$(find "${NVM_DIR:-$HOME/.nvm}/versions/node" -mindepth 2 -maxdepth 2 -type f -name npm -printf '%h\n' 2>/dev/null | sort -V | tail -1 || true)"
  if [ -z "$candidate" ]; then
    echo "FAIL: npm and yarn are required (or install an nvm-managed Node version)" >&2
    exit 1
  fi
  export PATH="$candidate:$PATH"
}

wait_for_url() {
  local url="$1"
  local label="$2"
  for _ in $(seq 1 90); do
    if curl -fsS "$url" >/dev/null 2>&1; then
      echo "PASS: $label is ready at $url"
      return
    fi
    sleep 2
  done
  echo "FAIL: $label did not become ready at $url" >&2
  return 1
}

stop_shadow() {
  "$(dirname "${BASH_SOURCE[0]}")/kill-orphans.sh" "shadow.cljs.devtools.cli"
}

quick() {
  select_node_toolchain
  mkdir -p "$REPORT_ROOT/quick"
  scripts/verify-backend.sh
  scripts/shadow-rebuild.sh app 240
  scripts/isolated-backend.sh start "$CURRENT_PORT"
  trap 'scripts/isolated-backend.sh stop "$CURRENT_PORT" >/dev/null 2>&1 || true; stop_shadow' EXIT
  node scripts/playwright-boot-check.mjs "http://127.0.0.1:$CURRENT_PORT" 3
  scripts/isolated-backend.sh stop "$CURRENT_PORT"
  stop_shadow
  yarn client:e2e
  trap - EXIT
}

build_oracle_context() {
  local context_dir="$1"
  git archive "$ORACLE_REF" | tar -x -C "$context_dir"
  mkdir -p "$context_dir/src/cljs/athens"
  cp src/cljs/athens/behavior_harness.cljs "$context_dir/src/cljs/athens/behavior_harness.cljs"
  patch -d "$context_dir" -p1 < behavior/oracle-core.patch
  cp behavior/docker/oracle.Dockerfile "$context_dir/Behavior.Dockerfile"
}

full() {
  select_node_toolchain
  quick

  local run_id="$$"
  local oracle_image="athens-behavior-oracle:$ORACLE_REF"
  local current_image="athens-behavior-current:$run_id"
  local oracle_container="athens-behavior-oracle-$run_id"
  local current_container="athens-behavior-current-$run_id"
  local oracle_context
  oracle_context="$(mktemp -d -t athens-oracle-context-XXXXXX)"

  cleanup() {
    docker rm -f "$oracle_container" "$current_container" >/dev/null 2>&1 || true
    if [ -d "$oracle_context" ] && [[ "$oracle_context" == /tmp/athens-oracle-context-* ]]; then
      rm -rf "$oracle_context"
    fi
  }
  trap cleanup EXIT

  build_oracle_context "$oracle_context"
  docker build -f "$oracle_context/Behavior.Dockerfile" -t "$oracle_image" "$oracle_context"
  docker build -f behavior/docker/current.Dockerfile -t "$current_image" .
  docker run --rm -d --name "$oracle_container" -p "127.0.0.1:$UPSTREAM_PORT:3000" "$oracle_image" >/dev/null
  docker run --rm -d --name "$current_container" -p "127.0.0.1:$CURRENT_PORT:3000" "$current_image" >/dev/null
  wait_for_url "http://127.0.0.1:$UPSTREAM_PORT" "upstream oracle"
  wait_for_url "http://127.0.0.1:$CURRENT_PORT/health-check" "current backend"

  node behavior/run-differential.mjs \
    --upstream "http://127.0.0.1:$UPSTREAM_PORT" \
    --current "http://127.0.0.1:$CURRENT_PORT" \
    --output "$REPORT_ROOT/differential"

  # EXIT traps run after function locals have gone out of scope. Clean up
  # while the names are still bound, then disarm the failure-only trap.
  cleanup
  trap - EXIT
}

differential() {
  select_node_toolchain
  local upstream_url="${2:?usage: scripts/behavior-harness.sh differential UPSTREAM_URL CURRENT_URL}"
  local current_url="${3:?usage: scripts/behavior-harness.sh differential UPSTREAM_URL CURRENT_URL}"
  node behavior/run-differential.mjs --upstream "$upstream_url" --current "$current_url" --output "$REPORT_ROOT/differential"
}

modern_only() {
  select_node_toolchain
  local current_url="${2:?usage: scripts/behavior-harness.sh modern-only CURRENT_URL}"
  node behavior/run-differential.mjs --mode modern-only --current "$current_url" --output "$REPORT_ROOT/modern-only"
}

case "$MODE" in
  quick) quick ;;
  full) full ;;
  differential) differential "$@" ;;
  modern-only) modern_only "$@" ;;
  *)
    echo "usage: $0 {quick|full|differential UPSTREAM_URL CURRENT_URL|modern-only CURRENT_URL}" >&2
    exit 2
    ;;
esac
