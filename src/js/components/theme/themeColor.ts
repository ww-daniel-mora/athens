import { semanticTokensV2Shape } from './rawSemanticTokens';

/**
 * Colours the browser's own bars to match the app. The theme is an in-app
 * toggle that need not match the OS scheme, so a `prefers-color-scheme` media
 * query on the meta tag would be wrong; the tag is rewritten instead.
 */
export const setThemeColor = (isDark: boolean) => {
  const floor = semanticTokensV2Shape.colors['background.floor'];
  const meta = document.querySelector('meta[name="theme-color"]');
  if (meta) meta.setAttribute('content', isDark ? floor._dark : floor.default);
};
