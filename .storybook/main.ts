import path from 'node:path';
import { defineMain } from '@storybook/react-vite/node';

export default defineMain({
  stories: ['../src/js/components/**/*.stories.tsx'],
  addons: ['@storybook/addon-docs', '@storybook/addon-a11y', '@storybook/addon-themes', '@storybook/addon-vitest'],
  framework: '@storybook/react-vite',
  core: { disableTelemetry: true },
  // Chakra names its own Storybook, which would be loaded from its site.
  refs: { '@chakra-ui/react': { disable: true } },
  // The alias that babel.config.js has.
  viteFinal: config => ({
    ...config,
    resolve: {
      ...config.resolve,
      alias: { ...config.resolve?.alias, '@': path.resolve(import.meta.dirname, '../src/js/components') },
    },
  }),
});
