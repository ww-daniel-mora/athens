import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, isNarrow } from './utils';
import { chooseInMenu, openSettings } from './state-utils';

const settings = (page: Page) => page.getByRole('dialog', { name: 'Settings' });
const section = (page: Page, name: string) => settings(page).getByRole('region', { name });

test('a search goes to the section of a setting, and the settings always start at the list', async ({ page }) => {
    await bootWithFeatures(page);
    await chooseInMenu(page, 'Settings');
    const search = settings(page).getByRole('searchbox', { name: 'Search settings' });
    await search.fill('dark');
    await expect(settings(page).getByRole('navigation').getByRole('button')).toHaveCount(1);
    await search.press('Enter');
    await expect(section(page, 'Look').getByRole('checkbox', { name: 'Dark mode' })).toBeVisible();

    if (!isNarrow(page)) {
        await page.keyboard.press('Escape');
        await expect(search).toHaveValue('');
    }
    await page.keyboard.press('Escape');
    await expect(settings(page)).toBeHidden();
    await chooseInMenu(page, 'Settings');
    await expect(settings(page).getByRole('navigation')).toBeVisible();
    // A narrow screen has room for the list alone.
    await expect(section(page, 'Look')).toBeHidden();
    await expect(section(page, 'Profile')).toBeVisible({ visible: !isNarrow(page) });
});

test('the settings close from any depth, and leave the page', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page, 'People');
    await expect(section(page, 'People').getByText('E2E Test (you)')).toBeVisible();
    await settings(page).getByRole('button', { name: 'Close', exact: true }).click();
    await expect(settings(page)).toBeHidden();
    await expect(page.locator('.bar-sheet')).toHaveCount(0);
    await expect.poll(() => page.evaluate(() => !!history.state?.athensOverlay)).toBe(false);
});

test('your name is saved when you leave its field', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page, 'Profile');
    const name = section(page, 'Profile').getByLabel('Display name');
    const before = await name.inputValue();
    for (const text of ['Someone Else', before]) {
        const saved = page.waitForResponse(response => response.request().method() === 'PATCH' && response.ok());
        await name.fill(text);
        await name.press('Tab');
        await saved;
    }
    await expect(name).toHaveValue(before);
    await expect(settings(page).getByRole('status').filter({ hasText: 'Saved' })).toBeVisible();
});

test('what your agents may do is saved at once, and says so', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page, 'AI agents');
    const access = section(page, 'AI agents').getByLabel('What your agents may do in Athens');
    const saved = settings(page).getByText('Saved', { exact: true });
    await expect(saved).toHaveCount(0);
    await access.selectOption('Read');
    await expect(saved).toBeVisible();
    await expect(access).toHaveValue('read');

    await page.route('**/api/v1/graphs/*/agents', route => route.abort());
    await access.selectOption('Nothing');
    await expect(settings(page).getByText('Not saved', { exact: true })).toBeVisible();
    await expect(access).toHaveValue('read');

    await page.unroute('**/api/v1/graphs/*/agents');
    await access.selectOption('Read and write');
    await expect(saved).toBeVisible();
});
