import { expect, Locator, Page } from '@playwright/test';
import { isNarrow, leaveEditor, menuButtonLocator, waitForRemoteIdle } from './utils';

// Helpers for reaching a UI state, shared by mobile-invariants.spec.ts and
// test/visual/surfaces.spec.ts.

// Drawers, menus and dialogs animate in, and the query and graph views render
// in stages. Wait until the boxes of every control stay put for 20 frames.
export const waitForStableLayout = async (page: Page) => {
    await page.evaluate(() => { (window as any).__layout = undefined; });
    await page.waitForFunction(() => {
        const w = window as any;
        const signature = Array.from(document.querySelectorAll('a,button,input,textarea,select,[role]'))
            .map(el => {
                const b = el.getBoundingClientRect();
                return `${Math.round(b.x)},${Math.round(b.y)},${Math.round(b.width)},${Math.round(b.height)}`;
            }).join(';');
        const last = w.__layout;
        w.__layout = { signature, frames: last?.signature === signature ? last.frames + 1 : 0 };
        return w.__layout.frames >= 20;
    }, undefined, { polling: 'raf', timeout: 15_000 });
};

// A full load of `hash`, so no drawer, menu or focus carries over.
export const visit = async (page: Page, hash: string) => {
    await page.goto(`/#${hash}`);
    await page.reload();
    await page.locator('[data-athens-ready="true"]').waitFor();
};

export const visitPage = async (page: Page, title: string) => {
    await visit(page, `/page-t/${encodeURIComponent(title)}`);
    await expect(page.locator('h1.page-title .block').first()).toHaveText(title);
};

// Below md the left sidebar is a drawer that starts closed; from md up it is
// docked and may already be open, where the menu button would close it.
export const openLeftSidebar = async (page: Page) => {
    const search = page.getByRole('button', { name: 'Find or Create a Page' });
    await waitForStableLayout(page);
    if (!await search.isVisible()) {
        await leaveEditor(page);
        await page.locator(menuButtonLocator).first().click();
    }
    await expect(search).toBeVisible();
};

// Opens the menu at the person's name, at the foot of the left sidebar.
export const openAccountMenu = async (page: Page) => {
    await openLeftSidebar(page);
    const account = page.getByTestId('account-menu');
    // A theme can have it behind a button of its own.
    const menu = page.locator('.parts-bar, .toolbar').getByRole('button', { name: 'Menu', exact: true });
    await expect(account.or(menu).first()).toBeVisible();
    if (!await account.isVisible()) await menu.click();
    await account.click();
    await expect(page.getByRole('menuitem', { name: 'Help' })).toBeVisible();
};

export const chooseInAccountMenu = async (page: Page, name: RegExp) => {
    await openAccountMenu(page);
    await page.getByRole('menuitem', { name }).or(page.getByRole('menuitemcheckbox', { name })).click();
};

/** Opens the settings, at the section with this title. */
export const openSettings = async (page: Page, section: string) => {
    await chooseInAccountMenu(page, /^Settings/);
    await goToSection(page, section);
};

export const goToSection = async (page: Page, section: string) => {
    const settings = page.getByRole('dialog', { name: 'Settings' });
    await expect(settings).toBeVisible();
    // On a narrow screen the list is there or a section is.
    const back = settings.getByRole('button', { name: 'All settings' });
    if (await back.isVisible()) await back.click();
    await settings.getByRole('navigation').getByRole('button', { name: section, exact: true }).click();
    await expect(settings.getByRole('heading', { name: section, exact: true })).toBeVisible();
};

// Closes the left drawer by tapping the dimmed page beside it, so the page
// behind can be used again. From md up the sidebar is docked: nothing to do.
export const closeLeftDrawer = async (page: Page) => {
    if (!isNarrow(page)) return;
    const { width, height } = page.viewportSize()!;
    await page.touchscreen.tap(width - 10, height / 2);
    await expect(page.getByRole('button', { name: 'Find or Create a Page' })).toBeHidden();
};

// The narrowest element that holds both ends of the left drawer.
export const leftDrawer = (page: Page) => page.locator('div')
    .filter({ has: page.getByRole('button', { name: 'Find or Create a Page' }) })
    .filter({ has: page.getByTestId('account-menu') })
    .last();

// Opening a combobox does not always register on the first try (see
// queries.spec.ts's selectComboboxOption), so retry the whole open-and-pick.
export const chooseOption = async (page: Page, step: string, option: string) => {
    const field = page.locator(`[id^="query-config-${step}-"]`).locator('input');
    await expect(async () => {
        await page.keyboard.press('Escape');
        await field.click();
        await field.fill('');
        await field.pressSequentially(option);
        await page.getByRole('option', { name: option, exact: true }).click({ timeout: 3_000 });
        await expect(field).toHaveValue(option, { timeout: 3_000 });
    }).toPass({ timeout: 30_000 });
    await waitForRemoteIdle(page);
};

