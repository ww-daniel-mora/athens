#!/usr/bin/env node
import { chromium } from 'playwright';

const baseUrl = process.argv[2];
if (!baseUrl) process.exit(2);
const browser = await chromium.launch({ headless: true });
const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
const errors = [];
page.on('console', message => { if (message.type() === 'error') errors.push(message.text()); });
const credentials = { email: 'sidebar-diagnostic@athens.test', password: 'sidebar-diagnostic-password', 'display-name': 'Sidebar Diagnostic' };
const csrfHeaders = { 'X-Requested-With': 'XMLHttpRequest' };
const bootstrap = await page.request.post(new URL('/api/v1/auth/bootstrap', baseUrl).toString(), { data: credentials, headers: csrfHeaders });
if (!bootstrap.ok()) await page.request.post(new URL('/api/v1/auth/login', baseUrl).toString(), { data: { email: credentials.email, password: credentials.password }, headers: csrfHeaders });
await page.goto(baseUrl);
await page.locator('[data-athens-ready="true"]').waitFor();
await page.locator('[aria-label="Show navigation"]').first().click();
const result = await page.evaluate(async () => {
  const label = 'Find or Create a Page';
  const find = () => [...document.querySelectorAll('button')].find(node => node.textContent?.includes(label));
  let previous = find();
  let replacements = 0;
  let removals = 0;
  const boxes = [];
  const observer = new MutationObserver(records => {
    for (const record of records) {
      for (const node of record.removedNodes) {
        if (node === previous || (node instanceof Element && node.contains(previous))) removals += 1;
      }
    }
  });
  observer.observe(document.body, { childList: true, subtree: true });
  for (let i = 0; i < 50; i += 1) {
    await new Promise(resolve => setTimeout(resolve, 100));
    const current = find();
    if (current !== previous) replacements += 1;
    previous = current;
    const box = current?.getBoundingClientRect();
    boxes.push(box ? [box.x, box.y, box.width, box.height] : null);
  }
  observer.disconnect();
  return { replacements, removals, boxes, html: previous?.parentElement?.outerHTML };
});
console.log(JSON.stringify({ result, errors }, null, 2));
await browser.close();
