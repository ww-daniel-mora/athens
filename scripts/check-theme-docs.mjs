#!/usr/bin/env node
// Fails when the website's list of theme properties, the default theme and the app do not
// have the same properties.
import { readFileSync } from 'node:fs';
import { build } from 'esbuild';

const { outputFiles: [{ text }] } = await build({
  entryPoints: ['src/js/components/theme/themeFile.ts'], bundle: true, format: 'esm', write: false, logLevel: 'error',
});
const { themeProperties } = await import(`data:text/javascript,${encodeURIComponent(text)}`);
if (!themeProperties?.includes('--athens-page')) throw new Error('the list of the app did not load');

const places = {
  'website/src/content/docs/themes/properties.md': /^\| `(--athens-[\w-]+)` \|/gm,
  'src/cljs/athens/features/themes/impl/nameplate.css': /^ {2}(--athens-[\w-]+):/gm,
};
let bad = 0;
const report = message => { bad++; console.log(message); };
for (const [file, pattern] of Object.entries(places)) {
  const found = new Set([...readFileSync(file, 'utf8').matchAll(pattern)].map(([, name]) => name));
  themeProperties.filter(name => !found.has(name)).forEach(name => report(`${file}: ${name} is missing`));
  [...found].filter(name => !themeProperties.includes(name)).forEach(name => report(`${file}: Athens does not know ${name}`));
}
process.exit(bad ? 1 : 0);
