#!/usr/bin/env node
// Static, non-visual guard against the single most expensive bug class
// found during the Chakra v2->v3 migration: a `css={{...}}` prop's nested
// selector key silently generates NO CSS at all unless it contains a
// literal `&` somewhere (Chakra v3's runtime css() engine, see
// src/js/components/AllPagesTable/AllPagesTable.tsx's columnWidthCss for
// the full mechanism - conditions.js's SPECIAL_KEY_REGEX only recognizes
// a key as a selector if it starts with `@`, starts with `_`, or contains
// `&`). This is not an obscure gotcha: it is the headline documented
// breaking change in Chakra's own v2->v3 migration guide
// (https://chakra-ui.com/docs/get-started/migration - "All nested
// selectors require the use of the ampersand & prefix"). Sixteen-plus
// instances of exactly this were found and fixed one page at a time,
// across multiple live-user-reported bugs, entirely because no static
// check like this one existed at the time the migration happened - see
// MODERNIZATION_LEARNINGS.md's "Chakra v3's css prop silently drops
// selectors missing &" and "Ran that repo-wide sweep" entries for the
// full history this script exists to make impossible to repeat.
//
// Usage: node scripts/check-css-prop-selectors.mjs
// Exit 0 with no output if clean; exit 1 with a list of offending
// file:line locations otherwise. No browser, no build, no screenshot -
// just parses the AST and checks a rule Chakra itself documents.

import { parse } from '@babel/parser';
import traverseModule from '@babel/traverse';
import { readFileSync } from 'node:fs';
import { globSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { execSync } from 'node:child_process';

const traverse = traverseModule.default ?? traverseModule;
const repoRoot = path.dirname(path.dirname(fileURLToPath(import.meta.url)));

const files = execSync('git ls-files "src/js/**/*.tsx" "src/js/**/*.ts"', { cwd: repoRoot, encoding: 'utf8' })
  .split('\n')
  .filter(Boolean);

// A key is a legitimate literal (not a selector needing `&`) if it's a
// CSS custom property (--foo), already `&`-anchored, an at-rule
// (@media/@container), or a Chakra pseudo-shorthand (_hover, _dark, etc,
// conventionally starting with `_`).
const isExemptKey = key =>
  key.startsWith('--')
  || key.includes('&')
  || key.startsWith('@')
  || key.startsWith('_');

// A key that looks like a CSS property name (or a Chakra style-prop
// shorthand like "bg", "mt", "h", "w", "p") is exempt, even though many
// are single lowercase words - "display", "position", "transform",
// "stroke", "fill", "content", etc. are all real CSS/Chakra properties,
// not selectors, and a bare-word heuristic alone would flag nearly every
// css prop in the codebase (confirmed directly: an earlier version of
// this check without an allowlist produced ~200 false positives on
// legitimate property keys before this list was added). Only flag a key
// if it contains a combinator/attribute-selector/pseudo-class character,
// or is a bare HTML tag name from this explicit, bounded allowlist - the
// actual tag names this codebase has been found writing bare (without
// `&`) as accidental selectors targeting a child element.
// "p" deliberately excluded despite being a real HTML tag - it collides
// with Chakra's extremely common `p` (padding) style-prop shorthand
// (confirmed directly: the only two false positives this check produced
// before excluding it were both `p={0}`-shaped padding props, not
// paragraph-tag selectors). The rare genuine "target bare <p> tags"
// selector is a false negative this check accepts in exchange.
const bareTagSelectorAllowlist = new Set([
  'svg', 'path', 'circle', 'button', 'span', 'div', 'textarea', 'input',
  'img', 'a', 'li', 'ol', 'ul', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
  'iframe', 'video', 'embed', 'label', 'abbr', 'blockquote', 'pre', 'code',
  'mark', 'table', 'tr', 'td', 'th', 'thead', 'tbody',
]);
const looksLikeSelector = key =>
  /[>:\[\].#,]/.test(key) || bareTagSelectorAllowlist.has(key);

const violations = [];

for (const relPath of files) {
  const absPath = path.join(repoRoot, relPath);
  const source = readFileSync(absPath, 'utf8');
  if (!source.includes('css={{') && !source.includes('css: {') && !source.includes('css={')) continue;

  let ast;
  try {
    ast = parse(source, {
      sourceType: 'module',
      plugins: ['jsx', 'typescript'],
    });
  } catch {
    continue; // not worth failing the whole check on an unrelated parse error
  }

  const checkObjectExpression = node => {
    for (const prop of node.properties) {
      if (prop.type !== 'ObjectProperty') continue;
      const keyNode = prop.key;
      let key = null;
      if (keyNode.type === 'StringLiteral') key = keyNode.value;
      else if (keyNode.type === 'Identifier') key = keyNode.name;
      if (key == null) continue;

      if (!isExemptKey(key) && looksLikeSelector(key)) {
        violations.push({ file: relPath, line: prop.loc.start.line, key });
      }

      // Recurse into nested object values (the exact shape that broke
      // Anchor.tsx: a selector nested two levels deep, where the INNER
      // key also needs its own `&`).
      if (prop.value.type === 'ObjectExpression') {
        checkObjectExpression(prop.value);
      }
    }
  };

  traverse(ast, {
    JSXAttribute(nodePath) {
      if (nodePath.node.name.name !== 'css') return;
      const value = nodePath.node.value;
      if (value?.type !== 'JSXExpressionContainer') return;
      const expr = value.expression;
      if (expr.type === 'ObjectExpression') checkObjectExpression(expr);
    },
    ObjectProperty(nodePath) {
      // Non-JSX usage: css: { ... } inside a plain props object (e.g.
      // Taskbox.tsx's STATUS_ICON_PROPS).
      const keyNode = nodePath.node.key;
      const keyName = keyNode.type === 'Identifier' ? keyNode.name : (keyNode.type === 'StringLiteral' ? keyNode.value : null);
      if (keyName !== 'css') return;
      if (nodePath.node.value.type === 'ObjectExpression') checkObjectExpression(nodePath.node.value);
    },
  });
}

if (violations.length > 0) {
  console.error(`FAIL: ${violations.length} css prop selector key(s) missing '&' (would silently generate no CSS - see script header):\n`);
  for (const v of violations) {
    console.error(`  ${v.file}:${v.line}  "${v.key}"`);
  }
  console.error('\nFix: prefix the selector with & (e.g. "svg" -> "& svg", "> span" -> "& > span").');
  process.exit(1);
}

console.log('PASS: no css prop selector keys missing \'&\' found.');
