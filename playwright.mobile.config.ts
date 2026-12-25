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

const config: PlaywrightTestConfig = {
  ...baseConfig,
  testDir: './test/e2e',
  workers: 1,
  // Three projects do not fit in baseConfig's 90 minutes.
  globalTimeout: 4 * 60 * 60 * 1000,
  retries: process.env.CI ? 2 : 0,
  webServer: {
    command: 'scripts/test-server.sh',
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
