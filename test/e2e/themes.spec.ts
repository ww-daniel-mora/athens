import { readFileSync } from 'node:fs';
import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures } from './utils';
import { goToSection, openAccountMenu, openSettings } from './state-utils';
import { blockingViolations } from './accessibility';

const property = (page: Page, name: string) => page.evaluate(name =>
    getComputedStyle(document.documentElement).getPropertyValue(name).trim(), name);

const openAthens = async (page: Page, address = '/') => {
    await page.goto(address);
    await page.locator('[data-athens-ready="true"]').waitFor();
};

const sea = ':root { --athens-name: "Sea"; --athens-page: #cfe6ea; }';
const addTheme = (page: Page, css: string) =>
    page.getByLabel('Theme file').setInputFiles({ name: 'sea.css', mimeType: 'text/css', buffer: Buffer.from(css) });

test('a theme from the settings stays', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page, 'Look');
    const choices = page.getByRole('radiogroup', { name: 'Theme' });
    await expect(choices.getByRole('radio', { name: 'Nameplate' })).toBeChecked();
    await choices.getByText('Hi-Fi').click();
    await expect(choices.getByRole('radio', { name: 'Hi-Fi' })).toBeChecked();
    // The arrow keys go from one to the next.
    await choices.getByRole('radio', { name: 'Hi-Fi' }).press('ArrowLeft');
    await expect(choices.getByRole('radio', { name: 'Pebble' })).toBeChecked();
    await choices.getByText('Index').click();

    await openAthens(page);
    expect(await property(page, '--athens-corner')).toBe('0');
    await expect(page.locator('body')).toHaveCSS('font-family', /^"?Archivo/);
});

test('a theme can be added, saved and removed', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page, 'Look');
    const own = page.getByRole('radio', { name: 'Sea' });

    await addTheme(page, ':root { --athens-pge: red; }');
    await expect(page.getByRole('alert').filter({ hasText: '--athens-pge' })).toBeVisible();
    await expect(own).toHaveCount(0);

    await addTheme(page, sea);
    await expect(own).toBeChecked();
    await expect(page.locator('body')).toHaveCSS('background-color', 'rgb(207, 230, 234)');

    const saved = page.waitForEvent('download');
    await page.getByRole('button', { name: 'Save a copy of Sea' }).click();
    const file = await saved;
    expect(file.suggestedFilename()).toBe('Sea.css');
    expect(readFileSync(await file.path(), 'utf8')).toBe(sea);

    await page.getByRole('button', { name: 'Remove Sea' }).click();
    await expect(own).toHaveCount(0);
    await expect(page.getByRole('radio', { name: 'Nameplate' })).toBeChecked();
});

test('?theme=default leaves a theme that nobody can read', async ({ page }) => {
    await bootWithFeatures(page);
    await page.evaluate(() => localStorage.setItem('athens/theme', 'hi-fi'));
    await openAthens(page);
    expect(await property(page, '--athens-menu')).toBe('#2b2d33');
    await openAthens(page, '/?theme=default');
    expect(await property(page, '--athens-page')).toBe('#fff');
});

for (const theme of ['folio', 'pebble', 'hi-fi', 'console', 'index']) {
    test(`${theme} has no serious accessibility violations in both modes`, async ({ page }) => {
        await page.goto('/');
        await page.evaluate(theme => localStorage.setItem('athens/theme', theme), theme);
        await bootWithFeatures(page, { comments: true, notifications: true, queries: true, reactions: true });
        for (const mode of ['light', 'dark']) {
            if (mode === 'dark') await page.keyboard.press('Alt+t');
            await expect(page.locator('html')).toHaveClass(new RegExp(`\\b${mode}\\b`));
            await openAthens(page, '/#/page-t/Welcome');
            expect.soft(await blockingViolations(page), `${mode}, a page`).toEqual([]);
            await openAccountMenu(page);
            expect.soft(await blockingViolations(page), `${mode}, the menus`).toEqual([]);
            await page.getByRole('menuitem', { name: /^Settings/ }).click();
            await goToSection(page, 'Look');
            await expect(page.getByRole('dialog').getByRole('radio', { name: 'Nameplate' })).toBeVisible();
            expect.soft(await blockingViolations(page), `${mode}, the settings`).toEqual([]);
            await page.keyboard.press('Escape');
            await expect(page.getByRole('dialog')).toHaveCount(0);
        }
    });
}

test('a theme can put space around the menu and the page, and make the title large', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page, 'Look');
    await addTheme(page, `:root { --athens-name: "Sheets"; --athens-gap: 20px; --athens-backdrop: rgb(1, 2, 3);
        --athens-panel-edge: 3px; --athens-panel-corner: 12px; --athens-title-size: 4rem; --athens-page-width: 30rem; }`);
    await expect(page.getByRole('radio', { name: 'Sheets' })).toBeChecked();
    await openAthens(page);

    const { width, height } = page.viewportSize()!;
    const main = (await page.locator('main').boundingBox())!;
    const line = (await page.locator('.toolbar').boundingBox())!;
    if (width < 768) {
        // No room for it on a phone.
        expect([main.x, main.width, line.x, line.y]).toEqual([0, width, 0, 0]);
    } else {
        expect([main.y, main.x + main.width, main.y + main.height]).toEqual([20, width - 20, height - 20]);
        // Inside the edge of the panels.
        expect([line.x, line.y]).toEqual([23, 23]);
        await expect(page.locator('#main-layout')).toHaveCSS('background-color', 'rgb(1, 2, 3)');
        await expect(page.locator('main')).toHaveCSS('border-radius', '12px');
    }
    expect((await page.locator('main article').first().boundingBox())!.width).toBeLessThanOrEqual(480);
    // Nothing is wider than the screen.
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
});
