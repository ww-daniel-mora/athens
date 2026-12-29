#!/usr/bin/env bash
# The Fluree server for tests and development, in Docker, without a token and
# with nothing kept when it stops.
#
# Usage: scripts/fluree.sh [port=8090]
#        scripts/fluree.sh --image    prints the image and starts nothing

set -euo pipefail
# The chart runs the same version: fluree.server.image.tag in helm/athens/values.yaml.
IMAGE="fluree/server:5.0.3@sha256:87bdab2abfffabecba9f154d1beb3552f59e836af18209f4305a784e4c27befd"

if [ "${1:-}" = "--image" ]; then
  echo "$IMAGE"
  exit
fi
exec docker run --rm --publish "127.0.0.1:${1:-8090}:8090" "$IMAGE"
