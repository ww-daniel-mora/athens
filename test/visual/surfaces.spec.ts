import * as path from 'path';
import { Browser, devices, expect, Locator, Page } from '@playwright/test';
import { test } from '../e2e/web-test';
import {
    athenaInputFieldLocator, bootWithFeatures, createPage, menuButtonLocator, saveLastBlock,
    waitForRemoteIdle,
} from '../e2e/utils';
import { addTypeProperty, makeCurrentPageAType, runTypeCommand } from '../e2e/types-utils';
import { chooseOption, leftDrawer, visit, visitPage, waitForStableLayout } from '../e2e/state-utils';

// Ticket M0-3 of MOBILE_EXPERIENCE_PLAN.md: every surface, light and dark, in
// each project of playwright.visual.config.ts (desktop and phone).
//
// Determinism:
//   - this file has a backend of its own (port 3002), and every test sees the
//     same fixtures, built once by `seed`; no test leaves a change behind
//   - the browser's Date is frozen, so daily-note titles and every timestamp
//     the client writes are fixed
//   - what is random, or decided by the server or the release, is hidden
//     (surfaces.css) or masked (see `masks`)

// The blocks of today's note; older days load below it as they scroll into view.
const todaysBlocks = (page: Page) => page.locator('main article').first().locator('.block-container');

const BACKEND = 'http://localhost:3002';
const NOW = Date.parse('2026-08-04T12:00:00Z');

const TYPE = 'Book';
const PROPERTIES = ['Author', 'Shelf'];
const BOOKS = [
    ['A Wizard of Earthsea', 'Le Guin', 'Fantasy'],
    ['Ficciones', 'Borges', 'Stories'],
    ['The Dispossessed', 'Le Guin', 'Science fiction'],
];
const NESTED_PAGE = 'Reading list';
const TYPED_PAGE = 'Library';
const SCRATCH_PAGE = 'Scratchpad';
const SCRATCH_TEXT = 'A note to edit';
const DAILY_TEXT = 'Plans for today';
const queryPage = (layout: string) => `Books as ${layout}`;
// Created last: its presence says the fixtures are complete.
const SEEDED_PAGE = 'Seed complete';

const FEATURES = {
    queries: true, reactions: true, notifications: true,
    properties: true, 'cover-photo': true, comments: true,
};

// ---------------------------------------------------------------- fixtures

// Each step gets its own minute, so "sort by created" has no ties.
const tick = async (page: Page, minute: number) => page.clock.setFixedTime(NOW + minute * 60_000);

const isSeeded = async (page: Page) => page.evaluate(title =>
    (window as any).__ATHENS_BEHAVIOR__.snapshot('').some((p: any) => p.title === title), SEEDED_PAGE);

// The full load drops the search dialog used to create the page: its closed
// backdrop was once seen to stay up and swallow the next click.
const newPage = async (page: Page, title: string) => {
    await createPage(page, title);
    await waitForRemoteIdle(page);
    await visitPage(page, title);
};

// Opening a page in the right sidebar also opens the sidebar. Both are saved
// on the user's page, so whoever opens it closes the item again, which closes
// the sidebar with it.
const openInSidebar = async (page: Page) => {
    await visitPage(page, NESTED_PAGE);
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Open in Sidebar' }).click();
    // Not toBeInViewport: the phone drawer is so narrow that its blocks have no
    // width at all.
    await expect(page.locator('#right-sidebar').getByText('Books to read this year').first()).toBeAttached();
    await expect(page.locator('#right-sidebar').getByRole('button', { name: 'Close', exact: true }).last()).toBeInViewport();
};

const closeSidebarItem = async (page: Page) => {
    // Two buttons in an item's header are labelled "Close"; the last one is.
    await page.locator('#right-sidebar').getByRole('button', { name: 'Close', exact: true }).last().click();
    await expect(page.locator('#right-sidebar').getByText('Books to read this year')).toHaveCount(0);
    await waitForRemoteIdle(page);
};

