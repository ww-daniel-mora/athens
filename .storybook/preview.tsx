import * as React from 'react';
import { ChakraProvider } from '@chakra-ui/react';
import { definePreview } from '@storybook/react-vite';
import addonA11y from '@storybook/addon-a11y';
import addonDocs from '@storybook/addon-docs';
import addonThemes, { withThemeByClassName } from '@storybook/addon-themes';
import { theme } from '../src/js/theme/theme';
import { readTheme, showThemes } from '../src/js/components/theme/themeFile';
import nameplate from '../src/cljs/athens/features/themes/impl/nameplate.css?raw';
import '../resources/public/css/fonts.css';

showThemes([readTheme(nameplate)]);

export default definePreview({
  addons: [addonDocs(), addonA11y(), addonThemes()],
  tags: ['autodocs'],
  parameters: {
    // A story that fails a check of accessibility fails as a test.
    a11y: { test: 'error' },
  },
  decorators: [
    Story => <ChakraProvider value={theme}><Story /></ChakraProvider>,
    withThemeByClassName({ themes: { light: 'light', dark: 'dark' }, defaultTheme: 'light' }),
  ],
});
