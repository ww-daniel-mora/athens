import type { PlaywrightTestConfig } from '@playwright/test';
import { devices } from '@playwright/test';
import { baseConfig } from './playwright.config';

// Visual regression (pixel-diff) tests run against their own dedicated,
// isolated backends, on different ports from the main e2e suite - unlike
// test/e2e (whose spec files all share one backend process per
// playwright.config.ts, workers: 1), an accumulation of pages left behind
// by other spec files would make a full-page All Pages/Graph screenshot
// non-deterministic between runs, causing spurious snapshot diffs.
//
// There are two backends because the two spec files need different worlds:
//   3001  visual.spec.ts - the seed data only
//   3002  surfaces.spec.ts - a fixed set of fixtures, the same for every test
//
// Each gets its own empty SecureStore and DataScript directory. Without that
// both default to /srv/athens, so accounts and instance features would carry
// over from earlier runs (see docs/SECURE_STORE.md).
const backend = (port: number, nreplPort: number) => ({
  command: 'd=$(mktemp -d) && ATHENS_DEBUG=true CONFIG_EDN="'
    + `{:http {:port ${port}} :nrepl {:port ${nreplPort}} :in-memory? true `
    + ':bootstrap-token \\"e2e-test-bootstrap-token-not-for-real-use\\" '
    + ':secure-store {:path \\"$d/athens.sqlite\\"} '
    + ':datascript {:persist-base-path \\"$d/persist/\\"}}'
    + '" clojure -M:athens',
  port,
  timeout: 120 * 1000,
  reuseExistingServer: !process.env.CI,
});

const config: PlaywrightTestConfig = {
  ...baseConfig,
  testDir: './test/visual',
  workers: 1,
  webServer: [backend(3001, 8301), backend(3002, 8302)],
  use: {
    baseURL: 'http://localhost:3001',
    browserName: 'chromium',
    headless: true,
    locale: 'en-US',
    timezoneId: 'UTC',
  },
  projects: [
    // Principle P1 of MOBILE_EXPERIENCE_PLAN.md: fine pointer, wide viewport.
    { name: 'desktop', use: { viewport: { width: 1440, height: 900 } } },
    // Touch and a coarse pointer. The preset's own viewport is 839px high
    // (screen minus browser chrome); the ticket asks for the full 915.
    {
      name: 'phone',
      testMatch: 'surfaces.spec.ts',
      use: { ...devices['Pixel 7'], viewport: { width: 412, height: 915 } },
    },
  ],
  expect: {
    toHaveScreenshot: {
      // Two independent knobs, easy to conflate (a past version of this
      // comment did): `threshold` is a *per-pixel* color-similarity
      // tolerance (0-1, pixelmatch's own default is 0.1; Playwright
      // overrides that default to a looser 0.2 if left unset), decided
      // BEFORE any pixel is counted as "different" at all. `maxDiffPixels`
      // then caps how many pixels may fail the threshold check. Leaving
      // `threshold` at
      // Playwright's lenient 0.2 default let a real content regression -
      // an entire Settings section replaced by different content -
      // through at only 1.58% counted-different pixels, comfortably under
      // the 2% this file then allowed, while the same diff measured 3.49%
      // at threshold 0 (see MODERNIZATION_LEARNINGS.md, "Beta-completion
      // research, monetization removal, and a visual-harness gap it
      // exposed"). Pinning `threshold` explicitly to pixelmatch's own
      // default closes that gap without being so strict that ordinary
      // anti-aliasing/font-hinting noise between machines starts failing
      // the suite.
      threshold: 0.1,
      // No pixel may differ: a 2% allowance let a moved toolbar and a changed
      // line height through. The shots repeat exactly (`threshold` still
      // absorbs faint anti-aliasing).
      maxDiffPixels: 0,
      animations: 'disabled',
    },
  },
};

export default config;
