#!/usr/bin/env node
/**
 * Boots a URL in headless Chromium N times (default 3) via Playwright and
 * reports console errors / uncaught page errors plus whether a given
 * selector (default the left-nav toggle) ever appears. Encapsulates the
 * repeated-by-hand verification loop used throughout dependency-upgrade
 * bisection in this repo, so a full N-run check is one process instead of
 * N manual tool round-trips.
 *
 * Must be run from inside this repo (or with cwd here) - node resolves
 * `require`/`import` relative to this file's own path, and `playwright` is
 * only installed in this repo's node_modules.
 *
 * Usage: node scripts/playwright-boot-check.mjs <url> [runs=3] [selector]
 * Exit code 0 if every run is clean (0 errors, selector appeared), else 1.
 */
import { chromium } from 'playwright';

const url = process.argv[2];
const runs = parseInt(process.argv[3] || '3', 10);
const selector = process.argv[4] || '[data-athens-ready="true"]';

if (!url) {
  console.error('usage: node scripts/playwright-boot-check.mjs <url> [runs=3] [selector]');
  process.exit(2);
}

// A self-hosted backend with the password-login feature (see
// docs/AUTH_DESIGN.md) shows a login/bootstrap page instead of the app
// until a session cookie exists, so the nav selector never appears
// without this - same fix as test/e2e/utils.ts's waitForBoot. Goes
// through the API (test setup, not what this script checks) rather than
// the login form's UI.
const e2eCredentials = {
  email: 'e2e@athens.test',
  password: 'e2e-test-password-not-for-real-use',
  'display-name': 'E2E Test',
  // Matches scripts/isolated-backend.sh's pinned CONFIG_EDN :bootstrap-token -
  // without this, /api/v1/auth/bootstrap always 403s (missing/invalid
  // token, see web/api_v1/auth.clj's bootstrap-handler), never reaching
  // the any-users? check this comment used to (incorrectly) assume was
  // the only gate.
  'bootstrap-token': 'e2e-test-bootstrap-token-not-for-real-use',
};

// components/web.clj's wrap-anti-forgery-except-bearer requires this header
// on every session-cookie route, even unauthenticated ones like login/
// bootstrap - page.request has no browser XHR to inherit it from.
const csrfHeaders = { 'X-Requested-With': 'XMLHttpRequest' };

async function ensureLoggedIn(page) {
  const bootstrapRes = await page.request.post(new URL('/api/v1/auth/bootstrap', url).toString(), {
    data: e2eCredentials,
    headers: csrfHeaders,
  });
  if (bootstrapRes.ok()) return;
  // 403 means an account already exists on this backend (e.g. a prior run) - log in instead.
  const loginRes = await page.request.post(new URL('/api/v1/auth/login', url).toString(), {
    data: { email: e2eCredentials.email, password: e2eCredentials.password },
    headers: csrfHeaders,
  });
  if (!loginRes.ok()) {
    throw new Error(`login setup failed: bootstrap ${bootstrapRes.status()}, login ${loginRes.status()}`);
  }
}

async function runOnce(n) {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  await page.addInitScript(() => {
    // Analytics is outside this smoke test's contract. A transient failure in
    // PostHog's remotely loaded script must not masquerade as an Athens boot
    // regression (the differential harness uses the same hermetic seam).
    const noop = () => {};
    window.posthog = {
      __SV: true,
      init: noop,
      capture: noop,
      identify: noop,
      register: noop,
      reset: noop,
      opt_in_capturing: noop,
      opt_out_capturing: noop,
      has_opted_out_capturing: () => true,
      isFeatureEnabled: () => false,
      onFeatureFlags: noop,
      people: { set: noop, set_once: noop },
    };
  });
  const errors = [];
  page.on('console', (msg) => { if (msg.type() === 'error') errors.push(msg.text()); });
  page.on('pageerror', (err) => errors.push(err.message));
  try {
    await ensureLoggedIn(page);
    await page.goto(url, { waitUntil: 'networkidle', timeout: 20000 });
  } catch (e) {
    errors.push(`goto failed: ${e.message}`);
  }
  let navAppeared = false;
  try {
    await page.waitForSelector(selector, { timeout: 15000 });
    navAppeared = true;
  } catch (e) {
    // selector never appeared - navAppeared stays false
  }
  await browser.close();
  const result = { run: n, errors: errors.length, navAppeared, errorList: errors };
  console.log(JSON.stringify(result));
  return result;
}

const results = [];
for (let i = 1; i <= runs; i++) {
  results.push(await runOnce(i));
}

const cleanRuns = results.filter((r) => r.errors === 0 && r.navAppeared).length;
const allClean = cleanRuns === runs;
console.log(JSON.stringify({ summary: allClean ? 'PASS' : 'FAIL', runs, cleanRuns }));
process.exit(allClean ? 0 : 1);
