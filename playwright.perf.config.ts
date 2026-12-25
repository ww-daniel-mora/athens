import { devices, PlaywrightTestConfig } from '@playwright/test';
import base from './playwright.mobile.config';

// Phone performance measurements (test/perf). They assert no budgets and are
// not part of any suite.
//
// Measure a release build on a quiet machine (`uptime` below 4):
//   yarn components && yarn shadow-cljs release app
//   npx playwright test --config=playwright.perf.config.ts

const config: PlaywrightTestConfig = {
    ...base,
    testDir: './test/perf',
    retries: 0,
    timeout: 20 * 60 * 1000,
    projects: [{ name: 'phone', use: { ...devices['Pixel 7'] } }],
};

export default config;