// What can be dragged sideways inside `scope`, and `scope` itself, and is not
// meant to be. A query's own table and board are. `overflow-y: auto` alone is
// enough to make a scroller, since it computes overflow-x to auto as well.
export const sidewaysScrollers = (scope: Locator) => scope.evaluate(root =>
    [root, ...Array.from(root.querySelectorAll('*'))]
        .filter(el => (el === document.documentElement || /auto|scroll/.test(getComputedStyle(el).overflowX))
            && el.scrollWidth > el.clientWidth
            && el.checkVisibility({ checkVisibilityCSS: true })
            && !el.matches('.query-table-scroller, .query-board-scroller'))
        .map(el => el.tagName + '.' + el.className));

export const expectNoSidewaysScroll = async (page: Page) => {
    await expect.poll(() => sidewaysScrollers(page.locator('html'))).toEqual([]);
};

type Point = { x: number, y: number };

export const centre = async (target: Locator): Promise<Point> => {
    const box = (await target.boundingBox())!;
    return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
};

// Playwright only has a tap of its own, so these go through Chromium's DevTools
// protocol. Other browsers cannot be sent a moving finger.
const fingers = async (page: Page) => {
    const cdp = await page.context().newCDPSession(page);
    return (type: 'touchStart' | 'touchMove' | 'touchEnd', ...points: Point[]) =>
        cdp.send('Input.dispatchTouchEvent', { type, touchPoints: points.map((point, id) => ({ ...point, id })) });
};

const path = (from: Point, to: Point) => Array.from({ length: 12 }, (_, i) => ({
    x: from.x + (to.x - from.x) * (i + 1) / 12,
    y: from.y + (to.y - from.y) * (i + 1) / 12,
}));

// Press, hold until the item lifts, move, release. `lifted` is what dnd-kit
// marks as pressed once the hold delay has passed (first(): a drag overlay can
// repeat it).
export const touchDrag = async (page: Page, from: Point, to: Point, lifted: Locator) => {
    const send = await fingers(page);
    await send('touchStart', from);
    await expect(lifted.first()).toHaveAttribute('aria-pressed', 'true');
    for (const point of path(from, to)) await send('touchMove', point);
    await send('touchEnd');
};

// A finger that moves at once, which scrolls. The scroll may still be moving
// when this returns.
export const touchSwipe = async (page: Page, from: Point, to: Point) => {
    const send = await fingers(page);
    await send('touchStart', from);
    for (const point of path(from, to)) await send('touchMove', point);
    await send('touchEnd');
};

// Two fingers either side of `at`, level with each other, moving from `from`
// pixels apart to `to` pixels apart.
export const touchPinch = async (page: Page, at: Point, from: number, to: number) => {
    const send = await fingers(page);
    const pair = (apart: number): Point[] => [-1, 1].map(side => ({ x: at.x + side * apart / 2, y: at.y }));
    await send('touchStart', ...pair(from));
    for (let i = 1; i <= 12; i++) await send('touchMove', ...pair(from + (to - from) * i / 12));
    await send('touchEnd');
};

/** The height of the keyboard that `fakeKeyboard` stands in for. */
export const KEYBOARD = 300;

/**
 * Playwright has no on-screen keyboard. Run this in the page, and
 * `window.__keyboard(height)` covers the bottom of the visual viewport as one
 * does (see keyboard.spec.ts).
 */
export const fakeKeyboard = () => {
    const viewport = window.visualViewport!;
    const real = Object.getOwnPropertyDescriptor(VisualViewport.prototype, 'height')!.get!;
    let covered = 0;
    Object.defineProperty(viewport, 'height', { get: () => real.call(viewport) - covered });
    (window as any).__keyboard = (height: number) => {
        covered = height;
        viewport.dispatchEvent(new Event('resize'));
    };
};


/**
 * Types in the focused field as an on-screen keyboard does: its keydown does not
 * say which key it is, so only the text tells. While it composes a word it sends
 * `insertCompositionText`, else `insertText`. '\b' deletes one character.
 */
export const typeOnScreen = async (page: Page, text: string, composes = false) => {
    for (const char of text) {
        await page.evaluate(({ char, composes }) => {
            const field = document.activeElement as HTMLTextAreaElement;
            const key = { key: 'Unidentified', keyCode: 229, bubbles: true, cancelable: true };
            field.dispatchEvent(new KeyboardEvent('keydown', key));
            const { selectionStart: start, selectionEnd: end, value } = field;
            const deletes = char === '\b';
            const head = value.slice(0, deletes && start === end ? start - 1 : start) + (deletes ? '' : char);
            // The prototype's setter: React takes its own for no change.
            Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!
                .call(field, head + value.slice(end));
            field.setSelectionRange(head.length, head.length);
            field.dispatchEvent(new InputEvent('input', {
                inputType: deletes ? 'deleteContentBackward' : composes ? 'insertCompositionText' : 'insertText',
                data: deletes ? null : char,
                bubbles: true,
            }));
            field.dispatchEvent(new KeyboardEvent('keyup', key));
        }, { char, composes });
    }
};
