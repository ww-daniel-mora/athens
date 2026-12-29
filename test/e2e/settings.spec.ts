import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, isNarrow } from './utils';
import { chooseInAccountMenu, openSettings } from './state-utils';

const settings = (page: Page) => page.getByRole('dialog', { name: 'Settings' });
const section = (page: Page, name: string) => settings(page).getByRole('region', { name });

test('a search goes to the section of a setting, which is there again the next time', async ({ page }) => {
    await bootWithFeatures(page);
    await chooseInAccountMenu(page, /^Settings/);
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
    await chooseInAccountMenu(page, /^Settings/);
    await expect(settings(page).getByRole('navigation')).toBeVisible();
    // A narrow screen has room for one of them, and starts with the list.
    await expect(section(page, 'Look')).toBeVisible({ visible: !isNarrow(page) });
});

test('the settings of the open graph are opened from its name', async ({ page }) => {
    await bootWithFeatures(page);
    await page.locator('.graph-switcher').click();
    await page.getByRole('menuitem', { name: /^Settings of / }).click();
    await expect(section(page, 'People').getByText('E2E Test (you)')).toBeVisible();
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
});
