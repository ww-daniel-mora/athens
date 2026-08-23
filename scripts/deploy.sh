#!/usr/bin/env bash
# Local convenience script for shipping a build while iterating on features -
# not a replacement for real CI/CD. Bumps the version, builds a release,
# packages the uberjar, builds an immutable Docker image, bumps
# docker-compose.yml to it, deploys via `docker compose up -d --no-deps
# athens`, waits for health, and commits the tag bump - the exact manual
# pipeline this repo's history was built with, scripted once so it's
# deterministic and repeatable without re-deriving each step by hand. Never
# touches the fluree service or its volume. Expected to eventually be
# replaced by a real GitHub Actions pipeline; this exists for the meantime.
#
# Usage:
#   scripts/deploy.sh
#
# No arguments - the version is computed automatically by `npm run update`
# (standard-version, wired up by d2063df but never previously called from
# here), not hand-picked. It reads git log since the last tag and bumps
# package.json's version as a beta prerelease (see BETA_COMPLETION_ROADMAP.md
# for why still-beta: Tasks/Queries aren't graduated yet - promoting out of
# beta is `npm run release:stable`, a deliberate, separate, human decision,
# never called from here). The resulting version becomes both the Docker
# image tag and (via ATHENS_VERSION) the version the frontend actually
# displays - one number, computed once, used everywhere. Fails fast (set -e)
# on any step, including a stuck/unhealthy container, so a broken deploy
# never gets silently reported as successful.
#
# What this deliberately does NOT do: push to any remote, touch fluree, or
# amend/force anything. It makes exactly one commit, covering the version
# bump (package.json + CHANGELOG.md) and the docker-compose.yml image bump
# together - standard-version runs with --skip.commit --skip.tag so it only
# writes the files, and this script commits + tags once at the end, after
# the image has actually been built and deployed successfully. That
# ordering is also a correctness fix, not just a cosmetic squash: the old
# two-commit version committed and tagged the bump in step 1, before the
# build/deploy even ran - a failure in steps 2-6 left a committed, tagged
# version with no image ever built for it. Now a mid-pipeline failure just
# leaves package.json/CHANGELOG.md as uncommitted working-tree changes,
# which is the accurate state to be in.

set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

COMPOSE_FILE="docker-compose.yml"
CONTAINER="athens-athens-1"

echo "==> [1/7] Bumping version (npm run update, not committing/tagging yet)"
npm run update -- --skip.commit --skip.tag
VERSION="$(node -p "require('./package.json').version")"
export ATHENS_VERSION="${VERSION}"
TAG="v${VERSION}"
IMAGE="athens-lan-party:${TAG}"
echo "    version -> ${VERSION}"

echo "==> [2/7] Release build (npm run prod, forcing a fresh shadow-cljs process)"
# Not a plain `npm run prod`: shadow-cljs's release/compile/watch CLI
# invocations are thin clients that hand off to an already-running
# background server (kept warm across the whole dev session, e.g. by
# `client:watch`) - confirmed live that #shadow/env reads THAT server's own
# environment, fixed at whenever it originally started, not this script's
# just-exported ATHENS_VERSION. --force-spawn spawns a standalone JVM for
# this one build instead of connecting to the shared server, so the version
# just bumped above actually makes it into the bundle. Slower (no shared
# compile cache) but only paid here, not on every plain `npm run prod`.
yarn components
npx shadow-cljs release app --force-spawn

echo "==> [3/7] Verifying release build + packaging uberjar (npm run server:uberjar)"
npm run server:uberjar

echo "==> [4/7] Building Docker image: ${IMAGE}"
docker build -t "${IMAGE}" -f athens.dockerfile .

echo "==> [5/7] Bumping ${COMPOSE_FILE} to ${IMAGE}"
if ! grep -qE '^ {4}image: athens-lan-party:' "${COMPOSE_FILE}"; then
  echo "ERROR: could not find the athens service's 'image: athens-lan-party:...' line in ${COMPOSE_FILE} - refusing to guess, aborting." >&2
  exit 1
fi
sed -i.bak -E "s|^ {4}image: athens-lan-party:.*|    image: ${IMAGE}|" "${COMPOSE_FILE}"
rm -f "${COMPOSE_FILE}.bak"

echo "==> [6/7] Deploying (docker compose up -d --no-deps athens) - fluree untouched"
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

echo "==> [7/7] Committing the version + compose bump together, tagging ${TAG}"
git add package.json CHANGELOG.md "${COMPOSE_FILE}"
git commit -m "$(printf '%s\n\nchore(deploy): bump live image to %s' "${TAG}" "${TAG}")"
git tag "${TAG}"

echo ""
echo "Deployed and committed: ${IMAGE}"
