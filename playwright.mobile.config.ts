import type { PlaywrightTestConfig } from '@playwright/test';
import { devices } from '@playwright/test';
import { baseConfig } from './playwright.config';

// Mobile/touch-device pass, per doc/adr/0028-mobile-responsive-web.md.
// Sibling to playwright.tasks.config.ts's cross-browser pattern, swapped to
// Playwright's built-in mobile device presets (hasTouch/isMobile/coarse
// matchMedia set automatically - do not hand-roll viewport objects here).
//
// Pilot scope, deliberate: tasks.spec.ts and board.spec.ts only, not the
// full e2e suite. Both specs are self-contained (each enables its own
// instance flag in beforeEach, no shared seeded state) and are the
// flagship Madlibs surfaces this device pass exists for. workers: 1 (see
// playwright.config.ts's own comment on this machine's memory pressure)
// means every additional device project or spec file here is a real
// serial-runtime cost - expand this list only once this pilot has proven
// itself, not preemptively.
const config: PlaywrightTestConfig = {
  ...baseConfig,
  testDir: './test/e2e',
  testMatch: ['tasks.spec.ts', 'board.spec.ts'],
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
