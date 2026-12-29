import type { PlaywrightTestConfig } from '@playwright/test';
import { baseConfig } from './playwright.config';

// Takes the pictures of the website, from a server of its own with a made-up graph.
const config: PlaywrightTestConfig = {
  ...baseConfig,
  testDir: './test/pictures',
  timeout: 120_000,
  workers: 1,
  webServer: {
    command: 'scripts/test-server.sh 3004 8304',
    port: 3004,
    timeout: 120 * 1000,
    reuseExistingServer: false,
  },
  use: { baseURL: 'http://localhost:3004', browserName: 'chromium', headless: true },
};

export default config;
