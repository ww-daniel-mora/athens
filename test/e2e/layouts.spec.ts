import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { athenaInputFieldLocator, bootWithFeatures, isNarrow, pretendServices } from './utils';
import { goToSection, openSettings } from './state-utils';

// A theme says where the parts of the menus are on a wide screen.

const features = { comments: true, notifications: true, queries: true };

const openWith = async (page: Page, theme: string) => {
    await pretendServices(page, { transcriptionEnabled: true });
    await bootWithFeatures(page, features);
    await page.evaluate(theme => localStorage.setItem('athens/theme', theme), theme);
    await page.goto('/?with=theme#/page-t/Welcome');
    await page.locator('[data-athens-ready="true"]').waitFor();
    await expect(page.locator('h1.page-title').first()).toContainText('Welcome');
};

const button = (page: Page, name: string | RegExp) => page.getByRole('button', { name, exact: true });
const box = async (page: Page, selector: string) => (await page.locator(selector).first().boundingBox())!;

test('a phone has its own menus, whatever the theme says', async ({ page }) => {
    test.skip(!isNarrow(page), 'a phone only');
    for (const theme of ['pebble', 'index']) {
        await openWith(page, theme);
        await expect(page.locator('.navigation-bar')).toBeVisible();
        await expect(page.locator('.parts-bar')).toHaveCount(0);
        await page.locator('.navigation-bar').getByRole('button', { name: 'Menu' }).click();
        await expect(button(page, 'All Pages')).toBeVisible();
        await expect(page.getByTestId('account-menu')).toBeVisible();
    }
});

