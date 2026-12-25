import { test } from './web-test';
import { expect, type Page } from '@playwright/test';
import { bootWithFeatures, createPage, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

const isPhone = (page: Page) => page.viewportSize()!.width < 768;

// Waits for the item to be on screen before waiting for the server: the menu
// click is handled asynchronously, so the queue can still look idle.
const openCurrentPageInSidebar = async (page: Page, title: string) => {
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Open in Sidebar' }).click();
    await expect(page.locator('#right-sidebar').getByText(title).first()).toBeAttached();
    await waitForRemoteIdle(page);
};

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
