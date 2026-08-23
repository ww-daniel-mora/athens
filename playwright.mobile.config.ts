import type { PlaywrightTestConfig } from '@playwright/test';
import { devices } from '@playwright/test';
import { baseConfig } from './playwright.config';

// Mobile/touch-device pass, per doc/adr/0028-mobile-responsive-web.md.
// Sibling to playwright.tasks.config.ts's cross-browser pattern, swapped to
// Playwright's built-in mobile device presets (hasTouch/isMobile/coarse
// matchMedia set automatically - do not hand-roll viewport objects here).
//
// Originally piloted against tasks.spec.ts/board.spec.ts only (the
// flagship Madlibs surfaces) - expanded to the full test/e2e suite once
// that pilot proved itself (2 real bugs found and fixed: the left/right
// sidebar not collapsing below md, and AllPagesTable.tsx's fixed-column
// overflow). workers: 1 (see playwright.config.ts's own comment on this
// machine's memory pressure) means the full suite x 3 device projects is
// a genuinely long serial run - expected, not a bug in the config.
const config: PlaywrightTestConfig = {
  ...baseConfig,
  testDir: './test/e2e',
  workers: 1,
  retries: process.env.CI ? 2 : 0,
  webServer: {
    command: 'yarn client:e2e:server',
    port: 3000,
    timeout: 120 * 1000,
    reuseExistingServer: !process.env.CI,
  },
  use: {
    baseURL: 'http://localhost:3000',
    headless: true,
  },
  projects: [
    // WebKit - iOS Safari's own focus/blur quirks compound Zag-js's
    // documented programmatic-vs-user focus ambiguity (chakra-ui/zag#2755,
    // see the ADR) more than Chromium does, so this is the project most
    // likely to catch a real mobile-only focus bug.
    { name: 'mobile-safari', use: { ...devices['iPhone 14'] } },
    // Chromium/Android - the other majority real-world mobile combination,
    // same engine the rest of the suite already runs against by default.
    { name: 'mobile-chrome', use: { ...devices['Pixel 7'] } },
    // Tablet-class: wide enough that layout can look like desktop, but
    // pointer is still coarse - exactly the case ADR 28's Rule 1
    // (pointer-mode, not viewport width, drives interaction-mode
    // decisions) exists to prevent regressions on.
    { name: 'tablet-safari', use: { ...devices['iPad (gen 7)'] } },
  ],
};

export default config;
