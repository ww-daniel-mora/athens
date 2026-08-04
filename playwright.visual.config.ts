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
      // Generous relative to the default (0.2) - this suite exists to catch
      // structural regressions (a whole column collapsing, a panel going
      // unstyled), not to police anti-aliasing/font-hinting noise between
      // machines. Tighten per-test with a local `maxDiffPixelRatio` if a
      // specific screenshot needs to be stricter.
      maxDiffPixelRatio: 0.02,
      animations: 'disabled',
    },
  },
};

export default config;
