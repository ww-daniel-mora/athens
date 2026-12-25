import * as os from 'os';
import { expect, Page } from '@playwright/test';
import { test } from '../e2e/web-test';
import { bootWithFeatures, csrfHeaders, waitForRemoteIdle } from '../e2e/utils';

// Times, on a Pixel 7 with the processor slowed 4 times and a slow-4G network:
//
// - from navigating to a page of 500 blocks until a block takes typing,
// - from a keystroke in that page until the frame that shows it.
//
// It also prints what the client's script cost each load. Run it against a
// release build: see playwright.perf.config.ts. Chrome's network throttling
// covers HTTP requests. It may not slow the graph's WebSocket, so the graph can
// arrive sooner here than over a real slow-4G link.

const BLOCKS = 500;
const RUNS = 5;
const KEYS = 50;

// The "Slow 4G" preset of Chrome's developer tools, in bytes per second.
const SLOW_4G = { offline: false, latency: 562.5, downloadThroughput: 180_000, uploadThroughput: 84_375 };

const median = (values: number[]) => percentile(values, 0.5);
const percentile = (values: number[], p: number) =>
    [...values].sort((a, b) => a - b)[Math.min(values.length - 1, Math.floor(values.length * p))];

// A page of BLOCKS blocks, sent as one edit. The body is EDN: the server reads
// the operation names as keywords only from that or Transit.
const seed = async (page: Page, title: string) => {
    const uid = (i: number) => `perf-${Date.now().toString(36)}-${i}`;
    const op = (type: string, args: string) => `{:op/type :${type} :op/atomic? true :op/args {${args}}}`;
    const ops = [op('page/new', `:page/title "${title}"`)];
    for (let i = 0; i < BLOCKS; i++) {
        const id = uid(i);
        ops.push(op('block/new', `:block/uid "${id}" :block/position {:page/title "${title}" :relation :last}`));
        ops.push(op('block/save', `:block/uid "${id}" :block/string "block ${i} of a long page, with a [[link]] in it"`));
    }
    const response = await page.request.post('/api/v1/ops', {
        headers: { ...csrfHeaders, 'Content-Type': 'application/edn' },
        data: Buffer.from(`{:op/type :composite/consequence :op/atomic? false :op/trigger {} :op/consequences [${ops.join(' ')}]}`),
        timeout: 120_000,
    });
    const answer = await response.text();
    expect(response.ok() && !answer.includes('rejected'), answer.slice(0, 500)).toBe(true);
};

const throttle = async (page: Page) => {
    const cdp = await page.context().newCDPSession(page);
    await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });
    await cdp.send('Network.enable');
    await cdp.send('Network.emulateNetworkConditions', SLOW_4G);
    return cdp;
};

test('phone performance', async ({ page }) => {
    const loadBefore = os.loadavg()[0];
    await bootWithFeatures(page, {});
    const title = `perf ${Date.now().toString(36)}`;
    await seed(page, title);
    const url = `/#/page-t/${encodeURIComponent(title)}`;
    await page.goto(url);
    await page.reload();
    await expect(page.locator('.block-container')).toHaveCount(BLOCKS, { timeout: 60_000 });
    await waitForRemoteIdle(page);

    const cdp = await throttle(page);
    const first = page.locator('.block-container .block-content').first();
    const editor = page.locator('textarea.block-input-textarea:focus');

    // Milliseconds from the start of the navigation until a block has the
    // caret, tapping it as soon as it is on screen.
    const load = async (emptyCache: boolean) => {
        await page.goto('about:blank');
        if (emptyCache) await cdp.send('Network.clearBrowserCache');
        await page.goto(url, { waitUntil: 'commit' });
        await page.locator('[data-athens-ready="true"]').waitFor({ timeout: 120_000 });
        await first.waitFor({ timeout: 120_000 });
        const shown = await page.evaluate(() => performance.now());
        await first.tap();
        await editor.waitFor({ timeout: 60_000 });
        const editable = await page.evaluate(() => performance.now());
        const script = await page.evaluate(() => {
            const entry = performance.getEntriesByType('resource')
                .find(e => e.name.endsWith('/js/compiled/app.js')) as PerformanceResourceTiming;
            return { bytes: entry.transferSize, arrived: entry.responseEnd };
        });
        return { shown, editable, script };
    };

    const cold = [];
    const warm = [];
    for (let i = 0; i < RUNS; i++) {
        cold.push(await load(true));
        warm.push(await load(false));
    }

    // A keystroke, from the key event until a task that follows the next frame.
    await page.evaluate(() => {
        const w = window as any;
        w.__delays = [];
        addEventListener('keydown', event => {
            requestAnimationFrame(() => setTimeout(() => w.__delays.push(performance.now() - event.timeStamp)));
        }, true);
    });
    await editor.evaluate((el: HTMLTextAreaElement) => el.setSelectionRange(el.value.length, el.value.length));
    for (let i = 1; i <= KEYS; i++) {
        await page.keyboard.press('a');
        await page.waitForFunction(n => (window as any).__delays.length === n, i);
    }
    await expect(editor).toHaveValue(new RegExp(`a{${KEYS}}$`));
    const delays: number[] = await page.evaluate(() => (window as any).__delays);

    const summary = (values: number[]) =>
        `median ${Math.round(median(values))} ms, range ${Math.round(Math.min(...values))} to ${Math.round(Math.max(...values))} ms`;
    const script = (loads: { script: { bytes: number, arrived: number } }[]) =>
        `${median(loads.map(l => l.script.bytes))} bytes transferred, ${summary(loads.map(l => l.script.arrived))}`;
    console.log([
        `${BLOCKS} blocks, ${RUNS} loads of each kind, CPU 4x slower, slow 4G`,
        `this machine's load: ${loadBefore.toFixed(2)} before, ${os.loadavg()[0].toFixed(2)} after`,
        `empty cache, first block on screen: ${summary(cold.map(l => l.shown))}`,
        `empty cache, first block editable:  ${summary(cold.map(l => l.editable))}`,
        `cache kept, first block on screen:  ${summary(warm.map(l => l.shown))}`,
        `cache kept, first block editable:   ${summary(warm.map(l => l.editable))}`,
        `empty cache, app.js has arrived:    ${script(cold)}`,
        `cache kept, app.js has arrived:     ${script(warm)}`,
        `keystroke to paint (${KEYS} keys):       median ${Math.round(median(delays))} ms, 95th percentile ${Math.round(percentile(delays, 0.95))} ms, max ${Math.round(Math.max(...delays))} ms`,
    ].join('\n'));
});
