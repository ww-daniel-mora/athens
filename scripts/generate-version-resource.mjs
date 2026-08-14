#!/usr/bin/env node
// Bakes package.json's version into a plain-text resource bundled into the
// backend uberjar - the deployed jar has no access to package.json at
// runtime (athens.dockerfile only copies the built jar and run script, not
// the repo), so athens.self-hosted.version/current has nothing else to
// read. resources/ is already a classpath root (deps.edn's :paths), so
// this file is resolvable via (io/resource "athens-version.txt") once the
// jar is built.
//
// Usage: node scripts/generate-version-resource.mjs

import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const repoRoot = join(dirname(fileURLToPath(import.meta.url)), '..');
const { version } = JSON.parse(readFileSync(join(repoRoot, 'package.json'), 'utf8'));

if (!version) {
  console.error('generate-version-resource: package.json has no "version" field');
  process.exit(1);
}

const outPath = join(repoRoot, 'resources', 'athens-version.txt');
writeFileSync(outPath, version);
console.log(`generate-version-resource: wrote ${version} to resources/athens-version.txt`);
