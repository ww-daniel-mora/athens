import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, isNarrow, pageScroller, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';
import { chooseInAccountMenu, openLeftSidebar, visit, visitPage, waitForStableLayout } from './state-utils';

// Nothing sits under a display cutout or the gesture bar.
//
// No browser lets a test set env(safe-area-inset-*), so this overrides the
// custom properties that theme.js fills from them. What this proves is that the
// layout honours the properties; that env() reaches them is only provable on a
// device.

const INSET = { top: 40, right: 30, bottom: 100, left: 50 };

// Lowest edge of what `scroller` holds. Absolutely positioned children (the
// comment rail, scroll markers) are not part of the flow.
const endOfContent = (scroller: Locator) => scroller.evaluate(el => Math.max(
    ...Array.from(el.children)
        .filter(child => getComputedStyle(child).position !== 'absolute')
        .map(child => child.getBoundingClientRect().bottom)));

const insideSafeArea = async (page: Page, what: string, target: Locator) => {
    const { width, height } = page.viewportSize()!;
    await expect(target, what).toBeVisible();
    const box = (await target.boundingBox())!;
    // Half a pixel absorbs fractional layout.
    expect.soft(box.x, `${what}: left edge`).toBeGreaterThanOrEqual(INSET.left - 0.5);
    expect.soft(box.y, `${what}: top edge`).toBeGreaterThanOrEqual(INSET.top - 0.5);
    expect.soft(box.x + box.width, `${what}: right edge`).toBeLessThanOrEqual(width - INSET.right + 0.5);
    expect.soft(box.y + box.height, `${what}: bottom edge`).toBeLessThanOrEqual(height - INSET.bottom + 0.5);
};

// Scrolls `element` and everything scrollable inside it to the end.
const scrollToEnd = (element: Locator) => element.evaluate(root => {
    for (const el of [root, ...Array.from(root.querySelectorAll('*'))]) {
        if (/auto|scroll/.test(getComputedStyle(el).overflowY)) el.scrollTop = el.scrollHeight;
    }
});

