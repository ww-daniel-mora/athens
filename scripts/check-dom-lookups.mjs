#!/usr/bin/env node
// Fails when code looks an element up by a class or id that nothing sets. The
// browser answers null, so the code takes the other branch without an error.
import { readFileSync, globSync } from 'node:fs';

const LOOKUP = /(?:closest|querySelector(?:All)?|matches)(?:<[^>]*>)?\s*\(?\s*(["'`])((?:(?!\1).)*)\1/g;
const ID = /\bid=?\{?\s*(["'`])((?:(?!\1).)*)\1/g;
const sources = globSync('{src/{cljs,cljc,js}/**/*.{cljs,cljc,ts,tsx},resources/public/index.html}')
  // Without comment lines, but with their line breaks, so line numbers stay right.
  .map(file => ({ file, text: readFileSync(file, 'utf8').replace(/^[ \t]*(;|\/\/|\*).*$/gm, '') }));

// Names in string literals: ids where an id is set, classes in any other one.
const ids = new Set();
const classes = new Set();
for (const { text } of sources) {
  for (const [, , id] of text.matchAll(ID)) ids.add(id);
  const others = text.replace(LOOKUP, ' ').replace(ID, ' ');
  for (const [, , string] of others.matchAll(/(["'`])((?:(?!\1)[^\n])*)\1/g)) {
    string.split(/\s+/).forEach(name => classes.add(name));
  }
}

const problems = [];
for (const { file, text } of sources) {
  for (const { index, 2: selector } of text.matchAll(LOOKUP)) {
    for (const [, kind, name] of selector.matchAll(/([.#])([A-Za-z][\w-]*)/g)) {
      if (!(kind === '#' ? ids : classes).has(name)) {
        problems.push(`${file}:${text.slice(0, index).split('\n').length}: nothing sets ${kind}${name}`);
      }
    }
  }
}
problems.forEach(p => console.log(p));
process.exit(problems.length ? 1 : 0);
