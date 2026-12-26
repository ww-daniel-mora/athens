import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';
import { expectNoSidewaysScroll, fakeKeyboard, KEYBOARD, visitPage, waitForStableLayout } from './state-utils';

// Comment threads on a narrow phone, where they sit under their block.

test.use({ viewport: { width: 390, height: 844 }, hasTouch: true });

const panel = (page: Page) => page.locator('.comments-panel');
const composer = (page: Page) => panel(page).getByPlaceholder('Write your comment here');
const comment = (page: Page, text: string) => panel(page).locator('span.block:visible').filter({ hasText: text });
const disclosure = (page: Page, count: string) => panel(page).getByRole('button', { name: new RegExp(count) });

const send = async (page: Page, text: string) => {
    await expect(composer(page)).toBeFocused();
    await composer(page).pressSequentially(text, { delay: 10 });
    // The keyboard's Send key.
    await composer(page).press('Enter');
    await expect(comment(page, text)).toBeVisible();
    await waitForRemoteIdle(page);
    // Ready for the next one, with the keyboard still up.
    await expect(composer(page)).toBeFocused();
    await expect(composer(page)).toHaveValue('');
};

// The buttons of a thread, and its marker on the block, that are smaller than a
// finger.
const small = (page: Page) => page.locator('.comments-panel button:visible, main .comment-chip:visible').evaluateAll(buttons => buttons
    .map(b => ({ name: b.getAttribute('aria-label') ?? b.textContent, box: b.getBoundingClientRect() }))
    .filter(({ box }) => box.width < 43.5 || box.height < 43.5)
    .map(({ name, box }) => `${name}: ${Math.round(box.width)}x${Math.round(box.height)}`));

const expectUsable = async (page: Page) => {
    await waitForStableLayout(page);
    expect(await small(page)).toEqual([]);
    await expectNoSidewaysScroll(page);
};

const expectAboveKeyboard = async (page: Page, target: Locator) => {
    const bar = page.locator('.editing-bar');
    await expect(bar).toBeVisible();
    await expect.poll(async () => {
        const box = (await target.boundingBox())!;
        const barTop = (await bar.boundingBox())!.y;
        const keyboardTop = page.viewportSize()!.height - KEYBOARD;
        return [barTop - keyboardTop < 0, Math.max(0, Math.round(box.y + box.height - barTop))];
    }, 'the bar above the keyboard, and how far the composer reaches under it').toEqual([true, 0]);
};

test('a thread is written, read, replied to, resolved and closed by touch', async ({ page }) => {
    test.setTimeout(120_000);
    await page.addInitScript(fakeKeyboard);
    await bootWithFeatures(page, { comments: true });
    const title = `phone comments ${Date.now().toString(36)}`;
    await createPage(page, title);
    // Enough blocks that the last one is at the bottom of the screen.
    await page.locator('.block-container').first().tap();
    for (let i = 1; i <= 12; i++) await saveLastBlockAndEnter(page, `row ${i}`);
    await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();

    const row = page.locator('main .block-container').filter({ hasText: 'row 12' }).last();
    await row.locator('[aria-label="Block anchor"]').tap();
    await page.getByRole('menuitem', { name: 'Add comment' }).tap();
    await expect(composer(page)).toBeFocused();
    await page.evaluate(height => (window as any).__keyboard(height), KEYBOARD);
    await expectAboveKeyboard(page, composer(page));
    await send(page, 'opening remark');
    // The composer is still there for more, and still in sight.
    await expectAboveKeyboard(page, composer(page));
    await expectUsable(page);
    await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();
    await page.evaluate(() => (window as any).__keyboard(0));

    // Read it back and reply.
    await visitPage(page, title);
    await expect(comment(page, 'opening remark')).toHaveCount(0);
    await disclosure(page, '1 comment').tap();
    await expect(comment(page, 'opening remark')).toBeVisible();
    await composer(page).tap();
    await page.evaluate(height => (window as any).__keyboard(height), KEYBOARD);
    await expectAboveKeyboard(page, composer(page));
    await send(page, 'a reply by thumb');
    await expect(disclosure(page, '2 comments')).toBeVisible();
    await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();
    await page.evaluate(() => (window as any).__keyboard(0));
    await expectUsable(page);

    // Close it, and open it again.
    await disclosure(page, '2 comments').tap();
    await expect(comment(page, 'a reply by thumb')).toHaveCount(0);
    await expect(composer(page)).toHaveCount(0);
    await expectUsable(page);
    await disclosure(page, '2 comments').tap();
    await expect(comment(page, 'a reply by thumb')).toBeVisible();

    await panel(page).getByRole('button', { name: 'Resolve' }).tap();
    await expect(disclosure(page, '2 comments')).toHaveCount(0);
    await expectUsable(page);
    await panel(page).getByRole('button', { name: /1 resolved · Show/ }).tap();
    // It was open when it was resolved.
    await expect(disclosure(page, '2 comments')).toHaveAttribute('aria-expanded', 'true');
    await expect(comment(page, 'a reply by thumb')).toBeVisible();
    await panel(page).getByRole('button', { name: 'Reopen' }).tap();
    await expect(panel(page).getByText(/resolved/)).toHaveCount(0);
    await waitForRemoteIdle(page);
});

