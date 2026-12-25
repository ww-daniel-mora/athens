import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, openCurrentPageInSidebar, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';
import { stamp } from './types-utils';
import { visitPage, waitForStableLayout } from './state-utils';

// What a mouse reveals by hovering, a finger reaches by holding or tapping.

// Wide enough for every toolbar button, the docked layout and presence
// avatars, with a finger for a pointer.
test.use({ viewport: { width: 1138, height: 712 }, hasTouch: true });

// The events a held finger makes. Playwright's browsers run on the desktop,
// where a touch held still sends no `contextmenu`, so the test sends it. That a
// long press sends it is a check for a real phone.
const hold = async (target: Locator, shows: Locator) => {
    const touch = { pointerType: 'touch', bubbles: true };
    await target.dispatchEvent('pointerdown', touch);
    await target.dispatchEvent('contextmenu', { bubbles: true, cancelable: true });
    await expect(shows).toBeVisible();
    await target.dispatchEvent('pointerup', touch);
    await target.dispatchEvent('click', { bubbles: true, cancelable: true });
};

const tooltip = (page: Page, text: string | RegExp) => page.getByRole('tooltip').filter({ hasText: text });

const freshPage = async (page: Page, name: string, features: Record<string, boolean> = {}) => {
    await bootWithFeatures(page, features);
    const title = `${name} ${stamp()}`;
    await createPage(page, title);
    return title;
};

test('holding a toolbar button names it, and does not press it', async ({ page }) => {
    await freshPage(page, 'hold toolbar');
    const help = page.locator('.toolbar').getByRole('button', { name: 'Help' });
    await hold(help, tooltip(page, 'Help'));
    await expect(tooltip(page, 'Help')).toBeVisible();
    await expect(page.getByRole('dialog')).toHaveCount(0);
    // The next touch puts the name away, and a tap still presses.
    await page.locator('h1.page-title').tap({ position: { x: 1, y: 1 } });
    await expect(tooltip(page, 'Help')).toBeHidden();
    await help.tap();
    await expect(page.getByRole('dialog').filter({ hasText: 'Help' })).toBeVisible();
});

test('a right sidebar item\'s buttons say what they do', async ({ page }) => {
    const title = await freshPage(page, 'hold sidebar');
    await openCurrentPageInSidebar(page, title);
    const sidebar = page.locator('#right-sidebar');
    const item = sidebar.locator('.sidebar-item-header').filter({ hasText: title });
    await expect(item).toBeVisible();
    await waitForStableLayout(page);
    for (const name of ['Open in main view', 'Remove from sidebar']) {
        await hold(item.getByRole('button', { name }), tooltip(page, name));
        await expect(item).toBeVisible();
    }
    await item.getByRole('button', { name: 'Remove from sidebar' }).tap();
    await expect(item).toHaveCount(0);
    await waitForRemoteIdle(page);
});

test('holding a reaction names who reacted, and keeps your own', async ({ page }) => {
    await freshPage(page, 'hold reaction', { reactions: true });
    await saveLastBlockAndEnter(page, 'react to me');
    await page.locator('.block-container [aria-label="Block anchor"]').first().tap();
    await page.getByRole('menuitem', { name: '👍' }).tap();
    const chip = page.locator('.block-reactions button').filter({ hasText: '👍' });
    await expect(chip).toContainText('1');
    await waitForRemoteIdle(page);
    await hold(chip, tooltip(page, /E2E Test reacted with 👍/));
    await waitForRemoteIdle(page);
    await expect(chip).toContainText('1');
    // A tap still takes your reaction back.
    await chip.tap();
    await expect(chip).toHaveCount(0);
});

test('tapping the avatars on a block names who is there', async ({ page, context }) => {
    const title = await freshPage(page, 'tap presence');
    await saveLastBlockAndEnter(page, 'someone is here');
    await waitForRemoteIdle(page);
    const other = await context.newPage();
    await bootWithFeatures(other);
    await visitPage(other, title);
    await other.locator('.block-content').filter({ hasText: 'someone is here' }).click();
    await expect(other.locator('textarea.block-input-textarea:focus')).toHaveValue('someone is here');

    const avatars = page.locator('main .block-container').filter({ hasText: 'someone is here' }).locator('.inline-presence');
    await expect(avatars).toBeVisible();
    await avatars.tap();
    await expect(tooltip(page, 'E2E Test')).toBeVisible();
    // Naming them does not start editing the block.
    await expect(page.locator('textarea.block-input-textarea:focus', { hasText: 'someone is here' })).toHaveCount(0);
    await other.close();
});

const openTimeSlider = async (page: Page) => {
    await freshPage(page, 'tap slider');
    await saveLastBlockAndEnter(page, 'first');
    await saveLastBlockAndEnter(page, 'second');
    await waitForRemoteIdle(page);
    await page.evaluate(() => {
        const w: any = window;
        const c = w.cljs.core;
        const k = (name: string) => c.keyword(name);
        w.re_frame.core.dispatch(c.vector(c.keyword('settings', 'update-in'),
            c.vector(k('feature-flags'), k('time-controls')), true));
    });
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Toggle Time Slider' }).click();
};

