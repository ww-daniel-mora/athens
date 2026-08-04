#!/usr/bin/env bash
# Guards against packaging a dev watch build (shadow-cljs watch app) into a
# production uberjar/Docker image instead of a genuine release build
# (shadow-cljs release app / `yarn prod`). This happened for real: running
# scripts/behavior-harness.sh full between `yarn prod` and building the
# uberjar silently re-ran a dev build as a side effect of its own quick()
# phase, and the dev build got deployed - visible in production as a
# permanent "shadow-cljs - Reconnecting..." banner (the dev build's
# hot-reload client trying and failing to reach a dev server that doesn't
# exist there), plus a ~5x larger, unminified bundle.
#
# A release build is reliably much smaller (minified, dead-code-eliminated)
# and never contains shadow-cljs's devtools client code, which per
# shadow-cljs's own source (shadow/build/targets/browser.clj) is only
# injected when `(and enabled? (= :dev mode) worker-info)` - impossible in
# a real release build. Checking for the absence of that string is a
# reliable, simple release/dev discriminator - no false positives are
# possible if the check is run against real shadow-cljs output.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_JS="$REPO_ROOT/resources/public/js/compiled/app.js"

if [ ! -f "$APP_JS" ]; then
  echo "FAIL: $APP_JS does not exist - run 'yarn prod' first" >&2
  exit 1
fi

SIZE_BYTES=$(stat -c '%s' "$APP_JS")
# Dev builds are ~30-40MB unminified; release builds are ~7-8MB. 15MB is a
# comfortable midpoint threshold - real bundle growth over time would need
# to nearly double before this needs adjusting.
MAX_RELEASE_BYTES=$((15 * 1024 * 1024))

if [ "$SIZE_BYTES" -gt "$MAX_RELEASE_BYTES" ]; then
  echo "FAIL: $APP_JS is ${SIZE_BYTES} bytes - too large for a release build (expected < ${MAX_RELEASE_BYTES} bytes)." >&2
  echo "This looks like a dev watch build. Run 'yarn prod' again (with no shadow-cljs watch/rebuild steps afterward) before packaging." >&2
  exit 1
fi

if grep -q "remote-relay" "$APP_JS"; then
  echo "FAIL: $APP_JS contains shadow-cljs's dev-mode remote-relay client - this is a dev build, not a release build." >&2
  echo "Run 'yarn prod' again (with no shadow-cljs watch/rebuild steps afterward) before packaging." >&2
  exit 1
fi

echo "PASS: $APP_JS looks like a genuine release build (${SIZE_BYTES} bytes, no dev-client code)."
