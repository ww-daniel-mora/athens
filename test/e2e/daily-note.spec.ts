import { test } from './web-test';
import { expect } from '@playwright/test';
import { isNarrow, pageTitleLocator, waitForBoot, waitForRemoteIdle } from './utils';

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

// The header has no icons of its own: both ways to open a day are in its menu.
test('a day in the feed opens as its own page from its menu', async ({ page }) => {
    await waitForBoot(page);
    await waitForRemoteIdle(page);
    await page.goto('/');
    const day = page.locator('main .node-page').first();
    const title = (await day.locator(pageTitleLocator).innerText()).trim();
    await day.getByRole('button', { name: 'Page menu' }).click();
    await expect(page.getByRole('menuitem').first()).toHaveText('Open page');
    await expect(page.getByRole('menuitem').nth(1)).toHaveText('Open in right sidebar');
    await page.getByRole('menuitem', { name: 'Open page' }).click();

    // Only the day's own page has this list.
    await expect(page.getByText('Edited on this day')).toBeVisible();
    await expect(page.locator(pageTitleLocator).first()).toHaveText(title);
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await expect(page.getByRole('menuitem', { name: 'Open in right sidebar' })).toBeVisible();
    await expect(page.getByRole('menuitem', { name: 'Open page' })).toHaveCount(0);
});

test('Shift and a click on "Open page" opens the day in the sidebar', async ({ page }) => {
    test.skip(isNarrow(page), 'a phone has no Shift');
    await waitForBoot(page);
    await waitForRemoteIdle(page);
    await page.goto('/');
    const day = page.locator('main .node-page').first();
    const title = (await day.locator(pageTitleLocator).innerText()).trim();
    await day.getByRole('button', { name: 'Page menu' }).click();
    await page.getByRole('menuitem', { name: 'Open page' }).click({ modifiers: ['Shift'] });
    const sidebar = page.locator('#right-sidebar');
    await expect(sidebar.getByText(title).first()).toBeAttached();
    await waitForRemoteIdle(page);

    // Saved on the user's page, so take it out again.
    await sidebar.getByRole('button', { name: 'Remove from sidebar' }).first().click();
    await waitForRemoteIdle(page);
});
