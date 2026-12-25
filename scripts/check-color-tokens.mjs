#!/usr/bin/env node
// Fails when a color prop names a token the theme does not have. Chakra passes
// an unknown name through as CSS, the browser drops it, and the text just has
// the wrong color.
import { build } from 'esbuild';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

const root = process.cwd();
const dir = mkdtempSync(path.join(tmpdir(), 'athens-theme-'));
const outfile = path.join(dir, 'theme.mjs');
let theme;
try {
  await build({ entryPoints: ['src/js/theme/theme.js'], bundle: true, format: 'esm', platform: 'node', outfile,
    logLevel: 'error', define: { 'process.env.NODE_ENV': '"production"' },
    banner: { js: "import { createRequire } from 'node:module'; const require = createRequire(import.meta.url);" } });
  ({ theme } = await import(outfile));
} finally {
  rmSync(dir, { recursive: true });
}
const known = theme.tokens.categoryMap.get('colors');
if (!known?.has('foreground.primary')) throw new Error('the theme did not load');

// color, bg, borderColor, ... in TSX (color="a.b", color: 'a.b') and CLJS (:color "a.b").
const PROP = /(?:^|[\s:{('"])(color|bg|background|backgroundColor|fill|stroke|border\w*Color|outlineColor)["']?\s*[=:]?\s*\{?\s*["']([a-z][\w-]*(?:\.[\w-]+)+)["']/g;
const files = execFileSync('git', ['ls-files', '-co', '--exclude-standard', 'src/js', 'src/cljs'], { cwd: root, encoding: 'utf8' })
  .split('\n').filter(f => /\.(tsx|jsx?|ts|cljs)$/.test(f));
let checked = 0, bad = 0;
for (const file of files) {
  readFileSync(file, 'utf8').split('\n').forEach((line, i) => {
    for (const [, prop, token] of line.matchAll(PROP)) {
      checked++;
      if (!known.has(token)) { bad++; console.log(`${file}:${i + 1}: ${prop} "${token}" is not a color token`); }
    }
  });
}
if (checked < 100) throw new Error(`only ${checked} color props found; the pattern no longer fits the code`);
process.exit(bad ? 1 : 0);
