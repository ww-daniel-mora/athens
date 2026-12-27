import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, exactBlock, pretendServices, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

// Clean up and Summarize. The server of these tests has no language model, so its
// answers are made here.

type Answer = { status: number, body: object };

const withLanguageModel = async (page: Page, answers: Answer[]) => {
    const asked: object[] = [];
    await pretendServices(page, { textCleanupEnabled: true });
    await page.route('**/api/v1/rewrites', async route => {
        asked.push(route.request().postDataJSON());
        const { status, body } = answers.shift()!;
        await route.fulfill({ status, json: body });
    });
    await bootWithFeatures(page);
    return asked;
};

const editor = (page: Page) => page.locator('textarea.block-input-textarea:focus');

const pageWith = async (page: Page, name: string, text: string) => {
    await createPage(page, `${name} ${Date.now().toString(36)}`);
    await page.locator('.block-container').first().click();
    await saveLastBlockAndEnter(page, text);
};

const openMenu = async (page: Page, text: string) => {
    const bullet = page.locator('.block-container').filter({ has: exactBlock(page, text) }).locator('.anchor').first();
    await bullet.click({ button: 'right' });
};

test('Clean up from the / menu corrects the block, and undo brings the text back', async ({ page }) => {
    const asked = await withLanguageModel(page, [{ status: 200, body: { text: 'Call Ann.' } }]);
    await pageWith(page, 'clean up', 'one');
    await page.keyboard.type('um call ann /clean');
    await page.keyboard.press('Enter');
    await expect(editor(page)).toHaveValue('Call Ann.');
    expect(asked).toEqual([{ kind: 'cleanUp', text: 'um call ann ' }]);
    await expect(page.getByText('Cleaning up')).toHaveCount(0);
    await waitForRemoteIdle(page);
    await page.keyboard.press('ControlOrMeta+z');
    await expect(editor(page)).toHaveValue('um call ann ');
});

test('Summarize from the block menu puts the full text under the summary', async ({ page }) => {
    const text = 'a long story about the garden';
    await withLanguageModel(page, [{ status: 200, body: { text: 'Garden.' } }]);
    await pageWith(page, 'summarize', text);
    await openMenu(page, text);
    await page.getByRole('menuitem', { name: 'Summarize' }).click();
    const summary = page.locator('.block-container').filter({ has: exactBlock(page, 'Garden.') }).first();
    await expect(summary.locator('.block-container').filter({ has: exactBlock(page, text) })).toBeVisible();
});

test('a text that the language model did not write stays, and a message says why', async ({ page }) => {
    await withLanguageModel(page, [{ status: 503, body: { title: 'Unavailable', status: 503, detail: 'The language model is busy.' } }]);
    await pageWith(page, 'no answer', 'um yes');
    await openMenu(page, 'um yes');
    await page.getByRole('menuitem', { name: 'Clean up' }).click();
    await expect(page.getByText('The language model is busy.')).toBeVisible();
    await expect(exactBlock(page, 'um yes')).toBeVisible();
});

test('without a language model there are no such commands', async ({ page }) => {
    await bootWithFeatures(page);
    await pageWith(page, 'no commands', 'one');
    await openMenu(page, 'one');
    await expect(page.getByRole('menuitem', { name: 'Copy unformatted text' })).toBeVisible();
    await expect(page.getByRole('menuitem', { name: 'Summarize' })).toHaveCount(0);
});
