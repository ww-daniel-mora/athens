import { expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { bootWithFeatures, createPage, exactBlock, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

// Dictation with the browser's fake microphone, which gives beeps. The server of
// these tests has no speech service, so its two answers about it are made here.

test.use({
    launchOptions: async ({ browserName }, use) => use(browserName === 'firefox'
        ? { firefoxUserPrefs: { 'media.navigator.streams.fake': true, 'media.navigator.permission.disabled': true } }
        : { args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'] }),
});

const bar = (page: Page) => page.getByRole('group', { name: 'Dictation' });
const press = async (page: Page, name: string) => {
    const button = bar(page).getByRole('button', { name, exact: true });
    await (await page.evaluate(() => navigator.maxTouchPoints > 0) ? button.tap() : button.click());
};
const editor = (page: Page) => page.locator('textarea.block-input-textarea:focus');

type Answer = { status: number, body: object };

/** Starts Athens as if it had a speech service that gives these answers in turn. */
const withSpeechService = async (page: Page, answers: Answer[]) => {
    const recordings: string[] = [];
    await page.route('**/api/v1/auth/session', async route => {
        const response = await route.fetch();
        const json = await response.json();
        await route.fulfill({ response, json: response.ok() ? { ...json, transcriptionEnabled: true } : json });
    });
    await page.route('**/api/v1/transcriptions', async route => {
        recordings.push(route.request().headers()['content-type']);
        const { status, body } = answers.shift()!;
        await route.fulfill({ status, json: body });
    });
    await bootWithFeatures(page);
    return recordings;
};

const heard = (text: string): Answer => ({ status: 200, body: { text } });

const twoBlocks = async (page: Page, name: string) => {
    await createPage(page, `${name} ${Date.now().toString(36)}`);
    await page.locator('.block-container').first().click();
    await saveLastBlockAndEnter(page, 'one');
    await expect(editor(page)).toHaveValue('');
};

const startWithCommand = async (page: Page) => {
    await page.keyboard.type('/dict');
    await page.keyboard.press('Enter');
    await expect(bar(page)).toContainText('Listening');
};

test('the /Dictate command puts what was said where the cursor was', async ({ page }) => {
    const recordings = await withSpeechService(page, [heard('Call Ann about the garden.')]);
    await twoBlocks(page, 'dictate');
    await page.keyboard.type('Today: ');
    await startWithCommand(page);
    await expect(editor(page)).toHaveValue('Today: ');
    await expect(bar(page)).toContainText('0:01 of 5:00');
    await press(page, 'Done');
    await expect(editor(page)).toHaveValue('Today: Call Ann about the garden.');
    await expect(bar(page)).toHaveCount(0);
    expect(recordings).toEqual([expect.stringMatching(/^multipart\/form-data/)]);
    // The cursor is after the text, and typing goes on from there.
    await page.keyboard.type(' Soon.');
    await page.keyboard.press('Enter');
    await waitForRemoteIdle(page);
    await expect(exactBlock(page, 'Today: Call Ann about the garden. Soon.')).toBeVisible();
});

test('the text arrives while another block is edited', async ({ page }) => {
    await withSpeechService(page, [heard('Spoken.')]);
    await twoBlocks(page, 'dictate elsewhere');
    await startWithCommand(page);
    await page.keyboard.press('Enter');
    await page.keyboard.type('typed meanwhile');
    await press(page, 'Done');
    await expect(exactBlock(page, 'Spoken.')).toBeVisible();
    await expect(editor(page)).toHaveValue('typed meanwhile');
    await expect(bar(page)).toHaveCount(0);
});

test('the keyboard finishes a dictation too', async ({ page }) => {
    await withSpeechService(page, [heard('Spoken.')]);
    await twoBlocks(page, 'dictate by keyboard');
    await startWithCommand(page);
    await page.keyboard.type('/finish');
    await page.keyboard.press('Enter');
    await expect(editor(page)).toHaveValue('Spoken.');
});

test('a recording that failed is sent again, and can be dropped', async ({ page }) => {
    const busy = { status: 503, body: { title: 'Unavailable', status: 503, detail: 'The speech service is busy.' } };
    await withSpeechService(page, [busy, heard('Second time.'), busy]);
    await twoBlocks(page, 'dictate again');
    await startWithCommand(page);
    await press(page, 'Done');
    await expect(bar(page)).toContainText('The speech service is busy. The recording is still here.');
    const { violations } = await new AxeBuilder({ page }).include('.dictation-bar').analyze();
    expect(violations).toEqual([]);
    await press(page, 'Try again');
    await expect(editor(page)).toHaveValue('Second time.');

    await startWithCommand(page);
    await press(page, 'Done');
    await press(page, 'Discard');
    await expect(bar(page)).toHaveCount(0);
    await expect(editor(page)).toHaveValue('Second time.');
});

test('without a speech service there is no way to dictate', async ({ page }) => {
    await bootWithFeatures(page);
    await twoBlocks(page, 'no dictation');
    await page.keyboard.type('/');
    await expect(page.locator('[id^="dropdown-item"], [role="option"], [role="menuitem"]').filter({ hasText: 'Attachment' }).first()).toBeVisible();
    await expect(page.getByText('Dictate', { exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Dictate' })).toHaveCount(0);
});

test.describe('by touch', () => {
    test.use({ hasTouch: true });

    test('the microphone in the editing bar dictates, and the keyboard stays', async ({ page }) => {
        await withSpeechService(page, [heard('Spoken.')]);
        await twoBlocks(page, 'dictate by touch');
        await page.keyboard.type('ab');
        await editor(page).evaluate((el: HTMLTextAreaElement) => el.setSelectionRange(1, 1));
        const microphone = page.locator('.editing-bar').getByRole('button', { name: 'Dictate', exact: true });
        await microphone.tap();
        await expect(bar(page)).toContainText('Listening');
        await expect(microphone).toBeDisabled();
        const [dictation, editing] = [(await bar(page).boundingBox())!, (await page.locator('.editing-bar').boundingBox())!];
        expect(dictation.y + dictation.height).toBeLessThanOrEqual(editing.y);
        await press(page, 'Done');
        await expect(editor(page)).toHaveValue('a Spoken. b');
        expect(await editor(page).evaluate((el: HTMLTextAreaElement) => el.selectionStart)).toBe(10);
        await expect(microphone).toBeEnabled();

        await microphone.tap();
        await press(page, 'Cancel');
        await expect(bar(page)).toHaveCount(0);
        await expect(editor(page)).toHaveValue('a Spoken. b');
    });
});
