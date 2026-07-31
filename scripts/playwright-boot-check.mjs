#!/usr/bin/env node
/**
 * Boots a URL in headless Chromium N times (default 3) via Playwright and
 * reports console errors / uncaught page errors plus whether a given
 * selector (default the left-nav toggle) ever appears. Encapsulates the
 * repeated-by-hand verification loop used throughout dependency-upgrade
 * bisection in this repo, so a full N-run check is one process instead of
 * N manual tool round-trips.
 *
 * Must be run from inside this repo (or with cwd here) - node resolves
 * `require`/`import` relative to this file's own path, and `playwright` is
 * only installed in this repo's node_modules.
 *
 * Usage: node scripts/playwright-boot-check.mjs <url> [runs=3] [selector]
 * Exit code 0 if every run is clean (0 errors, selector appeared), else 1.
 */
import { chromium } from 'playwright';

const url = process.argv[2];
const runs = parseInt(process.argv[3] || '3', 10);
const selector = process.argv[4] || "[aria-label='Show navigation']";

if (!url) {
  console.error('usage: node scripts/playwright-boot-check.mjs <url> [runs=3] [selector]');
  process.exit(2);
}

async function runOnce(n) {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  const errors = [];
  page.on('console', (msg) => { if (msg.type() === 'error') errors.push(msg.text()); });
  page.on('pageerror', (err) => errors.push(err.message));
  try {
    await page.goto(url, { waitUntil: 'networkidle', timeout: 20000 });
  } catch (e) {
    errors.push(`goto failed: ${e.message}`);
  }
  let navAppeared = false;
  try {
    await page.waitForSelector(selector, { timeout: 15000 });
    navAppeared = true;
  } catch (e) {
    // selector never appeared - navAppeared stays false
  }
  await browser.close();
  const result = { run: n, errors: errors.length, navAppeared, errorList: errors };
  console.log(JSON.stringify(result));
  return result;
}

const results = [];
for (let i = 1; i <= runs; i++) {
  results.push(await runOnce(i));
}

const cleanRuns = results.filter((r) => r.errors === 0 && r.navAppeared).length;
const allClean = cleanRuns === runs;
console.log(JSON.stringify({ summary: allClean ? 'PASS' : 'FAIL', runs, cleanRuns }));
process.exit(allClean ? 0 : 1);
