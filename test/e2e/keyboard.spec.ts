import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, saveLastBlockAndEnter } from './utils';
import { waitForStableLayout } from './state-utils';

// Ticket M1-2 of MOBILE_EXPERIENCE_PLAN.md: the on-screen keyboard never hides
// the block being typed in, nor the menu attached to it.
//
// Playwright has no on-screen keyboard. Both things a browser can do when one
// opens are imitated:
//
// - only the visual viewport shrinks: `window.visualViewport.height` is made to
//   report less, and the object fires `resize`, as the browser would;
// - the layout viewport shrinks too (`interactive-widget=resizes-content`):
//   the browser window itself is made shorter.
//
// What a real keyboard does, and when, is only provable on a phone (section 5 of
// the plan).

// On a phone or tablet, whichever project runs this.
test.use({ hasTouch: true });

const KEYBOARD = 300;
const ROWS = 30;

const fakeKeyboard = () => {
    const viewport = window.visualViewport!;
    const real = Object.getOwnPropertyDescriptor(VisualViewport.prototype, 'height')!.get!;
    let covered = 0;
    Object.defineProperty(viewport, 'height', { get: () => real.call(viewport) - covered });
    (window as any).__keyboard = (height: number) => {
        covered = height;
        viewport.dispatchEvent(new Event('resize'));
    };
};

type Keyboard = {
    inset: string;
    open: (page: Page) => Promise<void>;
    close: (page: Page) => Promise<void>;
};

const behaviours: Record<string, Keyboard> = {
    'the keyboard covers the page (resizes-visual)': {
        inset: `${KEYBOARD}px`,
        open: page => page.evaluate(height => (window as any).__keyboard(height), KEYBOARD),
        close: page => page.evaluate(() => (window as any).__keyboard(0)),
    },
    'the keyboard resizes the page (resizes-content)': {
        inset: '0px',
        open: async page => {
            const { width, height } = page.viewportSize()!;
            await page.setViewportSize({ width, height: height - KEYBOARD });
        },
        close: async page => {
            const { width, height } = page.viewportSize()!;
            await page.setViewportSize({ width, height: height + KEYBOARD });
        },
    },
};

const visibleArea = (page: Page) => page.evaluate(() => {
    const viewport = window.visualViewport!;
    return {
        left: viewport.offsetLeft,
        top: viewport.offsetTop,
        right: viewport.offsetLeft + viewport.width,
        bottom: viewport.offsetTop + viewport.height,
    };
});

// What sticks out of the visible area, as text; empty when nothing does.
const outside = async (page: Page, what: string, target: Locator) => {
    const box = await target.boundingBox();
    if (!box) return [`${what} is not shown`];
    const area = await visibleArea(page);
    // Half a pixel absorbs fractional layout.
    return Object.entries({
        left: area.left - box.x,
        top: area.top - box.y,
        right: box.x + box.width - area.right,
        bottom: box.y + box.height - area.bottom,
    }).filter(([, by]) => by > 0.5).map(([side, by]) => `${what} sticks out at the ${side} by ${by}px`);
};

// The lines of text, without the padding that makes a touch target of them.
const textBox = (block: Locator) => block.evaluate(el => {
    const { y, height } = el.getBoundingClientRect();
    const { paddingTop, paddingBottom } = getComputedStyle(el);
    const top = parseFloat(paddingTop);
    return { y: y + top, height: height - top - parseFloat(paddingBottom) };
});