test.describe('on a wide screen', () => {
    test.beforeEach(({ page }) => test.skip(isNarrow(page), 'a wide screen only'));

    test('the bar at the bottom leads around the graph, and covers nothing', async ({ page }) => {
        await openWith(page, 'pebble');
        const bar = page.locator('.parts-bar');
        await expect(button(page, /(Show|Hide) navigation/)).toHaveCount(0);
        await expect(bar.getByRole('button', { name: 'Dictate' })).toBeVisible();
        const main = await box(page, 'main');
        expect(main.y + main.height).toBeLessThanOrEqual((await box(page, '.parts-bar')).y);

        await bar.getByRole('button', { name: 'Menu' }).click();
        const menu = page.getByRole('dialog', { name: 'Menu' });
        await expect(menu.getByTestId('account-menu')).toBeVisible();
        await expect(menu.getByText('Shortcuts')).toBeVisible();
        await menu.getByRole('button', { name: 'All Pages' }).click();
        await expect(page).toHaveURL(/#\/pages/);
        await expect(menu).toHaveCount(0);

        await bar.getByRole('button', { name: 'Today' }).click();
        await expect(bar.getByRole('button', { name: 'Today' })).toHaveAttribute('aria-current', 'page');
        await bar.getByRole('button', { name: /^Notifications/ }).click();
        await page.getByRole('button', { name: 'Close notifications' }).click();
        await bar.getByRole('button', { name: 'Search' }).click();
        await expect(page.locator(athenaInputFieldLocator)).toBeVisible();
    });

    test('the settings open from the menu of the bar', async ({ page }) => {
        await openWith(page, 'hi-fi');
        await page.locator('.parts-bar').getByRole('button', { name: 'Menu' }).click();
        await page.getByTestId('account-menu').click();
        await page.getByRole('menuitem', { name: /^Settings/ }).click();
        await goToSection(page, 'Look');
        await expect(page.getByRole('dialog').getByRole('radio', { name: 'Hi-Fi' })).toBeChecked();
        // Taking another theme moves the parts at once.
        await page.getByRole('radiogroup', { name: 'Theme' }).getByText('Nameplate').click();
        await expect(page.locator('.parts-bar')).toHaveCount(0);
        await expect(page.getByTestId('account-menu')).toHaveCount(1);
    });

    test('the lines at the top have the ways and the shortcuts, and lie over nothing', async ({ page }) => {
        await openWith(page, 'index');
        const line = page.locator('.toolbar');
        const title = await box(page, 'h1.page-title');
        const lines = await box(page, '.toolbar');
        expect(lines.y + lines.height).toBeLessThanOrEqual(title.y);

        await line.getByRole('button', { name: 'All Pages' }).click();
        await expect(line.getByRole('button', { name: 'All Pages' })).toHaveAttribute('aria-current', 'page');
        const tab = line.getByRole('navigation', { name: 'Shortcuts' }).getByRole('button', { name: 'Welcome', exact: true });
        await tab.click();
        await expect(page.locator('h1.page-title').first()).toContainText('Welcome');
        await expect(tab).toHaveAttribute('aria-current', 'page');

        await line.getByRole('button', { name: 'Tasks' }).click();
        await expect(page.locator('.parts-menu .pinned-query').first()).toBeVisible();
        await page.keyboard.press('Escape');
        await line.getByTestId('account-menu').click();
        await expect(page.getByRole('menuitem', { name: /^Settings/ })).toBeVisible();
    });

    test('where words have no room, there are icons, and nothing is wider than the screen', async ({ page }) => {
        await page.setViewportSize({ width: 780, height: 700 });
        for (const [theme, place] of [['index', '.toolbar'], ['hi-fi', '.parts-bar']]) {
            await openWith(page, theme);
            // At the top, the pinned query comes after the rest.
            if (theme === 'index') await expect(page.locator(place).getByRole('button', { name: 'Tasks' })).toBeVisible();
            const boxes = await page.locator(`${place} button`).evaluateAll(all => all
                .map(button => button.getBoundingClientRect())
                .filter(({ width }) => width > 0)
                .map(({ left, right, top, bottom }) => ({ left, right, top, bottom })));
            expect(boxes.length).toBeGreaterThan(6);
            for (const { left, right } of boxes) expect(left >= 0 && right <= 780, `${theme}: ${left} to ${right}`).toBe(true);
            // A finger's button is a little taller than the second line, so look at both directions.
            const cover = boxes.flatMap((a, i) => boxes.slice(i + 1).filter(b =>
                Math.min(a.right, b.right) - Math.max(a.left, b.left) > 1
                && Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > 1).map(b => [a, b]));
            expect(cover, `${theme}: buttons that cover each other`).toEqual([]);
        }
    });

    test('what links to a page is beside it where there is room, and never over it', async ({ page }) => {
        const places = async () => {
            const [body, links] = [await box(page, 'main .node-page h1.page-title'), await box(page, 'main .page-footer')];
            return links.x >= body.x + body.width ? 'beside' : links.y >= body.y + body.height ? 'below' : 'over';
        };
        await page.setViewportSize({ width: 1440, height: 800 });
        await openWith(page, 'folio');
        await expect.poll(places).toBe('beside');
        // Beside the right sidebar a page of this window is too narrow for two columns.
        await page.setViewportSize({ width: 1240, height: 800 });
        await expect.poll(places).toBe('beside');
        await button(page, 'Show right sidebar').click();
        await expect.poll(places).toBe('below');
        await button(page, 'Close right sidebar').click();
        await expect.poll(places).toBe('beside');
        await page.setViewportSize({ width: 800, height: 800 });
        await expect.poll(places).toBe('below');
        expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(800);

        await page.setViewportSize({ width: 1440, height: 800 });
        await openWith(page, 'nameplate');
        await expect.poll(places).toBe('below');
    });

    test('a theme from a file can mix places', async ({ page }) => {
        await bootWithFeatures(page, features);
        await openSettings(page, 'Look');
        const add = (css: string) => page.getByLabel('Theme file')
            .setInputFiles({ name: 'mine.css', mimeType: 'text/css', buffer: Buffer.from(css) });
        await add(':root { --athens-place-dictate: menu; }');
        await expect(page.getByRole('alert').filter({ hasText: 'top, second, bottom' })).toBeVisible();
        await add(':root { --athens-name: "Mine"; --athens-place-shortcuts: second; --athens-place-days: bottom; }');
        await expect(page.getByRole('radio', { name: 'Mine' })).toBeChecked();
        await page.keyboard.press('Escape');

        await expect(page.locator('.parts-bar').getByRole('button', { name: 'Today' })).toBeVisible();
        const tabs = page.locator('.toolbar').getByRole('navigation', { name: 'Shortcuts' });
        await expect(tabs).toBeVisible();
        await expect(button(page, 'All Pages')).toBeVisible();
        // The tabs are over the page, and the left menu keeps its room.
        expect((await tabs.boundingBox())!.x).toBeGreaterThanOrEqual((await box(page, 'main')).x);
    });
});