const createFixtures = async (page: Page) => {
    await newPage(page, TYPE);
    await makeCurrentPageAType(page);
    for (const property of PROPERTIES) await addTypeProperty(page, property);

    await newPage(page, NESTED_PAGE);
    const focused = page.locator('main textarea.block-input-textarea:focus');
    const writeBlock = async (text: string) => {
        // insertText: typing "[[" would add its own closing brackets.
        await page.keyboard.insertText(text);
        await expect(focused).toHaveValue(text);
        await waitForRemoteIdle(page);
    };
    // Enter, then Tab: the next block is a child of this one.
    const startChild = async () => {
        await page.keyboard.press('Enter');
        await expect(focused).toHaveValue('');
        await waitForRemoteIdle(page);
        const before = (await focused.boundingBox())!.x;
        await page.keyboard.press('Tab');
        await expect.poll(async () => (await focused.boundingBox())?.x).toBeGreaterThan(before);
        await waitForRemoteIdle(page);
    };
    await page.locator('.block-input-textarea').last().click();
    await writeBlock('Books to read this year');
    await startChild();
    await writeBlock('Novels, in no particular order');
    await startChild();
    await writeBlock('Start with the [[Welcome]] page and #TODO then **take notes** on each one as you go');
    await page.keyboard.press('Escape');
    await waitForRemoteIdle(page);

    await newPage(page, TYPED_PAGE);
    for (const [index, [title, ...values]] of BOOKS.entries()) {
        await tick(page, index + 1);
        // Not types-utils' createTypedBlock: it types the title without
        // waiting for the typed block to exist.
        await runTypeCommand(page, TYPE);
        await expect(page.locator('main .typed-rail')).toHaveCount(index + 1);
        const editor = page.locator('main textarea.block-input-textarea:focus');
        await page.keyboard.type(title);
        await expect(editor).toHaveValue(title);
        for (const value of values) {
            await page.keyboard.press('Tab');
            await expect(page.locator('main .typed-rail input:focus')).toHaveValue('');
            await page.keyboard.type(value);
        }
        await page.keyboard.press('Enter');
        await expect(editor).toHaveValue(title);
        // Finishing the slots writes to the graph and hands the caret back to
        // the title. An Enter before that has settled can put the new block
        // above this one.
        await waitForRemoteIdle(page);
        await waitForStableLayout(page);
        await editor.evaluate((e: HTMLTextAreaElement) => e.setSelectionRange(e.value.length, e.value.length));
        await page.keyboard.press('Enter');
        await expect(editor).toHaveValue('');
        await waitForRemoteIdle(page);
    }
    // The order on the page is the order of creation.
    for (const [index, [, author]] of BOOKS.entries()) {
        await expect(page.locator('main .typed-rail').nth(index).getByText(author, { exact: true })).toBeVisible();
    }
    for (const [index, [title]] of BOOKS.entries()) {
        await expect(page.locator('main .block-container').nth(index)).toContainText(title);
    }

    for (const layout of ['table', 'list', 'board']) {
        await newPage(page, queryPage(layout));
        const editor = page.locator('main textarea.block-input-textarea:visible').last();
        await editor.click();
        await editor.pressSequentially('/query');
        await page.getByRole('button', { name: 'Query', exact: true }).click();
        await chooseOption(page, 'entity-type', `[[${TYPE}]]`);
        if (layout === 'board') await chooseOption(page, 'group-by', PROPERTIES[0]);
        await chooseOption(page, 'layout', layout);
    }

    await newPage(page, SCRATCH_PAGE);
    await saveLastBlock(page, SCRATCH_TEXT);

    // Open and close the right sidebar once, so that the property pages it
    // saves its state in exist for every surface, whichever test runs first.
    await openInSidebar(page);
    await closeSidebarItem(page);

    // Booting on an empty backend creates today's note, with one empty block or
    // two depending on timing. Leave exactly one, with text in it.
    await visit(page, '/');
    const blocks = todaysBlocks(page);
    await expect(blocks.first()).toBeVisible();
    for (let count = await blocks.count(); count > 1; count--) {
        await page.locator('main article').first().locator('textarea.block-input-textarea').last().click();
        await page.keyboard.press('Backspace');
        await expect(blocks).toHaveCount(count - 1);
    }
    const note = page.locator('main article').first().locator('textarea.block-input-textarea');
    await note.click();
    await note.fill(DAILY_TEXT);
    await note.press('Escape');
    // The save is dispatched asynchronously, so the queue can still look idle
    // here; wait for the graph to hold the text first.
    await expect.poll(() => page.evaluate(() => JSON.stringify(
        (window as any).__ATHENS_BEHAVIOR__.snapshot('August')))).toContain(DAILY_TEXT);
    await waitForRemoteIdle(page);
    await visit(page, '/');
    await expect(blocks).toHaveCount(1);
    await expect(blocks).toContainText(DAILY_TEXT);

    await newPage(page, SEEDED_PAGE);
    await waitForRemoteIdle(page);
};

