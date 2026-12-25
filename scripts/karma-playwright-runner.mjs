#!/usr/bin/env node

import { spawn } from 'node:child_process';
import { createServer } from 'node:net';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const karmaBin = path.join(repoRoot, 'node_modules', '.bin', 'karma');

async function findAvailablePort() {
  const server = createServer();
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });
  const { port } = server.address();
  await new Promise((resolve, reject) => server.close((error) => error ? reject(error) : resolve()));
  return port;
}

const karmaPort = await findAvailablePort();
const karmaUrl = `http://127.0.0.1:${karmaPort}/`;

const karma = spawn(karmaBin, ['start', '--single-run', '--port', String(karmaPort)], {
  cwd: repoRoot,
  env: process.env,
  stdio: ['ignore', 'pipe', 'pipe'],
});

karma.stdout.pipe(process.stdout);
karma.stderr.pipe(process.stderr);

let karmaExit;
const karmaDone = new Promise((resolve) => {
  karma.once('exit', (code, signal) => {
    karmaExit = { code, signal };
    resolve(karmaExit);
  });
});

async function waitForKarma() {
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    if (karmaExit) {
      throw new Error(`Karma exited before capture (${JSON.stringify(karmaExit)})`);
    }
    try {
      // A request that arrives while Karma is starting may never be answered.
      const response = await fetch(karmaUrl, { signal: AbortSignal.timeout(2_000) });
      if (response.ok) return;
    } catch (_error) {
      // The server is still starting.
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  throw new Error(`Timed out waiting for Karma to listen at ${karmaUrl}`);
}

let browser;
try {
  await waitForKarma();
  browser = await chromium.launch({ headless: true });
  const page = await browser.newPage();
  await page.goto(`${karmaUrl}?id=playwright`, {
    waitUntil: 'domcontentloaded',
    timeout: 30_000,
  });

  let suiteTimeout;
  const timedOut = new Promise((_, reject) => {
    suiteTimeout = setTimeout(
      () => reject(new Error('Timed out waiting for the Karma suite to finish')),
      120_000,
    );
  });
  const result = await Promise.race([
    karmaDone,
    timedOut,
  ]);
  clearTimeout(suiteTimeout);

  if (result.code !== 0) {
    throw new Error(`Karma failed (${JSON.stringify(result)})`);
  }
} catch (error) {
  if (!karmaExit) karma.kill('SIGTERM');
  console.error(error);
  process.exitCode = 1;
} finally {
  await browser?.close();
}
