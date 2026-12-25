#!/usr/bin/env node
// Static guard against a second, distinct Chakra v2->v3 bug class from the
// one check-css-prop-selectors.mjs covers: a v2-only *prop name* (isActive,
// spacing, colorScheme, rightIcon/leftIcon, IconButton's icon prop, ...)
// passed to a *raw* Chakra component. Chakra v3 doesn't warn on unrecognized
// props - it silently drops them, so these produce no build error and no
// console warning, only a UI that's quietly missing a highlight/icon/gap.
//
// This exact bug class caused two live-reported regressions
// (search-palette ArrowDown never highlighting the selected result, a
// table row's edit icon never rendering at all) that sat undetected for 13
// days after the Chakra v2->v3 migration (see MODERNIZATION_LEARNINGS.md's
// Phase G entry - both files were "never touched by any earlier Phase G
// pass"). A follow-up sweep for the same pattern found 7 more live
// instances across other files nobody had reason to revisit either. See
// this script's git history / the commit that added it for the full list.
//
// Deliberately scoped to *raw* Chakra components only (imported directly
// from "@chakra-ui/react"), not this codebase's own custom components under
// src/js/components/ (Container, AutocompleteButton, Toggle, RightSidebar,
// SimpleSwitch, Confirmation, ...) - those already, correctly, keep v2-
// sounding prop names (isActive, isOpen, isChecked) as their own stable
// external API and translate internally to real v3 mechanisms (data-active,
// open/onOpenChange, checked/onCheckedChange). Flagging those would be
// noise, not signal - the bug is passing these names to Chakra itself, not
// the names existing at all.
//
// Usage: node scripts/check-chakra-v2-props.mjs
// Exit 0 with no output if clean; exit 1 with a list of offending
// file:line:prop locations otherwise.
//
// Known limitation: the .cljs scan is regex/brace-depth based, not a real
// reader - it won't see through reader macros, multi-arity defns splitting
// a call across an unusual shape, or Dialog/Menu/etc.'s `(.-Root X)`-style
// interop calls (those already correctly use v3-native open/onOpenChange
// everywhere in this codebase, confirmed by direct read at the time this
// script was written - not a gap this script needs to cover today, but a
// real one if that ever changes without a matching update here).

import { parse } from '@babel/parser';
import traverseModule from '@babel/traverse';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { execSync } from 'node:child_process';

const traverse = traverseModule.default ?? traverseModule;
const repoRoot = path.dirname(path.dirname(fileURLToPath(import.meta.url)));

// key -> null means "always a bug on a raw Chakra component"; key -> [set of
// component names] means "only a bug on these specific raw components" (icon
// is legitimate on plenty of non-Button things - Icon itself, e.g. - it's
// only IconButton that dropped it as a prop in v3).
const BANNED_PROPS = {
  spacing: null,
  isActive: null,
  isOpen: null,
  onClose: null,
  isChecked: null,
  isDisabled: null,
  isLoading: null,
  isInvalid: null,
  isRequired: null,
  isReadOnly: null,
  colorScheme: null,
  rightIcon: null,
  leftIcon: null,
  icon: ['IconButton'],
};

const violations = [];

// ---- .cljs / .cljc ----

const cljsFiles = execSync('git ls-files "src/cljs/**/*.cljs" "src/cljs/**/*.cljc"', { cwd: repoRoot, encoding: 'utf8' })
  .split('\n')
  .filter(Boolean);

const extractRawChakraSymbols = (source) => {
  const match = source.match(/"@chakra-ui\/react"\s*:refer\s*\[([^\]]*)\]/);
  if (!match) return new Set();
  return new Set(match[1].split(/\s+/).filter(Boolean));
};

// Finds the text of the {...} props map starting at openBraceIdx (which must
// point at the opening `{`), via a simple brace-depth walk - good enough for
// prop maps in practice, not a real reader.
const extractPropsMapText = (source, openBraceIdx) => {
  let depth = 0;
  for (let i = openBraceIdx; i < source.length; i++) {
    if (source[i] === '{') depth++;
    else if (source[i] === '}') {
      depth--;
      if (depth === 0) return source.slice(openBraceIdx, i + 1);
    }
  }
  return source.slice(openBraceIdx);
};