const expectBlockAndMenuVisible = async (page: Page, block: Locator, items: Locator) => {
    const menu = page.locator('.autocomplete-popover');
    await expect(items.first()).toBeVisible();
    // Where the menu ends up, not where its entrance animation passes through.
    await menu.evaluate(el => Promise.all(el.getAnimations().map(a => a.finished)));
    await expect.poll(async () => {
        const problems = [
            ...await outside(page, 'the focused block', block),
            ...await outside(page, 'the menu', menu),
        ];
        const blockBox = await textBox(block);
        const menuBox = await menu.boundingBox();
        if (!menuBox) return problems;
        // The menu is under the block or over it, never on the text.
        const overlap = Math.min(blockBox.y + blockBox.height, menuBox.y + menuBox.height)
            - Math.max(blockBox.y, menuBox.y);
        if (overlap > 2) problems.push(`the menu covers ${overlap}px of the block`);
        // Not squeezed into a sliver: it holds several items, or all it has.
        const content = await menu.evaluate(el => el.scrollHeight);
        if (menuBox.height < Math.min(content, 100)) problems.push(`the menu is only ${menuBox.height}px high`);
        return problems;
    }).toEqual([]);
    // Nothing lies over the first item.
    await items.first().click({ trial: true });
};

for (const [name, keyboard] of Object.entries(behaviours)) {
    test(`a block at the bottom of a long page and its menus stay visible when ${name}`, async ({ page }) => {
        test.setTimeout(180_000);
        await page.addInitScript(fakeKeyboard);
        await bootWithFeatures(page);
        const title = `keyboard ${Date.now().toString(36)}`;
        await createPage(page, title);
        await page.locator('.block-container').first().click();
        for (let i = 1; i <= ROWS; i++) await saveLastBlockAndEnter(page, `row ${i}`);

        const block = page.locator('.block-input-textarea:focus');
        const inset = () => page.evaluate(() => document.documentElement.style.getPropertyValue('--keyboard-inset'));
        // The empty block at the end, flush with the bottom of the screen.
        const toBottom = async () => {
            await block.evaluate(el => el.scrollIntoView({ block: 'end' }));
            await waitForStableLayout(page);
            const { bottom } = await visibleArea(page);
            const box = (await block.boundingBox())!;
            expect(box.y, 'the keyboard is about to cover the block').toBeGreaterThan(bottom - KEYBOARD);
        };
        expect(await inset()).toBe('0px');

        await test.step('slash menu open as the keyboard comes up', async () => {
            await toBottom();
            await page.keyboard.type('/');
            const items = page.locator('[id^="dropdown-item-"]');
            await expect(items.first()).toBeVisible();
            await keyboard.open(page);
            await expect.poll(inset).toBe(keyboard.inset);
            await expectBlockAndMenuVisible(page, block, items);
            await page.keyboard.press('Escape');
            await expect(page.locator('.autocomplete-popover')).toBeHidden();
            await block.fill('');
            await keyboard.close(page);
            await expect.poll(inset).toBe('0px');
        });

        // The usual order: the keyboard is up, then something is typed. `[[`
        // searches pages, `((` searches blocks, which makes for a long list.
        for (const [open, close, query] of [['[', ']', 'keyboard'], ['(', ')', 'row']]) {
            const trigger = open + open;
            await test.step(`${trigger} menu opened with the keyboard up`, async () => {
                await toBottom();
                await keyboard.open(page);
                // The focused block is scrolled clear of the keyboard. Typing
                // before the scroll has ended would cut it short.
                await expect.poll(() => outside(page, 'the focused block', block)).toEqual([]);
                // One key at a time: the editor puts the caret back between
                // the pair after it has rendered.
                await page.keyboard.type(open);
                await expect(block).toHaveValue(open + close);
                await expect(block).toHaveJSProperty('selectionStart', 1);
                await page.keyboard.type(open);
                await expect(block).toHaveValue(trigger + close + close);
                await expect(block).toHaveJSProperty('selectionStart', 2);
                // Keys typed before the menu is open are not searched for.
                await expect(page.locator('.autocomplete-popover')).toBeVisible();
                await page.keyboard.type(query);
                await expectBlockAndMenuVisible(page, block, page.locator('[id^="inline-search-item"]'));
                await page.keyboard.press('Escape');
                await expect(page.locator('.autocomplete-popover')).toBeHidden();
                await block.fill('');
                await keyboard.close(page);
                await expect.poll(inset).toBe('0px');
            });
        }
    });
}
