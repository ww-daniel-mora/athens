import * as path from 'node:path';
import { Browser, devices, expect, Page, test } from '@playwright/test';
import sharp from 'sharp';
import { athenaInputFieldLocator, csrfHeaders, pretendServices, waitForRemoteIdle } from '../e2e/utils';
import { visit, visitPage, waitForStableLayout } from '../e2e/state-utils';
import { COMMENTED, jonas, maya, NOW, plantGarden } from './garden';

// Takes every picture of the website into website/src/assets/pictures: on a computer
// and on a phone, in the light mode and in the dark one.

const PICTURES = path.join(__dirname, '../../website/src/assets/pictures');
const SERVER = 'http://localhost:3004';

const screens = {
    computer: { viewport: { width: 1360, height: 850 }, deviceScaleFactor: 2 },
    phone: { ...devices['Pixel 7'], viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 },
};
type Screen = keyof typeof screens;
const modes = ['light', 'dark'] as const;
const themes = ['nameplate', 'folio', 'pebble', 'hi-fi', 'console', 'index'];

const open = async (browser: Browser, screen: Screen) => {
    const context = await browser.newContext({ ...screens[screen], baseURL: SERVER, locale: 'en-US', timezoneId: 'UTC' });
    const page = await context.newPage();
    await page.addInitScript(() => localStorage.setItem('E2E_IGNORE_SAVE', 'true'));
    return page;
};

const ready = (page: Page) => page.locator('[data-athens-ready="true"]').waitFor();

const signIn = async (page: Page, { email, password }: typeof maya) => {
    const response = await page.request.post('/api/v1/auth/login', { headers: csrfHeaders, data: { email, password } });
    expect(response.ok()).toBe(true);
    await page.goto('/');
    await ready(page);
};

/** Dispatches an event of the app. An argument that begins with ":" is a keyword. */
const dispatch = (page: Page, ...event: (string | boolean)[]) => page.evaluate(event => {
    const { re_frame, cljs } = window as any;
    re_frame.core.dispatch(cljs.core.vector(...event.map(part =>
        typeof part === 'string' && part.startsWith(':') ? cljs.core.keyword(part.slice(1)) : part)));
}, event);

const goDark = async (page: Page) => {
    await dispatch(page, ':theme/toggle');
    await expect(page.locator('body')).toHaveClass(/\bis-theme-dark\b/);
};

/** PICTURES=map takes only the pictures whose name has "map" in it. */
const wanted = (name: string) => name.includes(process.env.PICTURES ?? '');

const take = async (page: Page, name: string) => {
    await waitForStableLayout(page);
    await page.evaluate(() => document.fonts.ready.then(() => {}));
    const picture = await page.screenshot({ animations: 'disabled', caret: 'hide' });
    await sharp(picture).webp({ quality: 90 }).toFile(path.join(PICTURES, `${name}.webp`));
};

// ------------------------------------------------------------------- the server

const makeFirstAccount = async (page: Page) => {
    const response = await page.request.post('/api/v1/auth/bootstrap', {
        headers: csrfHeaders,
        data: { ...maya, bootstrapToken: 'e2e-test-bootstrap-token-not-for-real-use' },
    });
    expect(response.ok()).toBe(true);
};

const setUpServer = async (page: Page) => {
    const features = { queries: true, reactions: true, notifications: true, comments: true };
    expect((await page.request.patch('/api/v1/admin/features', { headers: csrfHeaders, data: features })).ok()).toBe(true);
    const { data: [graph] } = await (await page.request.get('/api/v1/graphs')).json();
    const named = await page.request.patch(`/api/v1/graphs/${graph.uid}`, {
        headers: csrfHeaders, data: { name: 'Elm Street Garden', color: 'green' },
    });
    expect(named.ok()).toBe(true);
};

const inviteJonas = async (admin: Page, page: Page) => {
    const invite = await admin.request.post('/api/v1/admin/invites', { headers: csrfHeaders, data: { kind: 'link', role: 'member', graph: 'first' } });
    const inviteToken = decodeURIComponent((await invite.json()).url.split('/#/invite/')[1]);
    const response = await page.request.post('/api/v1/auth/complete-invite', { headers: csrfHeaders, data: { inviteToken, ...jonas } });
    expect(response.ok()).toBe(true);
};

const comment = async (page: Page, text: string) => {
    await visitPage(page, 'Spring planting');
    const block = page.locator('.block-container').filter({ hasText: COMMENTED }).last();
    await block.getByRole('button', { name: 'Block anchor' }).first().click({ button: 'right' });
    await page.getByRole('menuitem', { name: 'Add comment' }).click();
    const field = page.locator('.comments-panel textarea.block-input-textarea:focus');
    await field.pressSequentially(text, { delay: 10 });
    await page.keyboard.press('Enter');
    await expect(page.locator('.comments-panel span.block:visible').filter({ hasText: text })).toBeVisible();
    await waitForRemoteIdle(page);
};

// ----------------------------------------------------------------- the pictures

const dictationBar = (page: Page) => page.getByRole('group', { name: 'Dictation' });

const showWhole = (page: Page, selector: string) =>
    page.locator(selector).first().evaluate(element => element.scrollIntoView({ block: 'center' }));

