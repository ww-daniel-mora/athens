import { expect, Locator, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { bootWithFeatures, createPage, exactBlock, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';
import { waitForStableLayout } from './state-utils';

// Ticket M2-1 of MOBILE_EXPERIENCE_PLAN.md: the editing bar gives a block's
// keyboard-only actions a touch path.

const bar = (page: Page) => page.locator('.editing-bar');
const button = (page: Page, name: string) => bar(page).getByRole('button', { name, exact: true });
const editor = (page: Page) => page.locator('textarea.block-input-textarea:focus');

// How deep in the outline the focused block is, and where its caret is.
const editorState = (page: Page) => page.evaluate(() => {
    const element = document.activeElement as HTMLTextAreaElement;
    if (!element?.matches('textarea.block-input-textarea')) return null;
    let depth = 0;
    for (let el = element.parentElement; el; el = el.parentElement) {
        if (el.matches('.block-container')) depth++;
    }
    return { value: element.value, caret: element.selectionStart, depth };
});

const expectEditor = async (page: Page, value: string, caret: number, depth: number) => {
    await expect.poll(() => editorState(page)).toEqual({ value, caret, depth });
    // Once the server has answered, nothing else is going to move the focus.
    await waitForRemoteIdle(page);
    await waitForStableLayout(page);
    expect(await editorState(page)).toEqual({ value, caret, depth });
};

// A page holding the blocks "one", "two", "three", with no editor focused.
const threeBlocks = async (page: Page, name: string) => {
    await bootWithFeatures(page);
    await createPage(page, `${name} ${Date.now().toString(36)}`);
    await page.locator('.block-container').first().click();
    for (const text of ['one', 'two', 'three']) await saveLastBlockAndEnter(page, text);
};

// The box holding a block's rendered text and, once it is mounted, its editor.
const blockContent = (page: Page, text: string) =>
    page.locator('.block-content').filter({ has: exactBlock(page, text) });

const editBlock = async (page: Page, text: string, caret: number) => {
    await blockContent(page, text).tap();
    await expect(editor(page)).toHaveValue(text);
    await editor(page).evaluate((el: HTMLTextAreaElement, at) => el.setSelectionRange(at, at), caret);
};

const box = async (target: Locator) => (await target.boundingBox())!;

test('the editing bar is there on a coarse pointer only', async ({ page }) => {
    await threeBlocks(page, 'bar presence');
    await expect(editor(page)).toBeVisible();
    const coarse = await page.evaluate(() => window.matchMedia('(pointer: coarse)').matches);
    // Not merely hidden: at a fine pointer it is not in the DOM.
    await expect(bar(page)).toHaveCount(coarse ? 1 : 0);
});

test.describe('by touch', () => {
    test.use({ hasTouch: true });

    test('indent, outdent, undo and redo keep the editor and its caret', async ({ page }) => {
        await threeBlocks(page, 'bar moves');
        await editBlock(page, 'two', 1);
        await expectEditor(page, 'two', 1, 1);
        await expect(button(page, 'Outdent')).toBeDisabled();
        await expect(button(page, 'Redo')).toBeDisabled();

        await button(page, 'Indent').tap();
        await expectEditor(page, 'two', 1, 2);
        // It is now the first child of "one".
        await expect(button(page, 'Indent')).toBeDisabled();
        // A tap on a disabled button leaves the editor alone.
        await button(page, 'Indent').tap({ force: true });
        await expectEditor(page, 'two', 1, 2);

        await button(page, 'Outdent').tap();
        await expectEditor(page, 'two', 1, 1);

        await button(page, 'Undo').tap();
        await expectEditor(page, 'two', 1, 2);
        await button(page, 'Redo').tap();
        await expectEditor(page, 'two', 1, 1);

        await editBlock(page, 'one', 0);
        await expect(button(page, 'Indent')).toBeDisabled();
        await expect(button(page, 'Outdent')).toBeDisabled();
    });

    test('[[, / and hide keyboard work as typing does', async ({ page }) => {
        await threeBlocks(page, 'bar menus');
        await editBlock(page, 'two', 3);

        await button(page, 'Insert page link').tap();
        await expect(editor(page)).toHaveValue('two[[]]');
        await expect(editor(page)).toHaveJSProperty('selectionStart', 5);
        await expect(page.locator('.autocomplete-popover')).toBeVisible();
        await page.keyboard.type('bar menus');
        await page.locator('[id^="inline-search-item"]').first().tap();
        await expect(editor(page)).toHaveValue(/^two\[\[bar menus \w+\]\]$/);
        await expect(page.locator('.autocomplete-popover')).toBeHidden();

        await editor(page).fill('');
        await button(page, 'Commands').tap();
        await expect(editor(page)).toHaveValue('/');
        await page.locator('[id^="dropdown-item-"]').filter({ hasText: 'Todo' }).tap();
        await expect(editor(page)).toHaveValue('{{[[TODO]]}} ');

        // With a menu open, one tap still puts the keyboard away.
        await button(page, 'Commands').tap();
        await expect(page.locator('.autocomplete-popover')).toBeVisible();
        await button(page, 'Hide keyboard').tap();
        await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(0);
        await expect(page.locator('.autocomplete-popover')).toBeHidden();
        await expect(bar(page)).toHaveCount(0);
    });

    test('the bar passes axe in both themes', async ({ page }) => {
        await threeBlocks(page, 'bar axe');
        for (const theme of ['light', 'dark']) {
            if (theme === 'dark') {
                await page.keyboard.press('Alt+t');
                await expect(page.locator('body')).toHaveClass(/\bis-theme-dark\b/);
            }
            await editBlock(page, 'two', 3);
            await page.waitForFunction(() => document.getAnimations().every(a =>
                a.playState !== 'running' || a.effect?.getComputedTiming().iterations === Infinity));
            const { violations } = await new AxeBuilder({ page }).include('.editing-bar').analyze();
            expect(violations.map(v => v.id), `${theme} theme`).toEqual([]);
        }
    });

    test('the bar sits on the keyboard, and the block and its menu stay above it', async ({ page }) => {
        test.setTimeout(120_000);
        // As in keyboard.spec.ts: only the visual viewport shrinks.
        await page.addInitScript(() => {
            const viewport = window.visualViewport!;
            const real = Object.getOwnPropertyDescriptor(VisualViewport.prototype, 'height')!.get!;
            let covered = 0;
            Object.defineProperty(viewport, 'height', { get: () => real.call(viewport) - covered });
            (window as any).__keyboard = (height: number) => {
                covered = height;
                viewport.dispatchEvent(new Event('resize'));
            };
        });
        await threeBlocks(page, 'bar keyboard');
        for (let i = 1; i <= 25; i++) await saveLastBlockAndEnter(page, `row ${i}`);

        const viewportHeight = page.viewportSize()!.height;
        const bottomEdge = async () => { const b = await box(bar(page)); return b.y + b.height; };
        await expect.poll(bottomEdge).toBeCloseTo(viewportHeight, 0);

        // Editing begins on a block that the bar is about to cover.
        await button(page, 'Hide keyboard').tap();
        await expect(bar(page)).toHaveCount(0);
        const last = blockContent(page, 'row 25');
        await last.evaluate(el => el.scrollIntoView({ block: 'end' }));
        await waitForStableLayout(page);
        await last.tap();
        await expect(editor(page)).toHaveValue('row 25');
        await expect(bar(page)).toBeVisible();
        const clear = () => page.evaluate(() => {
            const block = document.activeElement!.getBoundingClientRect();
            return document.querySelector('.editing-bar')!.getBoundingClientRect().top - block.bottom;
        });
        await expect.poll(clear, 'room between the block and the bar').toBeGreaterThanOrEqual(-0.5);

        await page.evaluate(() => (window as any).__keyboard(300));
        await expect.poll(bottomEdge).toBeCloseTo(viewportHeight - 300, 0);
        await expect.poll(clear, 'room between the block and the bar').toBeGreaterThanOrEqual(-0.5);

        const menu = page.locator('.autocomplete-popover');
        const menuClearOfTheBar = async () => {
            await button(page, 'Commands').tap();
            await expect(menu).toBeVisible();
            await expect.poll(async () => {
                const m = await box(menu);
                return (await box(bar(page))).y - (m.y + m.height);
            }, 'room between the menu and the bar').toBeGreaterThanOrEqual(-0.5);
            await page.keyboard.press('Escape');
            await expect(menu).toBeHidden();
        };
        // Over the block at the bottom of the screen.
        await menuClearOfTheBar();
        // Under a block at the top, where the long list of commands takes all
        // the height it is given.
        await page.locator('#main-layout').evaluate(el => el.scrollTo(0, 0));
        await editBlock(page, 'one', 3);
        await menuClearOfTheBar();

        await page.evaluate(() => (window as any).__keyboard(0));
        await expect.poll(bottomEdge).toBeCloseTo(viewportHeight, 0);
    });
});