test('toolbar, drawers and bottom-anchored elements stay clear of safe-area insets', async ({ page }) => {
    test.setTimeout(120_000);
    // Init scripts run before there is a root element to set them on.
    await page.addInitScript(inset => document.addEventListener('DOMContentLoaded', () => {
        for (const [side, px] of Object.entries(inset)) {
            document.documentElement.style.setProperty(`--safe-area-inset-${side}`, `${px}px`);
        }
    }), INSET);
    await bootWithFeatures(page, { comments: true, notifications: true });
    // Short enough that the page and both sidebars have to scroll.
    await page.setViewportSize({ width: page.viewportSize()!.width, height: 480 });

    const title = `safe area ${Date.now().toString(36)}`;
    await createPage(page, title);
    for (let i = 1; i <= 8; i++) await saveLastBlockAndEnter(page, `row ${i}`);

    const checkToolbar = async () => {
        await visitPage(page, title);
        await waitForStableLayout(page);
        // Below md the navigation bar holds some of what the toolbar holds.
        const narrow = isNarrow(page);
        const controls = page.locator('.toolbar button:visible, .navigation-bar button:visible');
        expect(await controls.count()).toBeGreaterThanOrEqual(narrow ? 6 : 3);
        for (const control of await controls.all()) {
            await insideSafeArea(page, `bar button ${await control.getAttribute('aria-label')}`, control);
        }
    };
    await test.step('toolbar', checkToolbar);

    // The docked sidebar's open state is saved on the user's page and follows
    // them to a phone, where it must not push the toolbar's controls off screen.
    await test.step('toolbar, sidebar left docked open on a wider screen', async () => {
        const size = page.viewportSize()!;
        const search = page.getByRole('button', { name: 'Find or Create a Page' });
        const toggle = page.getByRole('button', { name: 'Show navigation' });
        await page.setViewportSize({ width: 1200, height: size.height });
        await waitForStableLayout(page);
        const wasOpen = await search.isVisible();
        if (!wasOpen) await toggle.click();
        await expect(search).toBeVisible();
        await waitForRemoteIdle(page);
        await page.setViewportSize(size);

        await checkToolbar();

        if (!wasOpen) {
            await page.setViewportSize({ width: 1200, height: size.height });
            await expect(search).toBeVisible();
            await toggle.click();
            await expect(search).toBeHidden();
            await waitForRemoteIdle(page);
            await page.setViewportSize(size);
        }
    });

    await test.step('end of the page', async () => {
        await scrollToEnd(pageScroller(page));
        await insideSafeArea(page, 'last block', page.locator('.main-content .block-container:visible').last());
        expect.soft(await endOfContent(page.locator('.main-content')), 'end of page content')
            .toBeLessThanOrEqual(480 - INSET.bottom + 0.5);
    });

    await test.step('toast', async () => {
        await page.locator('.toolbar').getByRole('button', { name: 'Hide comments' }).click();
        const toast = page.locator('[data-scope="toast"][data-part="root"]').filter({ hasText: 'Comments hidden' });
        await expect(toast).toBeVisible();
        await waitForStableLayout(page);
        await insideSafeArea(page, 'toast', toast);
    });

    await test.step('left drawer', async () => {
        await visitPage(page, title);
        await openLeftSidebar(page);
        await waitForStableLayout(page);
        await insideSafeArea(page, 'first drawer row', page.getByRole('button', { name: 'Find or Create a Page' }));
        const drawer = page.locator('footer').filter({ has: page.getByTestId('account-menu') })
            .locator('xpath=ancestor::div[3]');
        await scrollToEnd(drawer);
        await insideSafeArea(page, 'account menu', page.getByTestId('account-menu'));
    });

    await test.step('settings dialog', async () => {
        await chooseInAccountMenu(page, /^Settings/);
        const dialog = page.getByRole('dialog', { name: 'Settings' });
        await expect(dialog).toBeVisible();
        await waitForStableLayout(page);
        await insideSafeArea(page, 'settings close button', dialog.getByRole('button', { name: 'Close' }));
        await insideSafeArea(page, 'settings search', dialog.getByRole('searchbox'));
        await dialog.getByRole('button', { name: 'Look', exact: true }).click();
        await waitForStableLayout(page);
        // A wide window shows the list and the section side by side, and needs no way back.
        if (isNarrow(page)) {
            await insideSafeArea(page, 'settings back button', dialog.getByRole('button', { name: 'All settings' }));
        }
    });

    await test.step('right drawer', async () => {
        await visitPage(page, title);
        await page.getByRole('button', { name: 'Page menu' }).first().click();
        await page.getByRole('menuitem', { name: 'Open in right sidebar' }).click();
        const drawer = page.locator('#right-sidebar');
        await expect(drawer.getByText('row 8', { exact: true }).first()).toBeAttached();
        await waitForRemoteIdle(page);
        await waitForStableLayout(page);
        const header = drawer.getByRole('button', { name: title, exact: true });
        await insideSafeArea(page, 'sidebar item header', header);
        await scrollToEnd(drawer.locator('.right-sidebar-content'));
        await insideSafeArea(page, 'last sidebar row', drawer.locator('.block-container:visible').last());
        // Below the last row come the item's own margins, which could hide a
        // missing padding: check where the sidebar's content ends, too.
        const scroller = drawer.locator('.right-sidebar-content');
        expect.soft(await endOfContent(scroller), 'end of sidebar content')
            .toBeLessThanOrEqual(480 - INSET.bottom + 0.5);

        // The sidebar is saved on the user's page, so take the item out again.
        await header.locator('..').getByRole('button', { name: 'Remove from sidebar' }).click();
        await expect(header).toHaveCount(0);
        await waitForRemoteIdle(page);
    });

    await test.step('all pages', async () => {
        await visit(page, '/pages');
        const table = page.getByRole('table');
        await expect(table.getByRole('row').nth(1)).toBeVisible();
        await waitForStableLayout(page);
        await insideSafeArea(page, 'all pages rows', table.getByRole('rowgroup').last());
    });

    await test.step('graph controls', async () => {
        await visit(page, '/graph');
        await waitForStableLayout(page);
        await insideSafeArea(page, 'graph controls', page.getByTestId('graph-controls'));
        expect.soft(await pageScroller(page).evaluate(el => el.scrollHeight - el.clientHeight),
            'the graph page does not scroll').toBeLessThanOrEqual(0);
    });
});

test('theme-color follows the mode of the app, whatever the OS scheme', async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'light' });
    await bootWithFeatures(page);
    await expect(page.locator('meta[name="viewport"]')).toHaveAttribute('content', /viewport-fit=cover/);

    // The browser's bars get the color of the menus.
    const themeColor = page.locator('meta[name="theme-color"]');
    const light = 'rgb(212, 228, 244)';
    const dark = 'rgb(19, 48, 76)';

    await expect(themeColor).toHaveAttribute('content', light);
    await chooseInAccountMenu(page, /^Dark mode/);
    await expect(themeColor).toHaveAttribute('content', dark);
    // Kept across a reload.
    await page.reload();
    await page.locator('[data-athens-ready="true"]').waitFor();
    await expect(themeColor).toHaveAttribute('content', dark);
});
