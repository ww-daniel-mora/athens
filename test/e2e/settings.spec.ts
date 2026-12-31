import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, isNarrow } from './utils';
import { chooseInMenu, goToSection, openSettings } from './state-utils';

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

test('an admin sees how the server is set up', async ({ page }) => {
    await bootWithFeatures(page);
    await chooseInMenu(page, /^Settings/);
    const search = settings(page).getByRole('searchbox', { name: 'Search settings' });
    await search.fill('language model');
    await settings(page).getByRole('navigation').getByRole('button', { name: /^AI models/ }).click();
    await expect(section(page, 'AI models').getByRole('heading', { name: 'Language model' })).toBeVisible();
    await expect(section(page, 'AI models').getByText('Off', { exact: true })).toHaveCount(3);
    if (isNarrow(page)) {
        await settings(page).getByRole('button', { name: 'All settings' }).click();
    }
    await search.fill('');
    await goToSection(page, 'Storage and email');
    await expect(section(page, 'Storage and email').getByText('25 MB')).toBeVisible();
});

test('an admin changes how the server is set up, and goes back', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page, 'Storage and email');
    const email = section(page, 'Storage and email');
    const sender = email.getByLabel('Sender', { exact: true });
    const wayBack = email.getByRole('button', { name: 'Sender: use the configured value' });
    await expect(sender).toHaveValue('');

    await sender.fill('nobody');
    await sender.press('Enter');
    await expect(email.getByRole('alert')).toHaveText('The sender has to be an email address.');
    await expect(settings(page).getByText('Not saved', { exact: true })).toBeVisible();

    await sender.fill('athens@example.com');
    await sender.press('Enter');
    await expect(wayBack).toBeVisible();
    await expect(settings(page).getByText('Saved', { exact: true })).toBeVisible();

    await page.reload();
    await openSettings(page, 'Storage and email');
    await expect(sender).toHaveValue('athens@example.com');
    await wayBack.click();
    await expect(wayBack).toHaveCount(0);
    await expect(sender).toHaveValue('');
});

test('an admin adds a provider, switches back, and removes it', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page, 'AI models');
    const card = section(page, 'AI models');
    const provider = card.getByLabel('Provider', { exact: true });
    const model = card.getByLabel('Model', { exact: true }).first();
    await expect(provider).toHaveCount(0);

    await card.getByRole('button', { name: 'Add provider' }).first().click();
    const form = page.getByRole('dialog', { name: 'Add provider' });
    await expect(form.getByLabel('Provider').getByRole('option')).toHaveText(['Anthropic', 'Google', 'OpenAI', 'Other']);
    await form.getByLabel('Provider').selectOption('Other');
    // Nothing listens there.
    await form.getByLabel('Address').fill('http://127.0.0.1:1/v1');
    await form.getByLabel('Model').fill('made-up');
    await form.getByLabel('Model').press('Enter');
    await expect(form).toHaveCount(0);
    await expect(provider.getByRole('option')).toHaveText(['Off', '127.0.0.1:1 · made-up']);
    await expect(model).toHaveValue('made-up');
    await expect(card.getByText('Does not answer')).toBeVisible();

    await provider.selectOption('Off');
    await expect(model).toHaveCount(0);
    await expect(card.getByText('Off', { exact: true }).and(page.locator('div'))).toHaveCount(3);

    await page.reload();
    await openSettings(page, 'AI models');
    await provider.selectOption({ label: '127.0.0.1:1 · made-up' });
    await expect(model).toHaveValue('made-up');
    await card.getByRole('button', { name: 'Remove', exact: true }).click();
    await page.getByRole('alertdialog').getByRole('button', { name: 'Remove' }).click();
    await expect(provider).toHaveCount(0);
    await expect(model).toHaveCount(0);
});
