import { expect, Page } from '@playwright/test';
import { menuButtonLocator, waitForRemoteIdle } from './utils';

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
    if (!await search.isVisible()) await page.locator(menuButtonLocator).first().click();
    await expect(search).toBeVisible();
};

// Closes the left drawer by tapping the dimmed page beside it, so the page
// behind can be used again. From md up the sidebar is docked: nothing to do.
export const closeLeftDrawer = async (page: Page) => {
    const { width, height } = page.viewportSize()!;
    if (width >= 768) return;
    await page.touchscreen.tap(width - 10, height / 2);
    await expect(page.getByRole('button', { name: 'Find or Create a Page' })).toBeHidden();
};

// The narrowest element that holds both ends of the left drawer.
export const leftDrawer = (page: Page) => page.locator('div')
    .filter({ has: page.getByRole('button', { name: 'Find or Create a Page' }) })
    .filter({ has: page.getByRole('button', { name: 'Toggle dark theme' }) })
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

// Nothing scrolls sideways but the query's own table and board, neither the
// document nor any element of the page.
export const expectNoSidewaysScroll = async (page: Page) => {
    await expect.poll(() => page.locator('#main-layout').evaluate(root => [
        document.documentElement,
        root,
        ...Array.from(root.querySelectorAll('*')),
    ].filter(el => (el === document.documentElement || /auto|scroll/.test(getComputedStyle(el).overflowX))
        && el.scrollWidth > el.clientWidth
        && !el.matches('.query-table-scroller, .query-board-scroller'))
        .map(el => el.tagName + '.' + el.className))).toEqual([]);
};