test('a composer left empty closes', async ({ page }) => {
    await bootWithFeatures(page, { comments: true });
    await createPage(page, `phone composer ${Date.now().toString(36)}`);
    await page.locator('.block-container').first().tap();
    await saveLastBlockAndEnter(page, 'nothing to say');
    await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();
    await page.locator('main .block-container [aria-label="Block anchor"]').first().tap();
    await page.getByRole('menuitem', { name: 'Add comment' }).tap();
    await expect(composer(page)).toBeFocused();
    await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();
    await expect(composer(page)).toHaveCount(0);
});

test('with comments hidden, a composer closes after its comment is sent', async ({ page }) => {
    await bootWithFeatures(page, { comments: true });
    await createPage(page, `phone hidden comments ${Date.now().toString(36)}`);
    await page.locator('.block-container').first().tap();
    await saveLastBlockAndEnter(page, 'quiet block');
    await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();
    await page.locator('.toolbar').getByRole('button', { name: 'More' }).tap();
    await page.getByRole('menuitem', { name: 'Hide comments' }).tap();
    try {
        await page.locator('main .block-container [aria-label="Block anchor"]').first().tap();
        await page.getByRole('menuitem', { name: 'Add comment' }).tap();
        await send(page, 'said in passing');
        await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();
        await expect(composer(page)).toHaveCount(0);
        await expect(panel(page)).toHaveCount(0);
    } finally {
        await page.locator('.toolbar').getByRole('button', { name: 'More' }).tap();
        await page.getByRole('menuitem', { name: 'Show comments' }).tap();
    }
});

test('hiding the keyboard keeps what was changed in a comment', async ({ page }) => {
    await bootWithFeatures(page, { comments: true });
    await createPage(page, `phone comment edit ${Date.now().toString(36)}`);
    await page.locator('.block-container').first().tap();
    await saveLastBlockAndEnter(page, 'a block');
    await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();
    await page.locator('main .block-container').filter({ hasText: 'a block' }).last().locator('[aria-label="Block anchor"]').tap();
    await page.getByRole('menuitem', { name: 'Add comment' }).tap();
    await send(page, 'first words');

    await panel(page).getByRole('button', { name: 'Comment actions' }).first().tap();
    await page.getByRole('menuitem', { name: 'Edit', exact: true }).tap();
    const editor = panel(page).locator('textarea.block-input-textarea').first();
    await expect(editor).toHaveValue('first words');
    await editor.tap();
    await page.keyboard.press('End');
    await page.keyboard.type(' and more');
    await page.locator('.editing-bar').getByRole('button', { name: 'Hide keyboard' }).tap();
    await expect(editor).not.toBeFocused();
    await expect(editor).toHaveValue('first words and more');
    await editor.tap();
    await editor.press('Enter');
    await expect(comment(page, 'first words and more')).toBeVisible();
});
