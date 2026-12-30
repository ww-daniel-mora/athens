#!/usr/bin/env node
// Fails on a button or menu entry that says "Save". What you change in Athens counts at once,
// so such a button beside it makes people doubt which of their changes it is for.
import { readFileSync, globSync } from 'node:fs';

// The words of a label: a string of their own, or the text of an element.
const LABEL = /(["'`])Save(?: [^"'`\n]*)?\1|>\s*Save(?: [^<{\n]*)?\s*(?=[<{\n])/g;
const problems = globSync('src/{cljs,js}/**/*.{cljs,tsx}').flatMap(file => {
  // Without comment lines, but with their line breaks, so line numbers stay right.
  const text = readFileSync(file, 'utf8').replace(/^[ \t]*(;|\/\/|\*).*$/gm, '');
  return [...text.matchAll(LABEL)].map(({ index, 0: label }) =>
    `${file}:${text.slice(0, index + label.search(/Save/)).split('\n').length}: ${label.replace(/^>?\s+/, '').trim()}: see "Changes" in ATHENS_DESIGN_LANGUAGE.md`);
});
problems.forEach(p => console.log(p));
process.exit(problems.length ? 1 : 0);
