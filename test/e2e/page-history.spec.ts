import { test } from './web-test';
import { expect, type Page } from '@playwright/test';
import { bootWithFeatures, createPage, exactBlock, isNarrow, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

const lines = (page: Page) => page.locator('.page-history .history-line');
const slider = (page: Page) => page.getByRole('slider', { name: 'Change' });
const button = (page: Page, name: string) => page.locator('.history-player').getByRole('button', { name, exact: true });

const openHistory = async (page: Page) => {
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Page history' }).click();
    await expect(page.locator('.history-player')).toBeVisible();
};

const pageWithHistory = async (page: Page) => {
    await bootWithFeatures(page, {});
    const title = `history ${Date.now().toString(36)}`;
    await createPage(page, title);
    await saveLastBlockAndEnter(page, 'Paint the wall');
    await saveLastBlockAndEnter(page, 'Order [[tiles]]');
    await waitForRemoteIdle(page);
};

test('a page is shown as it was, and brought back', async ({ page }) => {
    await pageWithHistory(page);
    await openHistory(page);
    await expect(lines(page).filter({ hasText: 'Paint the wall' })).toBeVisible();
    await expect(page.locator('.history-when')).toContainText('E2E Test');

    // To the page before the second block, by keyboard as by finger.
    await slider(page).focus();
    while (await lines(page).filter({ hasText: 'tiles' }).count()) {
        await page.keyboard.press('ArrowLeft');
        await expect(button(page, 'Restore')).toBeEnabled();
    }
    await expect(lines(page).filter({ hasText: 'Paint the wall' })).toBeVisible();
    await button(page, 'Restore').click();

    await expect(page.locator('.history-player')).toHaveCount(0);
    await expect(exactBlock(page, 'Paint the wall')).toBeVisible();
    await expect(page.locator('.block-content', { hasText: 'tiles' })).toHaveCount(0);

    // One step to undo.
    await page.getByRole('button', { name: 'Undo' }).last().click();
    await expect(page.locator('.block-content', { hasText: 'tiles' })).toBeVisible();
    await waitForRemoteIdle(page);
    await page.reload();
    await expect(page.locator('.block-content', { hasText: 'tiles' })).toBeVisible();
});

test('the edits play, with the name of who made them', async ({ page }) => {
    await pageWithHistory(page);
    await openHistory(page);
    await expect(button(page, 'Play')).toBeFocused();
    await button(page, 'Play').click();
    const cursor = page.locator('.history-cursor');
    await expect(cursor).toHaveText('E2E Test');
    // Letter by letter.
    await expect(lines(page).first()).toContainText(/^Pa?i?n?t? ?t?h?e?/);
    await expect(button(page, 'Pause')).toBeVisible();
    await button(page, 'Speed 1×').click();
    await button(page, 'Speed 2×').click();
    await expect(button(page, 'Play')).toBeVisible({ timeout: 30_000 });
    expect(await slider(page).inputValue()).toBe(await slider(page).getAttribute('max'));
    await button(page, 'Done').click();
    await expect(exactBlock(page, 'Paint the wall')).toBeVisible();
});

test('leaving the history leaves the page as it is', async ({ page }) => {
    await pageWithHistory(page);
    await openHistory(page);
    await page.keyboard.press('Escape');
    await expect(exactBlock(page, 'Paint the wall')).toBeVisible();

    await openHistory(page);
    if (isNarrow(page)) {
        // Back closes what covers the page, before it leaves the page.
        await page.goBack();
        await expect(page.locator('.history-player')).toHaveCount(0);
        await expect(exactBlock(page, 'Paint the wall')).toBeVisible();
        await openHistory(page);
    }
    await page.evaluate(() => { location.hash = '#/pages'; });
    await expect(page.locator('.history-player')).toHaveCount(0);
    await page.goBack();
    await expect(exactBlock(page, 'Paint the wall')).toBeVisible();
    await expect(page.locator('.history-player')).toHaveCount(0);
});