// Fixtures are built with the desktop UI whichever project is running.
const seed = async (browser: Browser) => {
    const context = await browser.newContext({
        ...devices['Desktop Chrome'],
        viewport: { width: 1440, height: 900 },
        baseURL: BACKEND,
        locale: 'en-US',
        timezoneId: 'UTC',
    });
    const page = await context.newPage();
    await page.addInitScript(() => window.localStorage.setItem('E2E_IGNORE_SAVE', 'true'));
    await page.clock.setFixedTime(NOW);
    await bootWithFeatures(page, FEATURES);
    if (!await isSeeded(page)) await createFixtures(page);
    await context.close();
};

// ---------------------------------------------------------------- surfaces

type Surface = {
    name: string,
    // Returns the element to capture, or nothing for the whole viewport.
    open: (page: Page, phone: boolean) => Promise<Locator | void>,
    masks?: (page: Page) => Locator[],
    // Undoes what `open` saved on the server.
    restore?: (page: Page) => Promise<void>,
};

const openDrawer = async (page: Page) => {
    await page.locator(menuButtonLocator).first().click();
    await expect(page.getByRole('button', { name: 'Find or Create a Page' })).toBeInViewport({ ratio: 1 });
};

const querySurface = (layout: string, rendered: (page: Page) => Locator): Surface => ({
    name: `query-${layout}`,
    open: async page => {
        await visitPage(page, queryPage(layout));
        await expect(rendered(page)).toBeVisible();
    },
});

const surfaces: Surface[] = [
    {
        name: 'daily-notes',
        open: async page => {
            await visit(page, '/');
            await expect(page.locator('h1.page-title').first()).toContainText('August 04, 2026');
            await expect(todaysBlocks(page)).toHaveCount(1);
            await expect(todaysBlocks(page)).toContainText(DAILY_TEXT);
        },
    },
    {
        name: 'nested-blocks',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            await expect(page.locator('main span.block').filter({ hasText: 'take notes' })).toBeVisible();
        },
    },
    {
        name: 'typed-block',
        open: async page => {
            await visitPage(page, TYPED_PAGE);
            const rails = page.locator('main .typed-rail');
            await expect(rails).toHaveCount(BOOKS.length);
            for (const [index, [, ...values]] of BOOKS.entries()) {
                for (const value of values) {
                    await expect(rails.nth(index).getByText(value, { exact: true })).toBeVisible();
                }
            }
        },
    },
    querySurface('table', page => page.locator('main .board-el').getByRole('heading', { name: 'Title', exact: true })),
    querySurface('list', page => page.locator('main .query-list .query-list-row').filter({ hasText: BOOKS[0][0] })),
    querySurface('board', page => page.locator('main .board-el').getByRole('heading', { name: 'Borges', exact: true })),
    {
        name: 'all-pages',
        open: async page => {
            await visit(page, '/pages');
            await expect(page.getByRole('row').filter({ hasText: TYPE }).first()).toBeVisible();
            // Title is the only order with no ties (see visual.spec.ts).
            await page.getByRole('button', { name: 'Title', exact: true }).click();
            await expect(page.getByRole('row').filter({ hasText: ':entity/type' })).toBeInViewport();
        },
        // Modified and Created: the seed pages get theirs when the server
        // starts. These columns are not rendered on a phone.
        masks: page => [
            page.locator('[role="row"] > [role="cell"]:nth-of-type(3)'),
            page.locator('[role="row"] > [role="cell"]:nth-of-type(4)'),
        ],
    },
    {
        name: 'graph',
        open: async page => {
            await visit(page, '/graph');
            await expect(page.getByText('Forces', { exact: true })).toBeVisible();
            await expect(page.locator('canvas').first()).toBeVisible();
        },
    },
    {
        name: 'settings',
        open: async (page, phone) => {
            // From a page, so that nothing time-dependent is behind the dialog.
            await visitPage(page, NESTED_PAGE);
            if (phone) await openDrawer(page);
            await page.getByRole('button', { name: 'Settings', exact: true }).click();
            const dialog = page.getByRole('dialog').filter({ hasText: 'Settings' });
            await expect(dialog.getByRole('tab').first()).toBeVisible();
            await expect(dialog.getByText('e2e@athens.test')).toBeVisible();
        },
    },
    {
        // The drawer on a phone. On a desktop the sidebar is docked and in
        // every other shot, so it is captured on its own.
        name: 'left-sidebar',
        open: async (page, phone) => {
            await visitPage(page, NESTED_PAGE);
            if (phone) await openDrawer(page);
            await expect(page.locator('.pinned-query').first()).toBeVisible();
            if (!phone) return leftDrawer(page);
        },
    },
    {
        name: 'right-sidebar',
        // Not the toolbar button: on a phone it opens a drawer that can stay
        // empty although the sidebar has items.
        open: async page => openInSidebar(page),
        restore: async page => {
            // Nothing to close if `open` failed before the sidebar showed.
            if (await page.locator('#right-sidebar').isVisible()) await closeSidebarItem(page);
        },
    },
    {
        name: 'search',
        open: async (page, phone) => {
            await visitPage(page, NESTED_PAGE);
            if (phone) await openDrawer(page);
            await page.getByRole('button', { name: 'Find or Create a Page' }).click();
            await page.locator(athenaInputFieldLocator).fill('Books as');
            const dialog = page.getByRole('dialog', { name: 'Find or create a page' });
            for (const layout of ['table', 'list', 'board']) {
                await expect(dialog.getByText(queryPage(layout)).first()).toBeVisible();
            }
        },
    },
    {
        name: 'block-menu',
        open: async (page, phone) => {
            await visitPage(page, NESTED_PAGE);
            const anchor = page.locator('main').getByRole('button', { name: 'Block anchor' }).first();
            if (phone) await anchor.tap();
            else await anchor.click({ button: 'right' });
            await expect(page.locator('.app-context-menu').getByRole('menuitem').first()).toBeVisible();
        },
    },
    {
        name: 'slash-menu',
        open: async page => {
            await visitPage(page, SCRATCH_PAGE);
            // The page's only block; its textarea lies over the rendered text.
            await page.locator('main textarea.block-input-textarea').click();
            const editor = page.locator('main textarea.block-input-textarea:focus');
            // Also repairs what an interrupted run may have left.
            await editor.fill(SCRATCH_TEXT);
            await editor.press('End');
            await editor.pressSequentially(' /');
            await expect(page.locator('[id^="dropdown-item-"]').first()).toBeVisible();
        },
        restore: async page => {
            await page.keyboard.press('Escape');
            const editor = page.locator('main textarea.block-input-textarea:focus');
            await editor.fill(SCRATCH_TEXT);
            await editor.press('Escape');
            await waitForRemoteIdle(page);
        },
    },
];