for (const relPath of cljsFiles) {
  const absPath = path.join(repoRoot, relPath);
  const source = readFileSync(absPath, 'utf8');
  const rawChakraSymbols = extractRawChakraSymbols(source);
  if (rawChakraSymbols.size === 0) continue;

  const callRegex = /\[:>\s+([A-Za-z][\w.]*)\s*\{/g;
  let m;
  while ((m = callRegex.exec(source)) !== null) {
    const componentName = m[1];
    if (!rawChakraSymbols.has(componentName)) continue;
    const openBraceIdx = m.index + m[0].length - 1;
    const propsText = extractPropsMapText(source, openBraceIdx);
    for (const [prop, allowedComponents] of Object.entries(BANNED_PROPS)) {
      if (allowedComponents && !allowedComponents.includes(componentName)) continue;
      const propKeyRegex = new RegExp(`:${prop}\\b`);
      const propMatch = propsText.match(propKeyRegex);
      if (propMatch) {
        const line = source.slice(0, openBraceIdx + propMatch.index).split('\n').length;
        violations.push({ file: relPath, line, key: `:${prop}`, component: componentName });
      }
    }
  }
}

// ---- .tsx / .ts under src/js/components/ ----

const tsxFiles = execSync('git ls-files "src/js/**/*.tsx" "src/js/**/*.ts"', { cwd: repoRoot, encoding: 'utf8' })
  .split('\n')
  .filter(Boolean);

for (const relPath of tsxFiles) {
  const absPath = path.join(repoRoot, relPath);
  const source = readFileSync(absPath, 'utf8');
  if (!source.includes('@chakra-ui/react')) continue;

  let ast;
  try {
    ast = parse(source, { sourceType: 'module', plugins: ['jsx', 'typescript'] });
  } catch {
    continue;
  }

  const rawChakraNames = new Set();
  traverse(ast, {
    ImportDeclaration(nodePath) {
      if (nodePath.node.source.value !== '@chakra-ui/react') return;
      for (const spec of nodePath.node.specifiers) {
        if (spec.type === 'ImportSpecifier') rawChakraNames.add(spec.local.name);
      }
    },
  });
  if (rawChakraNames.size === 0) continue;

  traverse(ast, {
    JSXOpeningElement(nodePath) {
      const nameNode = nodePath.node.name;
      if (nameNode.type !== 'JSXIdentifier') return;
      const componentName = nameNode.name;
      if (!rawChakraNames.has(componentName)) return;
      for (const attr of nodePath.node.attributes) {
        if (attr.type !== 'JSXAttribute' || attr.name.type !== 'JSXIdentifier') continue;
        const prop = attr.name.name;
        if (!(prop in BANNED_PROPS)) continue;
        const allowedComponents = BANNED_PROPS[prop];
        if (allowedComponents && !allowedComponents.includes(componentName)) continue;
        violations.push({ file: relPath, line: attr.loc.start.line, key: prop, component: componentName });
      }
    },
  });
}

// A `slots` list in the theme replaces Chakra's own by position, and the parts
// pushed out of it render without a class, so without any of their styles.
readFileSync(path.join(repoRoot, 'src/js/theme/theme.js'), 'utf8').split('\n').forEach((text, i) => {
  if (/\bslots\s*:/.test(text.replace(/\/\/.*/, ''))) {
    violations.push({ file: 'src/js/theme/theme.js', line: i + 1, key: 'slots', component: 'a slot recipe (leave it out)' });
  }
});

if (violations.length > 0) {
  console.error(`FAIL: ${violations.length} Chakra v2-only prop(s) found on raw v3 components (silently no-op, see script header):\n`);
  for (const v of violations) {
    console.error(`  ${v.file}:${v.line}  ${v.key} on <${v.component}>`);
  }
  console.error('\nFix: use the v3 equivalent (gap not spacing, colorPalette not colorScheme, data-active not isActive, a child not rightIcon/leftIcon/icon), or if this really is a custom component with its own prop contract, make sure it is NOT imported from "@chakra-ui/react" directly.');
  process.exit(1);
}

console.log('PASS: no Chakra v2-only prop names found on raw v3 components.');
