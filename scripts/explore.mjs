#!/usr/bin/env node
// Ad-hoc live-instance exploration tool - screenshots and in-page JS eval
// against a real, logged-in session, for debugging things a static
// screenshot from the user can't answer (actual property values, hover
// states, click-through flows). NOT part of the test/e2e suite - this
// drives the real deployed instance with real data, not an isolated
// fixture backend.
//
// Auth state is cached in scripts/.explore-auth.json (gitignored) so
// repeated calls don't need to re-login. Delete that file to force a
// fresh login.
//
// Usage:
//   ATHENS_EMAIL=... ATHENS_PASSWORD=... node scripts/explore.mjs login
//   node scripts/explore.mjs screenshot [path] [outfile.png]
//   node scripts/explore.mjs eval [path] '<js expression>'
//   node scripts/explore.mjs html [path]
//
// ATHENS_URL defaults to http://localhost:3010.

import { chromium } from 'playwright';
import { fileURLToPath } from 'url';
import { dirname, join } from 'path';
import { existsSync, mkdirSync } from 'fs';

const __dirname = dirname(fileURLToPath(import.meta.url));
const BASE_URL = process.env.ATHENS_URL || 'http://localhost:3010';
const AUTH_STATE_PATH = join(__dirname, '.explore-auth.json');
const SCREENSHOT_DIR = join(__dirname, '.explore-screenshots');

async function login(browser) {
  const email = process.env.ATHENS_EMAIL;
  const password = process.env.ATHENS_PASSWORD;
  if (!email || !password) {
    throw new Error('Set ATHENS_EMAIL and ATHENS_PASSWORD to log in (first run only - cached after).');
  }
  const context = await browser.newContext();
  const page = await context.newPage();
  await page.goto(BASE_URL);
  await page.locator('input[type="email"]').fill(email);
  await page.locator('input[type="password"]').fill(password);
  await page.getByRole('button', { name: 'Log in' }).click();
  // Wait for the auth page to be replaced by the real app shell.
  await page.waitForSelector('input[type="email"]', { state: 'detached', timeout: 15000 });
  await context.storageState({ path: AUTH_STATE_PATH });
  await page.close();
  console.log('Logged in, session cached at', AUTH_STATE_PATH);
  return context;
}

async function getContext(browser) {
  if (existsSync(AUTH_STATE_PATH)) {
    return browser.newContext({ storageState: AUTH_STATE_PATH });
  }
  return login(browser);
}

async function main() {
  const [, , cmd, arg1, arg2] = process.argv;
  const browser = await chromium.launch();

  try {
    if (cmd === 'login') {
      await login(browser);
      return;
    }

    let context = await getContext(browser);
    let page = await context.newPage();
    const path = (cmd === 'screenshot' || cmd === 'eval' || cmd === 'html') ? (arg1 || '/') : '/';

    const gotoAndWaitReady = async () => {
      await page.goto(BASE_URL + path, { waitUntil: 'networkidle' });
      // athens.views/main stamps this once :boot/ready? flips true - the
      // app's own purpose-built readiness signal, more reliable than
      // networkidle for a SPA that keeps a WS connection open (see
      // athens/views.cljs).
      await page.waitForSelector('[data-athens-ready="true"]', { timeout: 15000 }).catch(() => {});
    };
    await gotoAndWaitReady();

    // Cached session might be stale (expired/invalidated, e.g. after a
    // redeploy recreates the container) - if we land back on the login
    // form, re-authenticate once and retry.
    if (await page.locator('input[type="email"]').count() > 0) {
      await page.close();
      await context.close();
      context = await login(browser);
      page = await context.newPage();
      await gotoAndWaitReady();
    }

    if (cmd === 'click-xy') {
      const [x, y] = arg2.split(',').map(Number);
      await page.mouse.click(x, y);
      await page.waitForTimeout(500);
      mkdirSync(SCREENSHOT_DIR, { recursive: true });
      const outPath = join(SCREENSHOT_DIR, `click-${Date.now()}.png`);
      await page.screenshot({ path: outPath, fullPage: true });
      console.log('Clicked, saved', outPath);
    } else if (cmd === 'screenshot') {
      mkdirSync(SCREENSHOT_DIR, { recursive: true });
      const out = arg2 || join(SCREENSHOT_DIR, `shot-${Date.now()}.png`);
      const outPath = out.startsWith('/') ? out : join(SCREENSHOT_DIR, out);
      await page.screenshot({ path: outPath, fullPage: true });
      console.log('Saved', outPath);
    } else if (cmd === 'eval') {
      const expr = arg2;
      if (!expr) throw new Error('Usage: eval <path> "<js expression>"');
      const result = await page.evaluate(expr);
      console.log(JSON.stringify(result, null, 2));
    } else if (cmd === 'html') {
      console.log(await page.content());
    } else {
      console.log('Usage: node scripts/explore.mjs <login|screenshot|eval|html> [path] [arg]');
    }
  } finally {
    await browser.close();
  }
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
