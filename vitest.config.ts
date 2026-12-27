import path from 'node:path';
import { defineConfig } from 'vitest/config';
import { storybookTest } from '@storybook/addon-vitest/vitest-plugin';
import { playwright } from '@vitest/browser-playwright';

// Every story is a test, with a mouse and with a finger. Without motion, so that a story
// is checked as it is when it has settled.
const still = { reducedMotion: 'reduce' } as const;

export default defineConfig({
  test: {
    projects: [
      {
        extends: true,
        plugins: [storybookTest({ configDir: path.join(import.meta.dirname, '.storybook') })],
        test: {
          name: 'storybook',
          browser: {
            enabled: true,
            headless: true,
            provider: playwright({ contextOptions: still }),
            instances: [
              { browser: 'chromium', name: 'chrome' },
              {
                browser: 'chromium',
                name: 'chrome-touch',
                viewport: { width: 412, height: 915 },
                provider: playwright({ contextOptions: { ...still, hasTouch: true, isMobile: true } }),
              },
            ],
          },
        },
      },
    ],
  },
});
