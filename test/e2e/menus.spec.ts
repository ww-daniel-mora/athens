import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, isNarrow, saveLastBlock, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';
import { chooseInAccountMenu, openAccountMenu, openLeftSidebar } from './state-utils';

// The left menu has the ways around the graph, the line at the top has what is about the page.

const stamp = () => Date.now().toString(36);

test('the account menu has settings, the theme and help', async ({ page }) => {
    await bootWithFeatures(page);
    await openAccountMenu(page);
    await expect(page.getByRole('menuitem', { name: 'Report a problem' })).toHaveAttribute('href', /issues\/new/);
    await expect(page.getByRole('menuitem', { name: /What is new/ })).toHaveAttribute('href', /CHANGELOG/);
    await page.keyboard.press('Escape');

    await chooseInAccountMenu(page, /^Dark theme/);
    await expect(page.locator('body')).toHaveClass(/\bis-theme-dark\b/);
    await chooseInAccountMenu(page, /^Dark theme/);
    await expect(page.locator('body')).not.toHaveClass(/\bis-theme-dark\b/);

    await chooseInAccountMenu(page, /^Help/);
    await expect(page.getByRole('dialog').filter({ hasText: 'Help' })).toBeVisible();
});

test('the line at the top has the name and the menu of a page whose title is scrolled away', async ({ page }) => {
    const title = `a page with quite a long title ${stamp()}`;
    await bootWithFeatures(page);
    await createPage(page, title);
    for (let i = 0; i < 6; i++) await saveLastBlockAndEnter(page, `row ${i} ${'word '.repeat(60)}`);
    await saveLastBlock(page, 'end');
    const toolbar = page.locator('.toolbar');
    await page.locator('#main-layout').evaluate(e => e.scrollTo(0, 0));
    await expect(toolbar.getByText(title)).toBeHidden();

    await page.locator('#main-layout').evaluate(e => e.scrollTo(0, e.scrollHeight));
    await expect(toolbar.getByText(title)).toBeVisible();
    await toolbar.getByRole('button', { name: 'Page menu' }).click();
    await page.getByRole('menuitem', { name: 'Open in Sidebar' }).click();
    const sidebar = page.locator('#right-sidebar');
    await expect(sidebar.getByRole('button', { name: title, exact: true })).toBeVisible();
    // Saved on the user's page, so take it out again.
    await sidebar.getByRole('button', { name: 'Remove from sidebar' }).click();
    await expect(sidebar.getByRole('button', { name: title, exact: true })).toHaveCount(0);
    await waitForRemoteIdle(page);
});

test('a page can be linked to from outside', async ({ page, context, browserName }) => {
    test.skip(browserName !== 'chromium', 'reading the clipboard needs a permission that only Chromium grants');
    await context.grantPermissions(['clipboard-read', 'clipboard-write']);
    const title = `link me ${stamp()}`;
    await bootWithFeatures(page);
    await createPage(page, title);
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Copy link to page' }).click();
    const link = await page.evaluate(() => navigator.clipboard.readText());
    await page.goto('about:blank');
    await page.goto(link);
    await expect(page.locator('h1.page-title').first()).toContainText(title);
});

test('the line under the name says when the connection is lost', async ({ page }) => {
    let isServerThere = true;
    await page.routeWebSocket(/.*/, ws => {
        if (isServerThere) ws.connectToServer();
        else ws.close();
    });
    await bootWithFeatures(page);
    await openLeftSidebar(page);
    const account = page.getByTestId('account-menu');
    await expect(account).not.toContainText('No connection');
    isServerThere = false;
    await page.evaluate(() => (window as any).__ATHENS_BEHAVIOR__.dropConnection());
    await expect(account).toContainText('No connection');
    isServerThere = true;
    await expect(account).not.toContainText('No connection', { timeout: 30_000 });
});

test('the notifications are in the left menu, and at the top while that is hidden', async ({ page }) => {
    test.skip(isNarrow(page), 'a phone has them in the bar at the bottom');
    await bootWithFeatures(page, { notifications: true });
    await openLeftSidebar(page);
    const bell = page.locator('.toolbar').getByRole('button', { name: /^Notifications/ });
    await expect(bell).toHaveCount(0);
    await page.getByRole('button', { name: /^Notifications/ }).click();
    await page.getByRole('button', { name: 'Close notifications' }).click();
    await page.getByRole('button', { name: 'Hide navigation' }).click();
    await expect(bell).toBeVisible();
    await page.getByRole('button', { name: 'Show navigation' }).click();
    await expect(bell).toHaveCount(0);
});
