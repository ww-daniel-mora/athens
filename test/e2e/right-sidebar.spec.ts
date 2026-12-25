import { test } from './web-test';
import { expect, type Page } from '@playwright/test';
import { bootWithFeatures, createPage, openCurrentPageInSidebar, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

const isPhone = (page: Page) => page.viewportSize()!.width < 768;

// Regression, two halves. The graph replaces the whole database when it loads,
// and views that did not hear of it showed an empty sidebar until something was
// written. On a phone the saved sidebar must still not cover the page on load,
// while opening something new must show the drawer.
test('a saved sidebar is there after a reload, and a phone drawer starts closed', async ({ page }) => {
    await bootWithFeatures(page, {});
    const stamp = Date.now().toString(36);
    const titles = [`sidebar reload ${stamp}`, `sidebar second ${stamp}`];
    await createPage(page, titles[0]);
    await saveLastBlockAndEnter(page, 'sidebar body text');
    await openCurrentPageInSidebar(page, titles[0]);

    await page.reload();
    if (isPhone(page)) {
        await page.getByRole('button', { name: 'Menu', exact: true }).click();
        // "Show", not "Hide": the drawer did not open by itself.
        await page.getByRole('menuitem', { name: 'Show right sidebar' }).click();
    }
    const sidebar = page.locator('#right-sidebar');
    await expect(sidebar.getByText(titles[0]).first()).toBeAttached();

    // Close the drawer by tapping the dimmed page beside it.
    if (isPhone(page)) {
        await page.touchscreen.tap(10, page.viewportSize()!.height / 2);
        await expect(sidebar).toHaveCount(0);
    }
    await createPage(page, titles[1]);
    await openCurrentPageInSidebar(page, titles[1]);

    // Saved on the user's page, so take both out again. Two buttons beside an
    // item's title are labelled "Close"; the last one removes it.
    for (const title of titles) {
        const header = sidebar.getByRole('button', { name: title, exact: true }).locator('..');
        await header.getByRole('button', { name: 'Close', exact: true }).last().click();
        await expect(sidebar.getByRole('button', { name: title, exact: true })).toHaveCount(0);
        await waitForRemoteIdle(page);
    }
});

test('sidebar items can be reordered with the mouse and with the keyboard', async ({ page }) => {
    await bootWithFeatures(page, {});
    const stamp = Date.now().toString(36);
    const titles = [`sidebar drag ${stamp}`, `sidebar drop ${stamp}`];
    const sidebar = page.locator('#right-sidebar');
    const headers = sidebar.getByRole('button', { name: new RegExp(`^sidebar (drag|drop) ${stamp}`) });
    for (const title of titles) {
        await createPage(page, title);
        await openCurrentPageInSidebar(page, title);
        // Close the drawer by tapping the dimmed page beside it.
        if (isPhone(page)) {
            await page.touchscreen.tap(10, page.viewportSize()!.height / 2);
            await expect(sidebar).toHaveCount(0);
        }
    }
    if (isPhone(page)) {
        await page.getByRole('button', { name: 'Menu', exact: true }).click();
        await page.getByRole('menuitem', { name: 'Show right sidebar' }).click();
    }
    await expect(headers).toHaveCount(2);
    const before = await headers.allInnerTexts();
    const swapped = [before[1], before[0]];

    // Close both items so that their headers are on screen together. At the
    // left end: in a narrow drawer the item's buttons cover the middle.
    for (const index of [0, 1]) {
        await headers.nth(index).click({ position: { x: 8, y: 10 } });
        await expect(headers.nth(index).locator('xpath=../..').locator('.node-page')).toHaveCount(0);
        await waitForRemoteIdle(page);
    }

    const from = (await headers.nth(1).boundingBox())!;
    const to = (await headers.nth(0).boundingBox())!;
    await page.mouse.move(from.x + 8, from.y + from.height / 2);
    await page.mouse.down();
    await page.mouse.move(to.x + 8, to.y + 2, { steps: 20 });
    await page.mouse.up();
    await expect(headers).toHaveText(swapped);
    await waitForRemoteIdle(page);

    // Shown only while it has focus; it is the keyboard's way to drag.
    const handle = sidebar.getByRole('button', { name: `Reorder ${swapped[1]}`, exact: true });
    await handle.focus();
    await page.keyboard.press('Space');
    await expect(handle).toHaveAttribute('aria-pressed', 'true');
    await page.keyboard.press('ArrowUp');
    // The announcement follows the move, so the drop lands on the new place.
    // Over the other item, not merely over itself, which it is from the start.
    await expect(page.getByRole('status').filter({ hasText: /item (\S+) was moved over droppable area (?!\1\b)/ }))
        .toBeAttached();
    await page.keyboard.press('Space');
    await expect(headers).toHaveText(before);
    await waitForRemoteIdle(page);

    for (const title of titles) {
        const header = sidebar.getByRole('button', { name: title, exact: true }).locator('..');
        await header.getByRole('button', { name: 'Close', exact: true }).last().click();
        await expect(sidebar.getByRole('button', { name: title, exact: true })).toHaveCount(0);
        await waitForRemoteIdle(page);
    }
});
