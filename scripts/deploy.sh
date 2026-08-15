#!/usr/bin/env bash
# Builds a release, packages the uberjar, builds an immutable Docker image,
# bumps docker-compose.yml to it, deploys via `docker compose up -d --no-deps
# athens`, waits for health, and commits the tag bump - the exact manual
# pipeline this repo's history was built with, scripted once so it's
# deterministic and repeatable without re-deriving each step by hand. Never
# touches the fluree service or its volume.
#
# Usage:
#   scripts/deploy.sh <slug>
#   scripts/deploy.sh tasks-graduated
#
# <slug> becomes part of the image tag: modernized-YYYY-MM-DD-<slug> (matches
# this repo's existing tag history - keep it short and descriptive). Fails
# fast (set -e) on any step, including a stuck/unhealthy container, so a
# broken deploy never gets silently reported as successful.
#
# What this deliberately does NOT do: push to any remote, touch fluree, or
# amend/force anything. The only commit it makes is the one-line
# docker-compose.yml image bump, as its own commit.

set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

SLUG="${1:?Usage: scripts/deploy.sh <slug>  (e.g. tasks-graduated)}"
TAG="modernized-$(date +%Y-%m-%d)-${SLUG}"
IMAGE="athens-lan-party:${TAG}"
COMPOSE_FILE="docker-compose.yml"
CONTAINER="athens-athens-1"

echo "==> [1/6] Release build (npm run prod)"
npm run prod

echo "==> [2/6] Verifying release build + packaging uberjar (npm run server:uberjar)"
npm run server:uberjar

echo "==> [3/6] Building Docker image: ${IMAGE}"
docker build -t "${IMAGE}" -f athens.dockerfile .

echo "==> [4/6] Bumping ${COMPOSE_FILE} to ${IMAGE}"
if ! grep -qE '^ {4}image: athens-lan-party:' "${COMPOSE_FILE}"; then
  echo "ERROR: could not find the athens service's 'image: athens-lan-party:...' line in ${COMPOSE_FILE} - refusing to guess, aborting." >&2
  exit 1
fi
sed -i.bak -E "s|^ {4}image: athens-lan-party:.*|    image: ${IMAGE}|" "${COMPOSE_FILE}"
rm -f "${COMPOSE_FILE}.bak"

echo "==> [5/6] Deploying (docker compose up -d --no-deps athens) - fluree untouched"
docker compose up -d --no-deps athens

echo "==> Waiting for container health"
ATTEMPTS=20
for i in $(seq 1 "${ATTEMPTS}"); do
  status="$(docker inspect --format='{{.State.Health.Status}}' "${CONTAINER}" 2>/dev/null || echo unknown)"
  echo "  attempt ${i}/${ATTEMPTS}: ${status}"
  if [ "${status}" = "healthy" ]; then
    break
  fi
  if [ "${i}" = "${ATTEMPTS}" ]; then
    echo "ERROR: ${CONTAINER} did not become healthy in time. Check: docker logs ${CONTAINER}" >&2
    exit 1
  fi
  sleep 5
done

echo "==> Confirming /health-check"
curl -sf localhost:3010/health-check > /dev/null
echo "OK"

echo "==> [6/6] Committing the compose bump"
git add "${COMPOSE_FILE}"
git commit -m "chore(deploy): bump live image to ${TAG}"

echo ""
echo "Deployed and committed: ${IMAGE}"
