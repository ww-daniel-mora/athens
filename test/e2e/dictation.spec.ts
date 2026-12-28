import { expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { bootWithFeatures, createPage, exactBlock, pretendServices, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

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
    await pretendServices(page, { transcriptionEnabled: true });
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

const startWithKeys = async (page: Page) => {
    await page.keyboard.press('Alt+m');
    await expect(bar(page)).toContainText('Listening');
};

test('what was said goes where the cursor was', async ({ page }) => {
    const recordings = await withSpeechService(page, [heard('Call Ann about the garden.')]);
    await twoBlocks(page, 'dictate');
    await page.keyboard.type('Today: ');
    await startWithKeys(page);
    await expect(editor(page)).toHaveValue('Today: ');
    await expect(bar(page)).toContainText('0:01');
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
    await startWithKeys(page);
    await page.keyboard.press('Enter');
    await page.keyboard.type('typed meanwhile');
    await press(page, 'Done');
    await expect(exactBlock(page, 'Spoken.')).toBeVisible();
    await expect(editor(page)).toHaveValue('typed meanwhile');
    await expect(bar(page)).toHaveCount(0);
});

test('Alt+M starts and finishes, and the cursor stays where it is', async ({ page }) => {
    await withSpeechService(page, [heard('Spoken.')]);
    await twoBlocks(page, 'dictate by keyboard');
    await page.keyboard.type('Today: ');
    await page.keyboard.press('Alt+m');
    await expect(bar(page)).toContainText('Listening');
    await expect(bar(page)).toContainText('After “Today:”');
    await expect(editor(page)).toHaveValue('Today: ');
    await page.keyboard.press('Alt+m');
    await expect(editor(page)).toHaveValue('Today: Spoken.');
});

test('Escape does not drop what was said to the end', async ({ page }) => {
    await withSpeechService(page, []);
    let answer = () => {};
    const asked = new Promise<void>(resolve => { answer = resolve; });
    await page.route('**/api/v1/transcriptions', async route => {
        await asked;
        await route.fulfill({ status: 200, json: { text: 'Spoken.' } });
    });
    await twoBlocks(page, 'dictate and wait');
    await startWithKeys(page);
    await page.keyboard.press('Alt+m');
    await expect(bar(page)).toContainText('Writing it down');
    await page.keyboard.press('Escape');
    await expect(editor(page)).toHaveCount(0);
    await page.keyboard.press('Escape');
    answer();
    await expect(exactBlock(page, 'Spoken.')).toBeVisible();
});

test('Escape ends a dictation, but in a block it only leaves the block', async ({ page }) => {
    await withSpeechService(page, []);
    await twoBlocks(page, 'dictate and escape');
    await page.keyboard.press('Alt+m');
    await expect(bar(page)).toContainText('Listening');
    await page.keyboard.press('Escape');
    await expect(editor(page)).toHaveCount(0);
    await expect(bar(page)).toContainText('Listening');
    await page.keyboard.press('Escape');
    await expect(bar(page)).toHaveCount(0);
});

test('a page that has just opened gets a new block, whatever block the cursor was put in', async ({ page }) => {
    await withSpeechService(page, [heard('Spoken.')]);
    await twoBlocks(page, 'dictate on a page');
    await page.keyboard.type('two');
    await waitForRemoteIdle(page);
    await page.reload();
    await expect(exactBlock(page, 'two')).toBeVisible();
    await page.locator('.dictation-button, [data-item="dictate"]').click();
    await expect(bar(page)).toContainText('New block in dictate on a page');
    await press(page, 'Done');
    await expect(exactBlock(page, 'Spoken.')).toBeVisible();
    await expect(page.locator('.block-container')).toHaveCount(3);
    await expect(page.locator('.block-container').last()).toContainText('Spoken.');
});

test('without an open page the words go to today, and Show leads there', async ({ page }) => {
    await withSpeechService(page, [heard('Buy pears.')]);
    await page.goto('/#/pages');
    await page.locator('.dictation-button, [data-item="dictate"]').click();
    await expect(bar(page)).toContainText('New block in today’s note');
    await press(page, 'Done');
    await expect(page.getByText('Added to today’s note')).toBeVisible();
    // The message leaves room for the bar of the next dictation.
    await page.locator('.dictation-button, [data-item="dictate"]').click();
    await expect(bar(page)).toContainText('Listening');
    await expect.poll(async () => {
        const [message, dictation] = [(await page.locator('[data-scope="toast"][data-part="root"]').last().boundingBox())!, (await bar(page).boundingBox())!];
        return dictation.y - (message.y + message.height);
    }, 'room between the message and the bar').toBeGreaterThanOrEqual(0);
    await press(page, 'Cancel');
    await page.getByRole('button', { name: 'Show', exact: true }).click();
    await expect(exactBlock(page, 'Buy pears.').first()).toBeVisible();
});

test('a recording that failed is sent again, and can be dropped', async ({ page }) => {
    const busy = { status: 503, body: { title: 'Unavailable', status: 503, detail: 'The speech service is busy.' } };
    await withSpeechService(page, [busy, heard('Second time.'), busy]);
    await twoBlocks(page, 'dictate again');
    await startWithKeys(page);
    await press(page, 'Done');
    await expect(bar(page)).toContainText('The speech service is busy. The recording is still here.');
    const { violations } = await new AxeBuilder({ page }).include('.dictation-bar').analyze();
    expect(violations).toEqual([]);
    await press(page, 'Try again');
    await expect(editor(page)).toHaveValue('Second time.');
    // The next one can start when this one is over, which is just after the text is there.
    await expect(bar(page)).toHaveCount(0);

    await startWithKeys(page);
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
        await expect(page.locator('.editing-bar').getByRole('button', { name: 'Finish dictating' })).toBeVisible();
        const [dictation, editing] = [(await bar(page).boundingBox())!, (await page.locator('.editing-bar').boundingBox())!];
        expect(dictation.y + dictation.height).toBeLessThanOrEqual(editing.y);
        for (const name of ['Cancel', 'Done']) {
            const { width, height } = (await bar(page).getByRole('button', { name, exact: true }).boundingBox())!;
            expect(Math.min(width, height), `${name} fits a finger`).toBeGreaterThanOrEqual(await page.evaluate(() => matchMedia('(pointer: coarse)').matches) ? 44 : 32);
        }
        // The same button finishes.
        await page.locator('.editing-bar').getByRole('button', { name: 'Finish dictating' }).tap();
        await expect(editor(page)).toHaveValue('a Spoken. b');
        expect(await editor(page).evaluate((el: HTMLTextAreaElement) => el.selectionStart)).toBe(10);
        await expect(microphone).toBeEnabled();

        await microphone.tap();
        await press(page, 'Cancel');
        await expect(bar(page)).toHaveCount(0);
        await expect(editor(page)).toHaveValue('a Spoken. b');
    });
});