test('the time slider dates both its ends under a finger', async ({ page }) => {
    await openTimeSlider(page);
    await expect(page.getByRole('slider').first()).toBeVisible();
    const dates = page.locator('.time-slider-dates');
    await expect(dates).toHaveCSS('opacity', '1');
    await expect(dates.getByText(/GMT/)).toHaveCount(2);
});

// What one finger on the graph reaches is the node under it, so the test finds
// one by its colour.
// Null until one is drawn.
const findNode = (page: Page) => page.locator('.graph-page canvas').first().evaluate((canvas: HTMLCanvasElement) => {
    const context = canvas.getContext('2d')!;
    const { width, height } = canvas;
    const data = context.getImageData(0, 0, width, height).data;
    const at = (x: number, y: number) => data.slice((y * width + x) * 4, (y * width + x) * 4 + 4).join();
    // A dot is a patch of one opaque colour; the commonest such colour is the
    // nodes'. Links are too thin to make a patch.
    const patches = new Map<string, [number, number][]>();
    for (let y = 3; y < height - 3; y += 2) {
        for (let x = 3; x < width - 3; x += 2) {
            const colour = at(x, y);
            if (colour.endsWith(',255') && [[-2, 0], [2, 0], [0, -2], [0, 2]].every(([dx, dy]) => at(x + dx, y + dy) === colour)) {
                patches.set(colour, [...(patches.get(colour) ?? []), [x, y]]);
            }
        }
    }
    if (!patches.size) return null;
    const [colour, points] = [...patches.entries()].sort((a, b) => b[1].length - a[1].length)[0];
    const [x, y] = points[Math.floor(points.length / 2)];
    const box = canvas.getBoundingClientRect();
    return { colour, x: box.x + x * box.width / width, y: box.y + y * box.height / height, px: x, py: y };
});

const colourAt = (page: Page, px: number, py: number) => page.locator('.graph-page canvas').first()
    .evaluate((canvas: HTMLCanvasElement, [x, y]) =>
        canvas.getContext('2d')!.getImageData(x, y, 1, 1).data.join(), [px, py]);

test('holding a graph node shows its links without opening it', async ({ page, browserName }) => {
    // Firefox cannot be sent a finger that rests on the canvas.
    test.skip(browserName !== 'chromium', 'needs Chromium touch events');
    await freshPage(page, 'hold graph');
    await page.goto('/#/graph');
    await expect(page.locator('.graph-page canvas').first()).toBeVisible();
    // The nodes settle before one is aimed at.
    let node = await findNode(page);
    await expect(async () => {
        const before = node;
        node = await findNode(page);
        expect(node).not.toBeNull();
        expect(node).toEqual(before);
    }).toPass({ intervals: [500] });

    const cdp = await page.context().newCDPSession(page);
    const point = { x: node!.x, y: node!.y };
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [point] });
    // The node under the finger lights up.
    await expect.poll(() => colourAt(page, node!.px, node!.py)).not.toBe(node!.colour);
    const heldSince = Date.now();
    await expect.poll(() => Date.now() - heldSince).toBeGreaterThan(600);
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
    await page.evaluate(() => new Promise(done => requestAnimationFrame(() => requestAnimationFrame(done))));
    await expect(page).toHaveURL(/#\/graph$/);

    // A tap opens the node.
    await page.touchscreen.tap(node!.x, node!.y);
    await expect(page).toHaveURL(/#\/page/);
});

test('a comment\'s actions and a thread\'s actions show under a finger', async ({ page }) => {
    await freshPage(page, 'hover comments', { comments: true });
    await saveLastBlockAndEnter(page, 'discuss me');
    await page.locator('.block-container [aria-label="Block anchor"]').first().tap();
    await page.getByRole('menuitem', { name: 'Add comment' }).tap();
    const composer = page.locator('.comments-panel textarea.block-input-textarea:focus');
    await composer.pressSequentially('seen', { delay: 10 });
    await composer.press('Enter');
    const panel = page.locator('.comments-panel');
    await expect(panel.locator('.comment-actions')).toHaveCSS('opacity', '1');
    await expect(panel.locator('.thread-actions')).toHaveCSS('opacity', '1');
});

test.describe('with a mouse', () => {
    test.use({ hasTouch: false });

    test('hovering still names a toolbar button', async ({ page }) => {
        await freshPage(page, 'hover toolbar');
        await page.locator('.toolbar').getByRole('button', { name: 'Help' }).hover();
        await expect(tooltip(page, 'Help')).toBeVisible();
        await page.mouse.move(0, 300);
        await expect(tooltip(page, 'Help')).toBeHidden();
    });

    test('the time slider dates show while the mouse is over it', async ({ page }) => {
        await openTimeSlider(page);
        const dates = page.locator('.time-slider-dates');
        await expect(dates).toHaveCSS('opacity', '0');
        await page.getByRole('slider').first().hover({ force: true });
        await expect(dates).toHaveCSS('opacity', '1');
    });
});
