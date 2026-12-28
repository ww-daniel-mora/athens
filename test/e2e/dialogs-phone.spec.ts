import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

// Below md a dialog takes the screen or a sheet on its bottom edge, and back
// closes it.

test.use({ viewport: { width: 412, height: 840 }, hasTouch: true });

const onTheBottomEdge = async (page: Page, target: Locator) => {
    const { width, height } = page.viewportSize()!;
    await expect.poll(async () => {
        const box = await target.boundingBox();
        return box && [box.x, box.width, box.y + box.height].map(Math.round);
    }).toEqual([0, width, height]);
};

const fresh = async (page: Page, name: string) => {
    await bootWithFeatures(page);
    const title = `${name} ${Date.now().toString(36)}`;
    await createPage(page, title);
    // The caret lands in a new page a moment after the page is shown.
    await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(1);
    await page.keyboard.press('Escape');
    await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(0);
    return title;
};

test('help takes the screen', async ({ page }) => {
    await fresh(page, 'phone help');
    const help = page.getByRole('dialog').filter({ hasText: 'Help' });
    const openHelp = async () => {
        await page.locator('.toolbar').getByRole('button', { name: 'More' }).tap();
        await page.getByRole('menuitem', { name: 'Help' }).tap();
        await expect(help).toBeVisible();
    };
    await openHelp();
    const { width, height } = page.viewportSize()!;
    await expect.poll(async () => {
        const box = (await help.boundingBox())!;
        return [box.x, box.y, box.width, box.height >= height].map(v => typeof v === 'number' ? Math.round(v) : v);
    }).toEqual([0, 0, width, true]);
    await help.getByRole('button', { name: 'Close' }).tap();
    await expect(help).toBeHidden();
    await openHelp();
    await page.goBack();
    await expect(help).toBeHidden();
});

test('a confirmation is a sheet, and confirms', async ({ page }) => {
    const other = await fresh(page, 'phone merge into');
    const title = await fresh(page, 'phone merge from');
    const confirm = page.getByRole('alertdialog');
    const heading = page.locator('h1.page-title .block').first();
    // Renaming a page to the name of another asks whether to merge them.
    const ask = async () => {
        // The title's editor lies over its text once mounted.
        await page.locator('h1.page-title').first().tap();
        const input = page.locator('h1.page-title textarea');
        await input.fill(other);
        // Leaving the title renames the page.
        await input.blur();
        await expect(confirm).toBeVisible();
    };
    await ask();
    await onTheBottomEdge(page, confirm);
    await page.goBack();
    await expect(confirm).toBeHidden();
    await expect(heading).toHaveText(title);
    await ask();
    await confirm.getByRole('button', { name: 'Merge' }).tap();
    await expect(confirm).toBeHidden();
    await expect(heading).toHaveText(other);
    await waitForRemoteIdle(page);
});

test('the name prompt for a type is a sheet above the keyboard', async ({ page }) => {
    await fresh(page, 'phone prompt');
    const prompt = page.getByRole('dialog').filter({ hasText: 'Make a type' });
    await page.evaluate(() => {
        const w: any = window;
        const c = w.cljs.core;
        w.re_frame.core.dispatch(c.vector(c.keyword('athens.features.types.impl.naming', 'prompt'), 'no-such-block'));
    });
    await expect(prompt).toBeVisible();
    await onTheBottomEdge(page, prompt);
    await expect(prompt.getByRole('textbox')).toBeFocused();
    await page.goBack();
    await expect(prompt).toBeHidden();
});

test('on a wide screen the name prompt is as wide as other dialogs', async ({ page }) => {
    await page.setViewportSize({ width: 1280, height: 800 });
    await fresh(page, 'wide prompt');
    await page.evaluate(() => {
        const w: any = window;
        const c = w.cljs.core;
        w.re_frame.core.dispatch(c.vector(c.keyword('athens.features.types.impl.naming', 'prompt'), 'no-such-block'));
    });
    const prompt = page.getByRole('dialog').filter({ hasText: 'Make a type' });
    await expect.poll(async () => Math.round((await prompt.boundingBox())?.width ?? 0)).toBe(512);
});

// The picker fetches its emoji from a CDN, so nothing here picks one.
test('the emoji picker is a sheet', async ({ page }) => {
    await bootWithFeatures(page, { reactions: true });
    await createPage(page, `phone emoji ${Date.now().toString(36)}`);
    await page.locator('.block-container').first().tap();
    await saveLastBlockAndEnter(page, 'react to me');
    await page.keyboard.press('Escape');
    await page.getByRole('button', { name: 'Block anchor' }).first().tap();
    await page.getByRole('menuitem', { name: '👍' }).tap();
    const picker = page.locator('emoji-picker');
    const open = () => page.locator('.block-reactions button').last().tap();
    await open();
    await expect(picker).toBeVisible();
    await onTheBottomEdge(page, page.locator('[data-scope="popover"][data-part="content"]').filter({ has: picker }));
    await page.goBack();
    await expect(picker).toBeHidden();
});
