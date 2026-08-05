import type { PlaywrightTestConfig } from '@playwright/test';
import { baseConfig } from './playwright.config';

// Visual regression (pixel-diff) tests run against their own dedicated,
// isolated backend on a different port from the main e2e suite - unlike
// test/e2e (whose spec files all share one backend process per
// playwright.config.ts, workers: 1), an accumulation of pages left behind
// by other spec files would make a full-page All Pages/Graph screenshot
// non-deterministic between runs, causing spurious snapshot diffs. Each
// full run of this config starts a fresh in-memory backend with exactly
// the pages these tests themselves create.
const config: PlaywrightTestConfig = {
  ...baseConfig,
  testDir: './test/visual',
  workers: 1,
  webServer: {
    command: "ATHENS_DEBUG=true CONFIG_EDN='{:http {:port 3001} :nrepl {:port 8301} :in-memory? true}' clojure -M:athens",
    port: 3001,
    timeout: 120 * 1000,
    reuseExistingServer: !process.env.CI,
  },
  use: {
    baseURL: 'http://localhost:3001',
    browserName: 'chromium',
    headless: true,
    viewport: { width: 1440, height: 900 },
  },
  expect: {
    toHaveScreenshot: {
      // Two independent knobs, easy to conflate (a past version of this
      // comment did): `threshold` is a *per-pixel* color-similarity
      // tolerance (0-1, pixelmatch's own default is 0.1; Playwright
      // overrides that default to a looser 0.2 if left unset), decided
      // BEFORE any pixel is counted as "different" at all. `maxDiffPixelRatio`
      // then caps what fraction of the image is allowed to consist of
      // pixels that failed the threshold check. Leaving `threshold` at
      // Playwright's lenient 0.2 default let a real content regression -
      // an entire Settings section replaced by different content -
      // through at only 1.58% counted-different pixels, comfortably under
      // this file's maxDiffPixelRatio, while the same diff measured 3.49%
      // at threshold 0 (see MODERNIZATION_LEARNINGS.md, "Beta-completion
      // research, monetization removal, and a visual-harness gap it
      // exposed"). Pinning `threshold` explicitly to pixelmatch's own
      // default closes that gap without being so strict that ordinary
      // anti-aliasing/font-hinting noise between machines starts failing
      // the suite.
      threshold: 0.1,
      maxDiffPixelRatio: 0.02,
      animations: 'disabled',
    },
  },
};

export default config;
