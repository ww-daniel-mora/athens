import type { PlaywrightTestConfig } from '@playwright/test';
import { devices } from '@playwright/test';
import { baseConfig } from './playwright.config';

// Mobile/touch-device pass, per doc/adr/0028-mobile-responsive-web.md and
// ticket M0-4 of MOBILE_EXPERIENCE_PLAN.md. "Mobile" means Android, in
// Firefox and Chrome; the whole test/e2e suite runs on every project.
//
// workers: 1 (see playwright.config.ts's own comment on this machine's memory
// pressure) makes the full suite x 3 projects a long serial run - expected,
// not a bug in the config.

// Its own empty SecureStore and DataScript directory per run, as in
// playwright.visual.config.ts: without that both default to /srv/athens, so
// accounts and instance features would carry over from earlier runs (see
// docs/SECURE_STORE.md). Same port, nREPL port and bootstrap token as
// package.json's client:e2e:server.
const backend = 'd=$(mktemp -d) && ATHENS_DEBUG=true CONFIG_EDN="'
  + '{:http {:port 3000} :nrepl {:port 8300} :in-memory? true '
  + ':bootstrap-token \\"e2e-test-bootstrap-token-not-for-real-use\\" '
  + ':secure-store {:path \\"$d/athens.sqlite\\"} '
  + ':datascript {:persist-base-path \\"$d/persist/\\"}}'
  + '" clojure -M:athens';

const config: PlaywrightTestConfig = {
  ...baseConfig,
  testDir: './test/e2e',
  workers: 1,
  // Three projects do not fit in baseConfig's 90 minutes.
  globalTimeout: 4 * 60 * 60 * 1000,
  retries: process.env.CI ? 2 : 0,
  webServer: {
    command: backend,
    port: 3000,
    timeout: 120 * 1000,
    reuseExistingServer: !process.env.CI,
  },
  use: {
    baseURL: 'http://localhost:3000',
    headless: true,
  },
  projects: [
    // Android Chrome on a phone.
    { name: 'mobile-chrome', use: { ...devices['Pixel 7'] } },
    // Wide enough (1138px) that the layout is the desktop one, but the pointer
    // is still coarse - the case ADR 0028's rule 1 (pointer type, not viewport
    // width, decides interaction mode) exists for. Landscape on purpose: the
    // portrait preset is 712px, below the md breakpoint.
    { name: 'android-tablet', use: { ...devices['Galaxy Tab S4 landscape'] } },
    // Stands in for Firefox for Android, which Playwright cannot emulate (its
    // Firefox rejects `isMobile`): desktop Firefox at phone size with touch.
    {
      name: 'firefox-touch',
      use: { browserName: 'firefox', viewport: { width: 412, height: 915 }, hasTouch: true },
    },
  ],
};

export default config;
