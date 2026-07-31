import type { PlaywrightTestConfig } from '@playwright/test';
import * as path from 'path';

const outputDir = path.join(__dirname, 'test-results');
export const baseConfig: PlaywrightTestConfig = {
  outputDir,
  testDir: './test/e2e',
  timeout: 30000,
  globalTimeout: 5400000,
  forbidOnly: !!process.env.CI,
  preserveOutput: process.env.CI ? 'failures-only' : 'always',
  retries: process.env.CI ? 3 : 0,
};

const config: PlaywrightTestConfig = {
  ...baseConfig,
  // Each test now boots a real, isolated self-hosted backend connection (a
  // JVM process + a real WebSocket round-trip per test), not just a static
  // file server - running many workers in parallel is real resource
  // contention (multiple headless Chromium instances + one shared JVM
  // backend under memory pressure), which was observed to cause spurious
  // waitForBoot timeouts that don't reproduce serially. Matches
  // playwright.electron.config.ts's existing workers: 1.
  workers: 1,
  // A lone local flake was observed to always be starvation (isolated re-runs
  // pass reliably) on this resource-shared dev machine, never a real
  // regression - retry locally too instead of requiring a manual re-run
  // every time. 2 (not CI's 3) since local iteration should still fail fast
  // if something is genuinely broken. See scripts/preflight-check.sh and the
  // Dependency upgrade methodology in MODERNIZATION_PLAN.md.
  retries: process.env.CI ? 3 : 2,
  webServer: {
    command: 'yarn client:e2e:server',
    // NB: This is the same port as the shadow-cljs web app server,
    // so it will be reused if available.
    port: 3000,
    timeout: 120 * 1000,
    reuseExistingServer: !process.env.CI,
  },
  use: {
    baseURL: 'http://localhost:3000',
    browserName: 'chromium',
    headless: true,
  }
};

export default config;
