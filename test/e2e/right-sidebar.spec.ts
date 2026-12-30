import { test } from './web-test';
import { expect, type Page } from '@playwright/test';
import { bootWithFeatures, createPage, deleteCurrentPage, exactBlock, isNarrow, openCurrentPageInSidebar, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

// Regression, two halves. The graph replaces the whole database when it loads,
// and views that did not hear of it showed an empty sidebar until something was
// written. On a phone the saved sidebar must still not cover the page on load,
// while opening something new must show the drawer.
test('a saved sidebar is there after a reload, and a phone drawer starts closed', async ({ page }) => {
    await bootWithFeatures(page, {});
    const stamp = Date.now().toString(36);
    const titles = [`sidebar reload ${stamp}`, `sidebar second ${stamp}`];
    await createPage(page, titles[0]);
    await saveLastBlockAndEnter(page, 'sidebar body text');
    await openCurrentPageInSidebar(page, titles[0]);

    await page.reload();
    if (isNarrow(page)) {
        // "Show", not "Hide": the drawer did not open by itself.
        await page.getByRole('button', { name: 'Show right sidebar' }).click();
    }
    const sidebar = page.locator('#right-sidebar');
    await expect(sidebar.getByText(titles[0]).first()).toBeAttached();

    // The drawer covers the page.
    if (isNarrow(page)) {
        await sidebar.getByRole('button', { name: 'Close right sidebar' }).tap();
        await expect(sidebar).toHaveCount(0);
    }
    await createPage(page, titles[1]);
    await openCurrentPageInSidebar(page, titles[1]);

    // Saved on the user's page, so take both out again.
    for (const title of titles) {
        const header = sidebar.getByRole('button', { name: title, exact: true }).locator('..');
        await header.getByRole('button', { name: 'Remove from sidebar' }).click();
        await expect(sidebar.getByRole('button', { name: title, exact: true })).toHaveCount(0);
        await waitForRemoteIdle(page);
    }
});

test('sidebar items can be reordered with the mouse and with the keyboard', async ({ page }) => {
    await bootWithFeatures(page, {});
    const stamp = Date.now().toString(36);
    const titles = [`sidebar drag ${stamp}`, `sidebar drop ${stamp}`];
    const sidebar = page.locator('#right-sidebar');
    const headers = sidebar.getByRole('button', { name: new RegExp(`^sidebar (drag|drop) ${stamp}`) });
    for (const title of titles) {
        await createPage(page, title);
        await openCurrentPageInSidebar(page, title);
        // The drawer covers the page.
        if (isNarrow(page)) {
            await sidebar.getByRole('button', { name: 'Close right sidebar' }).tap();
            await expect(sidebar).toHaveCount(0);
        }
    }
    if (isNarrow(page)) {
        await page.getByRole('button', { name: 'Show right sidebar' }).click();
    }
    await expect(headers).toHaveCount(2);
    const before = await headers.allInnerTexts();
    const swapped = [before[1], before[0]];

    // Close both items so that their headers are on screen together. At the
    // left end: in a narrow drawer the item's buttons cover the middle.
    for (const index of [0, 1]) {
        await headers.nth(index).click({ position: { x: 8, y: 10 } });
        await expect(headers.nth(index).locator('xpath=../..').locator('.node-page')).toHaveCount(0);
        await waitForRemoteIdle(page);
    }

    const from = (await headers.nth(1).boundingBox())!;
    const to = (await headers.nth(0).boundingBox())!;
    await page.mouse.move(from.x + 8, from.y + from.height / 2);
    await page.mouse.down();
    await page.mouse.move(to.x + 8, to.y + 2, { steps: 20 });
    await page.mouse.up();
    await expect(headers).toHaveText(swapped);
    await waitForRemoteIdle(page);

    // Shown only while it has focus; it is the keyboard's way to drag.
    const handle = sidebar.getByRole('button', { name: `Reorder ${swapped[1]}`, exact: true });
    await handle.focus();
    await page.keyboard.press('Space');
    await expect(handle).toHaveAttribute('aria-pressed', 'true');
    await page.keyboard.press('ArrowUp');
    // The announcement follows the move, so the drop lands on the new place.
    // Over the other item, not merely over itself, which it is from the start.
    await expect(page.getByRole('status').filter({ hasText: /item (\S+) was moved over droppable area (?!\1\b)/ }))
        .toBeAttached();
    await page.keyboard.press('Space');
    await expect(headers).toHaveText(before);
    await waitForRemoteIdle(page);

    for (const title of titles) {
        const header = sidebar.getByRole('button', { name: title, exact: true }).locator('..');
        await header.getByRole('button', { name: 'Remove from sidebar' }).click();
        await expect(sidebar.getByRole('button', { name: title, exact: true })).toHaveCount(0);
        await waitForRemoteIdle(page);
    }
});

// Regression: the breadcrumb looked for a class that no element had, so it
// always left for the page and the sidebar stayed as it was.
test('a breadcrumb in the sidebar changes the sidebar, not the page', async ({ page }) => {
    await bootWithFeatures(page, {});
    const title = `sidebar crumb ${Date.now().toString(36)}`;
    await createPage(page, title);
    await saveLastBlockAndEnter(page, 'crumb block');
    await exactBlock(page, 'crumb block').first().locator('xpath=ancestor::*[contains(@class,"block-container")][1]')
        .locator('.anchor').first().click({ button: 'right' });
    await page.getByRole('menuitem', { name: 'Open in right sidebar' }).click();
    const sidebar = page.locator('#right-sidebar');
    // The item and the page in it both carry the class.
    await expect(sidebar.locator('.block-page')).not.toHaveCount(0);
    const url = page.url();

    await sidebar.locator('.block-page').first().getByText(title, { exact: true }).click();
    await expect(sidebar.locator('.node-page')).not.toHaveCount(0);
    await expect(sidebar.locator('.block-page')).toHaveCount(0);
    expect(page.url()).toBe(url);
});

// Regression, two halves: deleting a page passed its title where the item's
// uid was expected, so the item stayed; and removing the last item toggled the
// sidebar instead of closing it, which opened one that was closed.
test('deleting a page takes it out of the sidebar and leaves a closed sidebar closed', async ({ page }) => {
    test.skip(isNarrow(page), 'a phone drawer has its own open state');
    await bootWithFeatures(page, {});
    const title = `sidebar delete ${Date.now().toString(36)}`;
    await createPage(page, title);
    await openCurrentPageInSidebar(page, title);
    const toolbar = page.locator('.toolbar');
    await toolbar.getByRole('button', { name: 'Hide right sidebar' }).click();
    await expect(toolbar.getByRole('button', { name: 'Show right sidebar' })).toBeVisible();
    await waitForRemoteIdle(page);

    await deleteCurrentPage(page);
    await expect(toolbar.getByRole('button', { name: 'Show right sidebar' })).toBeVisible();
    await toolbar.getByRole('button', { name: 'Show right sidebar' }).click();
    await expect(page.locator('#right-sidebar')).toBeVisible();
    // An item left behind shows again as soon as a page has that title.
    await createPage(page, title);
    await expect(page.locator('#right-sidebar').getByText(title)).toHaveCount(0);
    await deleteCurrentPage(page);
});

test('deleting the open page from the phone\'s drawer leaves that page', async ({ page }) => {
    test.skip(!isNarrow(page), 'only a phone has the drawer');
    await bootWithFeatures(page, {});
    const stamp = Date.now().toString(36);
    const titles = [`drawer before ${stamp}`, `drawer deleted ${stamp}`];
    const sidebar = page.locator('#right-sidebar');
    await createPage(page, titles[0]);
    await openCurrentPageInSidebar(page, titles[0]);
    await sidebar.getByRole('button', { name: 'Close right sidebar' }).tap();
    await createPage(page, titles[1]);
    await openCurrentPageInSidebar(page, titles[1]);
    await sidebar.getByRole('button', { name: 'Page menu' }).first().tap();
    await page.getByRole('menuitem', { name: 'Delete page' }).tap();
    await waitForRemoteIdle(page);
    await expect(page.locator('main h1.page-title').first()).toContainText(titles[0]);
    await expect.poll(() => page.url()).not.toContain(encodeURIComponent(titles[1]));
});

test('"Open in main view" in the phone\'s drawer shows the page', async ({ page }) => {
    test.skip(!isNarrow(page), 'only a phone has the drawer');
    await bootWithFeatures(page, {});
    const stamp = Date.now().toString(36);
    const titles = [`main view one ${stamp}`, `main view two ${stamp}`];
    const sidebar = page.locator('#right-sidebar');
    await createPage(page, titles[0]);
    await openCurrentPageInSidebar(page, titles[0]);
    // The page is there already, and then it is not.
    await sidebar.getByRole('button', { name: 'Open in main view' }).first().tap();
    await expect(sidebar).toHaveCount(0);
    await createPage(page, titles[1]);
    await openCurrentPageInSidebar(page, titles[1]);
    await sidebar.getByRole('button', { name: titles[0], exact: true }).locator('..')
        .getByRole('button', { name: 'Open in main view' }).tap();
    await expect(sidebar).toHaveCount(0);
    await expect(page.locator('main h1.page-title').first()).toContainText(titles[0]);
    await page.goBack();
    await expect(page.locator('main h1.page-title').first()).toContainText(titles[1]);
});

// The block has an editor in the drawer and one on the page behind it.
test('a block edited in the phone\'s drawer has its editing bar on the page too', async ({ page }) => {
    test.skip(!isNarrow(page), 'only a phone has the drawer');
    await bootWithFeatures(page, {});
    const title = `drawer twice ${Date.now().toString(36)}`;
    const sidebar = page.locator('#right-sidebar');
    const bar = page.getByRole('toolbar', { name: 'Editing' });
    await createPage(page, title);
    await saveLastBlockAndEnter(page, 'open in two places');
    await openCurrentPageInSidebar(page, title);
    await sidebar.locator('.block-body').first().tap();
    await expect(bar).toBeVisible();
    await page.goBack();
    await expect(sidebar).toHaveCount(0);
    await page.locator('main .block-body').first().tap();
    await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveCount(1);
    await expect(bar).toBeVisible();
});

// Each copy has a textarea of its own, and types into the text that it shows.
for (const [first, second] of [['main', '#right-sidebar'], ['#right-sidebar', 'main']]) {
    test(`a block open in two places keeps what was typed in ${first} when typing goes on in ${second}`, async ({ page }) => {
        test.skip(isNarrow(page) && first === 'main', 'the drawer covers the page');
        await bootWithFeatures(page, {});
        const title = `two places ${Date.now().toString(36)}`;
        await createPage(page, title);
        await saveLastBlockAndEnter(page, 'hello');
        await openCurrentPageInSidebar(page, title);
        const body = (place: string) => page.locator(`${place} .block-body`).first();
        const editor = (place: string) => body(place).locator('textarea');
        // The first click shows both textareas, and can focus the other one.
        const edit = async (place: string) => {
            await body(place).click();
            await editor(place).click();
            await expect(editor(place)).toBeFocused();
        };

        await edit(first);
        await page.keyboard.press('End');
        await page.keyboard.type(' one');
        // The autosave's 2s, and the graph's answer.
        await expect(editor(second)).toHaveValue('hello one', { timeout: 10_000 });
        await expect(editor(first)).toHaveValue('hello one');

        if (isNarrow(page)) {
            await page.goBack();
            await expect(page.locator('#right-sidebar')).toHaveCount(0);
        }
        await edit(second);
        await page.keyboard.press('End');
        await page.keyboard.type(' two');
        await expect(editor(second)).toHaveValue('hello one two');
        await page.keyboard.press('Escape');
        await expect(body(second).locator('span.block')).toHaveText('hello one two');
        await waitForRemoteIdle(page);
        await page.reload();
        await expect(body('main').locator('span.block')).toHaveText('hello one two');
    });
}

test('an open page has its title once, and a closed one keeps it', async ({ page }) => {
    await bootWithFeatures(page, {});
    const title = `sidebar title ${Date.now().toString(36)}`;
    await createPage(page, title);
    await openCurrentPageInSidebar(page, title);
    const sidebar = page.getByRole('complementary', { name: 'Right sidebar' });
    await expect(sidebar.getByText('Sidebar', { exact: true })).toHaveCount(0);
    const header = sidebar.getByRole('button', { name: title, exact: true });
    const inHeader = async () => (await header.getByText(title).boundingBox())!.width;
    await expect(sidebar.locator('h1.page-title')).toContainText(title);
    await expect.poll(inHeader).toBeLessThan(2);

    await header.click({ position: { x: 8, y: 10 } });
    await expect(sidebar.locator('h1.page-title')).toHaveCount(0);
    await expect.poll(inHeader).toBeGreaterThan(20);

    await header.locator('..').getByRole('button', { name: 'Remove from sidebar' }).click();
    await expect(header).toHaveCount(0);
    await waitForRemoteIdle(page);
});