// ------------------------------------------------------------------- tests

test.use({ baseURL: BACKEND, actionTimeout: 15_000 });

test.beforeAll(async ({ browser }) => {
    test.setTimeout(300_000);
    await seed(browser);
});

// Toggled through the UI; the choice is kept in localStorage, so it survives
// the full loads the surfaces do.
const useDarkTheme = async (page: Page, phone: boolean) => {
    if (phone) await openDrawer(page);
    await page.getByRole('button', { name: 'Toggle dark theme' }).click();
    await expect(page.locator('body')).toHaveClass(/\bis-theme-dark\b/);
};

for (const theme of ['light', 'dark']) {
    test.describe(theme, () => {
        for (const surface of surfaces) {
            test(`${surface.name} (${theme})`, async ({ page, hasTouch }) => {
                const phone = !!hasTouch;
                await page.clock.setFixedTime(NOW);
                await bootWithFeatures(page, FEATURES);
                if (theme === 'dark') await useDarkTheme(page, phone);

                try {
                    const target = await surface.open(page, phone) || page;
                    // Off whatever was clicked last: hovering a block shows
                    // its toggle.
                    await page.mouse.move(0, 0);
                    await waitForStableLayout(page);
                    await expect(target).toHaveScreenshot(`${surface.name}-${theme}.png`, {
                        stylePath: path.join(__dirname, 'surfaces.css'),
                        // The config allows 2% of the image to differ, which
                        // lets a moved toolbar or a changed row height through.
                        // These shots repeat exactly, so allow nothing
                        // (`threshold` still absorbs faint anti-aliasing).
                        maxDiffPixels: 0,
                        mask: surface.masks?.(page),
                    });
                } finally {
                    // Also after a failed screenshot, or every later shot
                    // would show what this one left behind.
                    await surface.restore?.(page);
                }
            });
        }
    });
}
