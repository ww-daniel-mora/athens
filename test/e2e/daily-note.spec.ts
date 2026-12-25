import { test } from './web-test';
import { expect } from '@playwright/test';
import { waitForBoot, waitForRemoteIdle } from './utils';

// Regression: on boot the router and the daily notes view both ask for today,
// the second before the first's page exists, and the note got two empty blocks.
// Asking twice in one tick is that race without the luck.
test('asking twice for a missing daily note creates it with one block', async ({ page }) => {
    await waitForBoot(page);
    await waitForRemoteIdle(page);
    // A day nothing else has made, also on a retry against the same backend.
    const year = 2100 + Math.floor(Math.random() * 800);
    const day = { uid: `03-03-${year}`, title: `March 3, ${year}` };
    await page.evaluate(({ uid, title }) => {
        const w = window as any;
        const { keyword, PersistentHashMap, PersistentVector } = w.cljs.core;
        const payload = PersistentHashMap.fromArrays([keyword('uid'), keyword('title')], [uid, title]);
        const event = PersistentVector.fromArray([keyword('daily-note', 'ensure-day'), payload], true);
        w.re_frame.core.dispatch(event);
        w.re_frame.core.dispatch(event);
    }, day);

    const blocks = () => page.evaluate(title => (window as any).__ATHENS_BEHAVIOR__.snapshot('')
        .find((p: any) => p.title === title)?.children.length, day.title);
    await expect.poll(blocks).toBeGreaterThan(0);
    await waitForRemoteIdle(page);
    expect(await blocks()).toBe(1);
});
