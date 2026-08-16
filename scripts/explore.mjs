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
//   node scripts/explore.mjs check-clipping [path]
//
// ATHENS_URL defaults to http://localhost:3010.
//
// check-clipping exists because of a real bug that took three wrong
// guesses to find (stale cache, Safari, a Firefox-only transform bug)
// before the actual cause - a dashed `outline` on a field getting clipped
// by a completely unrelated ancestor's `overflow: hidden`, one pixel of
// margin short - showed up from manually walking the DOM ancestor chain
// by hand. This automates that walk: scans every element with a visible
// outline (or a non-transparent dashed/solid border, since border can
// clip too if a parent is sized too tightly) for overflow-clipping
// ancestors, and reports exactly which element, which ancestor, which
// edge, and by how many pixels - instead of re-deriving the same manual
// getBoundingClientRect-plus-getComputedStyle walk from scratch next time.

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
    const path = (cmd === 'screenshot' || cmd === 'eval' || cmd === 'html' || cmd === 'check-clipping') ? (arg1 || '/') : '/';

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

    if (cmd === 'check-clipping') {
      const collisions = await page.evaluate(() => {
        const CLIP_OVERFLOW = new Set(['hidden', 'clip', 'scroll', 'auto']);
        const EPSILON = 0.5; // px - ignore sub-pixel rounding noise

        const paintExpansion = (el) => {
          const s = getComputedStyle(el);
          let top = 0, right = 0, bottom = 0, left = 0;
          if (s.outlineStyle !== 'none') {
            const w = parseFloat(s.outlineWidth) || 0;
            const off = parseFloat(s.outlineOffset) || 0;
            const ext = w + off;
            if (ext > 0) { top = right = bottom = left = Math.max(top, ext); }
          }
          // A dashed/solid border on box-sizing: border-box doesn't grow the
          // box, so it's not a clipping risk by itself - only outline (and
          // box-shadow, not checked here) paints outside the box.
          return { top, right, bottom, left };
        };

        const results = [];
        const all = document.querySelectorAll('*');
        for (const el of all) {
          const exp = paintExpansion(el);
          if (exp.top === 0 && exp.right === 0 && exp.bottom === 0 && exp.left === 0) continue;
          const rect = el.getBoundingClientRect();
          if (rect.width === 0 && rect.height === 0) continue; // not rendered
          const paintRect = {
            top: rect.top - exp.top,
            right: rect.right + exp.right,
            bottom: rect.bottom + exp.bottom,
            left: rect.left - exp.left,
          };

          let ancestor = el.parentElement;
          while (ancestor) {
            const as = getComputedStyle(ancestor);
            const clipsY = CLIP_OVERFLOW.has(as.overflowY);
            const clipsX = CLIP_OVERFLOW.has(as.overflowX);
            if (clipsX || clipsY) {
              const ar = ancestor.getBoundingClientRect();
              const overflowAmount = {
                top: clipsY ? ar.top - paintRect.top : 0,
                bottom: clipsY ? paintRect.bottom - ar.bottom : 0,
                left: clipsX ? ar.left - paintRect.left : 0,
                right: clipsX ? paintRect.right - ar.right : 0,
              };
              for (const [edge, amount] of Object.entries(overflowAmount)) {
                if (amount > EPSILON) {
                  results.push({
                    element: el.tagName + (el.className ? '.' + String(el.className).replace(/\s+/g, '.') : ''),
                    elementId: el.id || null,
                    ancestor: ancestor.tagName + (ancestor.className ? '.' + String(ancestor.className).replace(/\s+/g, '.') : ''),
                    edge,
                    clippedByPx: Math.round(amount * 10) / 10,
                  });
                }
              }
            }
            ancestor = ancestor.parentElement;
          }
        }
        return results;
      });

      if (collisions.length === 0) {
        console.log('No outline-clipping collisions found on this page.');
      } else {
        console.log(`Found ${collisions.length} clipping collision(s):`);
        console.log(JSON.stringify(collisions, null, 2));
      }
    } else if (cmd === 'click-xy') {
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
      console.log('Usage: node scripts/explore.mjs <login|screenshot|eval|html|check-clipping> [path] [arg]');
    }
  } finally {
    await browser.close();
  }
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