/** What to show for each picture. Every one starts from a full load. */
const pictures: Record<string, (page: Page, screen: Screen) => Promise<void>> = {
    page: async page => visitPage(page, 'Spring planting'),
    'daily-notes': async page => {
        await visit(page, '/');
        await expect(page.locator('h1.page-title').nth(1)).toContainText('May 13, 2026');
    },
    links: async page => {
        await visitPage(page, 'Compost');
        await expect(page.getByText('Linked References').first()).toBeVisible();
    },
    find: async page => {
        await visitPage(page, 'Spring planting');
        await dispatch(page, ':athena/toggle');
        await page.locator(athenaInputFieldLocator).fill('green');
        await expect(page.getByRole('dialog').getByText('Greenhouse').first()).toBeVisible();
    },
    board: async (page, screen) => {
        await visitPage(page, 'All tasks');
        await expect(page.locator('main .board-el').getByRole('heading', { name: 'Doing', exact: true })).toBeVisible();
        if (screen === 'phone') await showWhole(page, 'main .board-el');
    },
    table: async (page, screen) => {
        await visitPage(page, 'Plants');
        await expect(page.locator('main .board-el').getByText('Runner bean')).toBeVisible();
        if (screen === 'phone') await showWhole(page, 'main .board-el');
    },
    dictation: async page => {
        await visitPage(page, 'South bed');
        await page.keyboard.press('Alt+m');
        await expect(dictationBar(page)).toContainText('Listening');
        await page.clock.setFixedTime(new Date(NOW.getTime() + 14_000));
        await expect(dictationBar(page)).toContainText('0:14');
        // The microphone of the test gives a beep now and then.
        await expect(dictationBar(page)).toContainText('New block in South bed');
    },
};

/** The map moves until it is at rest, so its time has to pass. */
const takeMap = async (browser: Browser, screen: Screen) => {
    const page = await open(browser, screen);
    await page.clock.install({ time: NOW });
    await pretendServices(page, { transcriptionEnabled: true });
    await signIn(page, maya);
    for (const mode of modes) {
        if (mode === 'dark') await goDark(page);
        await visit(page, '/graph');
        const canvas = page.locator('main canvas');
        await expect(canvas).toBeVisible();
        // Only the pages that people linked, without the days.
        for (const setting of [':orphans?', ':daily-notes?']) await dispatch(page, ':graph/set-conf', setting, false);
        await page.waitForTimeout(8_000);
        // Close enough for the titles to show.
        const { x, y, width, height } = (await canvas.boundingBox())!;
        await page.mouse.move(x + width / 2, y + height / 2);
        while (await canvas.evaluate((element: any) => element.__zoom.k) < (screen === 'phone' ? 1.8 : 2.6)) {
            await page.mouse.wheel(0, -100);
            await page.waitForTimeout(200);
        }
        await page.mouse.move(0, 0);
        await page.waitForTimeout(1_000);
        await take(page, `map-${screen}-${mode}`);
    }
    await page.context().close();
};

test.use({ launchOptions: { ...(process.env.CHROMIUM && { executablePath: process.env.CHROMIUM }), args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'] } });

test('the pictures of the website', async ({ browser }) => {
    test.setTimeout(600_000);

    for (const screen of ['computer', 'phone'] as const) {
        const page = await open(browser, screen);
        await page.clock.setFixedTime(NOW);
        await page.goto('/');
        await expect(page.getByLabel('Setup token')).toBeVisible();
        await page.getByLabel(/name/i).first().fill(maya.displayName);
        await page.getByLabel('Email').fill(maya.email);
        // As high as the form: what is below it has another color.
        const { height } = (await page.locator('#app').boundingBox())!;
        await page.setViewportSize({ ...screens[screen].viewport, height: Math.floor(height) });
        for (const mode of modes) {
            if (mode === 'dark') await goDark(page);
            await take(page, `setup-${screen}-${mode}`);
        }
        await page.context().close();
    }

    const admin = await open(browser, 'computer');
    await admin.clock.setFixedTime(NOW);
    await makeFirstAccount(admin);
    await admin.goto('/');
    await ready(admin);
    await setUpServer(admin);
    const other = await open(browser, 'computer');
    await other.clock.setFixedTime(NOW);
    await inviteJonas(admin, other);
    await plantGarden(admin);
    await signIn(other, jonas);
    await comment(other, 'The hose is too short for the last row. I can bring mine');
    await admin.context().close();

    // Jonas stays, so the pictures show that someone else is there.
    for (const screen of ['computer', 'phone'] as const) {
        const page = await open(browser, screen);
        await page.clock.setFixedTime(NOW);
        await pretendServices(page, { transcriptionEnabled: true });
        await signIn(page, maya);
        for (const mode of modes) {
            if (mode === 'dark') await goDark(page);
            for (const [name, show] of Object.entries(pictures)) {
                if (!wanted(name)) continue;
                await test.step(`${name} ${screen} ${mode}`, async () => {
                    await page.clock.setFixedTime(NOW);
                    await show(page, screen);
                    await page.mouse.move(0, 0);
                    await take(page, `${name}-${screen}-${mode}`);
                });
            }
            for (const theme of themes) {
                if (!wanted(`theme-${theme}`)) continue;
                await page.clock.setFixedTime(NOW);
                await page.evaluate(id => localStorage.setItem('athens/theme', id), theme);
                await visitPage(page, 'Spring planting');
                await take(page, `theme-${theme}-${screen}-${mode}`);
            }
            await page.evaluate(() => localStorage.removeItem('athens/theme'));
            await visit(page, '/');
        }
        await page.context().close();
        if (wanted('map')) await takeMap(browser, screen);
    }
});
