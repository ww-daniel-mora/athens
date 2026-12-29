import { expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { bootWithFeatures, createPage, exactBlock, pretendServices, saveLastBlockAndEnter, waitForBoot, waitForRemoteIdle } from './utils';

// The links that Athens offers for a dictated text. The server of these tests has no
// speech service, so its answers are made here. It finds the pages itself. It has no search
// by meaning either, so what that would find is added to its answer.

test.use({
    launchOptions: async ({ browserName }, use) => use(browserName === 'firefox'
        ? { firefoxUserPrefs: { 'media.navigator.streams.fake': true, 'media.navigator.permission.disabled': true } }
        : { args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'] }),
});

const card = (page: Page) => page.getByRole('group', { name: 'Links to pages' });
const press = async (page: Page, name: string) => {
    const button = card(page).getByRole('button', { name, exact: true });
    await (await page.evaluate(() => navigator.maxTouchPoints > 0) ? button.tap() : button.click());
};
const editor = (page: Page) => page.locator('textarea.block-input-textarea:focus');
const dictateButton = (page: Page) => page.locator('.dictation-button, [data-item="dictate"]');

/** Boots with a speech service that hears `texts` in turn, and pages to link to. */
const start = async (page: Page, texts: string[], meant: { title: string, said: string }[] = []) => {
    await pretendServices(page, { transcriptionEnabled: true });
    await page.route('**/api/v1/transcriptions', route => route.fulfill({ status: 200, json: { text: texts.shift() } }));
    await page.route('**/api/v1/mentions', async route => {
        const { text } = route.request().postDataJSON();
        const { mentions } = await (await route.fetch()).json();
        const more = meant.filter(({ said }) => text.includes(said))
            .map(({ title, said }) => ({ title, start: text.indexOf(said), end: text.indexOf(said) + said.length, sure: false }));
        await route.fulfill({ status: 200, json: { mentions: [...mentions, ...more].sort((a, b) => a.start - b.start) } });
    });
    await bootWithFeatures(page);
};

const dictate = async (page: Page) => {
    await page.keyboard.press('Alt+m');
    const bar = page.getByRole('group', { name: 'Dictation' });
    await expect(bar).toContainText('Listening');
    await page.keyboard.press('Alt+m');
    await expect(bar).toHaveCount(0);
};

const unique = (name: string) => `${name} ${Date.now().toString(36)}`;

const blockOn = async (page: Page, name: string) => {
    await createPage(page, unique(name));
    await page.locator('.block-container').first().click();
    await saveLastBlockAndEnter(page, 'one');
    await expect(editor(page)).toHaveValue('');
};

test('picked words become links that read as they were said, and Undo takes them back', async ({ page }) => {
    const [backup, server] = [unique('Backup'), unique('Home server')];
    const box = unique('cellar machine');
    const text = `The ${backup.toLowerCase()} failed, and the ${box} is hot.`;
    await start(page, [text], [{ title: server, said: box }]);
    await createPage(page, backup);
    await createPage(page, server);
    await blockOn(page, 'offers');
    await dictate(page);
    await expect(editor(page)).toHaveValue(text);
    // Only what has the name of the page is picked.
    await expect(card(page).getByRole('checkbox', { name: backup })).toBeChecked();
    const meant = card(page).getByRole('checkbox', { name: server });
    await expect(meant).not.toBeChecked();
    await expect(editor(page)).toHaveCSS('background-image', /linear-gradient/);
    await card(page).getByText(server).click();
    await expect(meant).toBeChecked();
    await press(page, 'Link 2');
    const linked = `The [${backup.toLowerCase()}][[${backup}]] failed, and the [${box}][[${server}]] is hot.`;
    await expect(editor(page)).toHaveValue(linked);
    await expect(card(page)).toHaveCount(0);
    await expect(editor(page)).toHaveCSS('background-image', 'none');

    // The caret is still at the end.
    await page.keyboard.type(' Yes.');
    await expect(editor(page)).toHaveValue(`${linked} Yes.`);
    await page.getByRole('region', { name: 'Notifications' }).getByRole('button', { name: 'Undo', exact: true }).click();
    // The press ended the editing.
    await expect(exactBlock(page, `${text} Yes.`)).toBeVisible();
});

test('a link that shows what was said leads to its page, and Athens knows those words from then on', async ({ page }) => {
    const server = unique('Home server');
    const box = unique('cellar machine');
    const texts = [`The ${box} is hot.`, `Move the ${box}.`];
    const meant = [{ title: server, said: box }];
    await start(page, texts, meant);
    await createPage(page, server);
    await blockOn(page, 'offers and follows');
    await dictate(page);
    await card(page).getByText(server).click();
    await press(page, 'Link 1');
    await page.keyboard.press('Enter');
    await waitForRemoteIdle(page);
    meant.length = 0;
    await dictate(page);
    await expect(card(page).getByRole('checkbox', { name: server })).toBeChecked();
    await press(page, 'Close');
    await page.keyboard.press('Escape');
    await page.locator('.block-content .link', { hasText: box }).click();
    await expect(page.locator('.page-title').first()).toContainText(server);
    await expect(page.getByRole('button', { name: 'Linked References 1', exact: true })).toBeVisible();
});

test('a block that is not edited is marked and linked too', async ({ page }) => {
    const car = unique('Car');
    await start(page, [`Wash the ${car}.`]);
    await createPage(page, car);
    await blockOn(page, 'offers unedited');
    await page.keyboard.press('Alt+m');
    await expect(page.getByRole('group', { name: 'Dictation' })).toContainText('Listening');
    await page.keyboard.press('Enter');
    await page.keyboard.type('typed meanwhile');
    await page.keyboard.press('Alt+m');
    await expect(card(page)).toBeVisible();
    await expect.poll(() => page.evaluate(() => String([...(CSS as any).highlights.get('link-offer-picked') ?? []][0]))).toBe(car);
    await press(page, 'Link 1');
    await expect(page.locator('.block-content .link', { hasText: car })).toBeVisible();
    await expect(editor(page)).toHaveValue('typed meanwhile');
});

test('Close and a new dictation drop the offers, and the text stays', async ({ page }) => {
    const car = unique('Car');
    await start(page, [`Wash the ${car}.`, `Sell the ${car}.`, 'Buy milk.']);
    await createPage(page, car);
    await blockOn(page, 'offers dropped');
    await dictate(page);
    await press(page, 'Close');
    await expect(card(page)).toHaveCount(0);
    await expect(editor(page)).toHaveValue(`Wash the ${car}.`);
    await dictate(page);
    await expect(card(page)).toBeVisible();
    await dictate(page);
    await expect(card(page)).toHaveCount(0);
    await expect(editor(page)).toHaveValue(`Wash the ${car}. Sell the ${car}. Buy milk.`);
});

test('words that are changed meanwhile are left alone', async ({ page }) => {
    const car = unique('Car');
    await start(page, [`Wash the ${car}.`]);
    await createPage(page, car);
    await blockOn(page, 'offers changed');
    await dictate(page);
    await expect(card(page)).toBeVisible();
    await page.keyboard.press('ControlOrMeta+a');
    await page.keyboard.type('Something else');
    await press(page, 'Link 1');
    await expect(page.getByText('Nothing linked: the text has changed')).toBeVisible();
    await expect(editor(page)).toHaveValue('Something else');
});

test('the card does not cover the block that it is about', async ({ page }) => {
    const car = unique('Car');
    await start(page, [`Wash the ${car}.`]);
    await createPage(page, car);
    await blockOn(page, 'offers at the bottom');
    for (let i = 0; i < 25; i++) await saveLastBlockAndEnter(page, `line ${i}`);
    await dictate(page);
    await expect(card(page)).toBeVisible();
    await expect.poll(async () => {
        const block = (await page.locator('.block-container').last().boundingBox())!;
        return block.y > 0 && block.y + block.height <= (await card(page).boundingBox())!.y;
    }).toBe(true);
});

test('the card has room beside the messages, and is accessible', async ({ page }) => {
    const car = unique('Car');
    await start(page, [`Wash the ${car}.`]);
    await createPage(page, car);
    await page.goto('/#/pages');
    await dictateButton(page).click();
    await expect(page.getByRole('group', { name: 'Dictation' })).toContainText('Listening');
    await dictateButton(page).click();
    await expect(card(page)).toBeVisible();
    await expect(page.getByText('Added to today’s note')).toBeVisible();
    await expect.poll(async () => {
        const message = (await page.locator('[data-scope="toast"][data-part="root"]').last().boundingBox())!;
        const offers = (await card(page).boundingBox())!;
        return message.y + message.height <= offers.y;
    }).toBe(true);
    const { violations } = await new AxeBuilder({ page }).include('.link-offers').analyze();
    expect(violations).toEqual([]);
    await press(page, 'Link 1');
    await expect(page.getByText('Link added')).toBeVisible();
    await page.goto('/#/');
    await expect(exactBlock(page, `Wash the [[${car}]].`).or(page.locator('.block-content .link', { hasText: car })).first()).toBeVisible();
});

test('names without a page can become new pages, which join the offers later', async ({ page }) => {
    const [car, lee] = [unique('Car'), unique('Ann Lee')];
    const idea = unique('slow cooking');
    const text = `The ${car} of ${lee}, and ${idea}.`;
    await start(page, [text]);
    await pretendServices(page, { transcriptionEnabled: true, pageSuggestionsEnabled: true });
    let answer = () => { };
    const asked = new Promise<void>(resolve => { answer = resolve; });
    await page.route('**/api/v1/suggested-pages', async route => {
        expect(route.request().postDataJSON()).toEqual({ text });
        await asked;
        const place = (said: string) => ({ start: text.indexOf(said), end: text.indexOf(said) + said.length });
        await route.fulfill({
            status: 200,
            json: { pages: [{ title: lee, ...place(lee) }, { title: `S${idea.slice(1)}`, ...place(idea) }] },
        });
    });
    await waitForBoot(page);
    await createPage(page, car);
    await blockOn(page, 'offers of new pages');
    await dictate(page);
    await expect(card(page).getByRole('checkbox')).toHaveCount(1);
    answer();
    await expect(card(page).getByRole('checkbox')).toHaveCount(3);
    const last = card(page).getByRole('checkbox').last();
    await expect(last).toContainText('new page');
    await expect(last).not.toBeChecked();
    await last.click();
    await press(page, 'Link 2');
    await expect(editor(page)).toHaveValue(`The [[${car}]] of ${lee}, and [${idea}][[S${idea.slice(1)}]].`);
    await page.keyboard.press('Escape');
    await waitForRemoteIdle(page);
    await page.locator('.block-content .link', { hasText: idea }).click();
    await expect(page.locator('.page-title').first()).toContainText(`S${idea.slice(1)}`);
    await expect(page.getByRole('button', { name: 'Linked References 1', exact: true })).toBeVisible();
});

test('a language model that does not answer is told, and can be asked again', async ({ page }) => {
    const lee = unique('Ann Lee');
    const text = `Lunch with ${lee}.`;
    await start(page, [text]);
    await pretendServices(page, { transcriptionEnabled: true, pageSuggestionsEnabled: true });
    let up = false;
    await page.route('**/api/v1/suggested-pages', route => up
        ? route.fulfill({ status: 200, json: { pages: [{ title: lee, start: 11, end: 11 + lee.length }] } })
        : route.fulfill({
            status: 503,
            json: { status: 503, code: 'unavailable', detail: 'The language model did not answer. Try again later.' },
        }));
    await waitForBoot(page);
    await blockOn(page, 'offers that fail');
    await dictate(page);
    await expect(page.getByText("Couldn't look for new pages")).toBeVisible();
    await expect(page.getByText('The language model did not answer. Try again later.')).toBeVisible();
    await expect(card(page)).toHaveCount(0);
    up = true;
    await page.getByRole('button', { name: 'Try again' }).click();
    await expect(card(page).getByRole('checkbox', { name: lee })).toBeVisible();
    await expect(exactBlock(page, text)).toBeVisible();
});
