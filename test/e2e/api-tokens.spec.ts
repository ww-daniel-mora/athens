import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, menuButtonLocator } from './utils';

test('A token made in the settings may do what was chosen there', async ({ page, playwright, baseURL }) => {
    await bootWithFeatures(page);
    const settings = page.getByRole('button', { name: 'Settings', exact: true });
    if (!await settings.isVisible()) {
        await page.locator(menuButtonLocator).first().click();
    }
    await settings.click();

    // Creates a token and answers with the status of a write that uses it.
    const writeWithNewToken = async (name: string) => {
        await page.getByPlaceholder('Token name (optional)').fill(name);
        const [made] = await Promise.all([
            page.waitForResponse(response => response.url().endsWith('/api/v1/tokens') && response.request().method() === 'POST'),
            page.getByRole('button', { name: 'Create Token' }).click(),
        ]);
        const token = (await made.json()).value;
        const program = await playwright.request.newContext({ baseURL, extraHTTPHeaders: { Authorization: `Bearer ${token}` } });
        expect((await program.get('/api/v1/pages')).status()).toBe(200);
        const written = await program.post('/api/v1/ops', { data: { ops: [{ type: 'page/new', title: `By ${name}` }] } });
        await program.dispose();
        return written.status();
    };
    const row = (name: string) => page.getByText(name, { exact: true }).locator('..');
    const id = Date.now();

    expect(await writeWithNewToken(`reader ${id}`)).toBe(403);
    await expect(row(`reader ${id}`).getByText('read', { exact: true })).toBeVisible();

    await page.getByLabel('What the token may do').selectOption('read and write');
    expect(await writeWithNewToken(`writer ${id}`)).toBe(200);
    await expect(row(`writer ${id}`).getByText('read and write', { exact: true })).toBeVisible();
});
