import { readFileSync } from 'node:fs';
import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures } from './utils';
import { openSettings } from './state-utils';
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

test('a theme from the settings stays, and leaves the buttons where they are', async ({ page }) => {
    await bootWithFeatures(page);
    const places = () => page.locator('.toolbar button').evaluateAll(all =>
        all.map(button => Math.round(button.getBoundingClientRect().y)));
    const before = await places();
    expect(before.length).toBeGreaterThan(0);

    await openSettings(page);
    const choices = page.getByRole('radiogroup', { name: 'Theme' });
    await expect(choices.getByRole('radio', { name: 'Nameplate' })).toBeChecked();
    await choices.getByText('Hi-Fi').click();
    await expect(choices.getByRole('radio', { name: 'Hi-Fi' })).toBeChecked();
    // The arrow keys go from one to the next.
    await choices.getByRole('radio', { name: 'Hi-Fi' }).press('ArrowLeft');
    await expect(choices.getByRole('radio', { name: 'Index' })).toBeChecked();

    await openAthens(page);
    expect(await property(page, '--athens-corner')).toBe('0');
    await expect(page.locator('body')).toHaveCSS('font-family', /^"?Archivo/);
    await expect.poll(places).toEqual(before);
});

test('a theme can be added, saved and removed', async ({ page }) => {
    await bootWithFeatures(page);
    await openSettings(page);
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
    expect(await property(page, '--athens-menu')).toBe('#34374b');
    await openAthens(page, '/?theme=default');
    expect(await property(page, '--athens-page')).toBe('#fff');
});

for (const theme of ['classic', 'index', 'hi-fi']) {
    test(`${theme} has no serious accessibility violations in both modes`, async ({ page }) => {
        await page.goto('/');
        await page.evaluate(theme => localStorage.setItem('athens/theme', theme), theme);
        await bootWithFeatures(page, { comments: true, notifications: true, queries: true, reactions: true });
        for (const mode of ['light', 'dark']) {
            if (mode === 'dark') await page.keyboard.press('Alt+t');
            await expect(page.locator('html')).toHaveClass(new RegExp(`\\b${mode}\\b`));
            await openAthens(page, '/#/page-t/Welcome');
            expect.soft(await blockingViolations(page), `${mode}, a page`).toEqual([]);
            await openSettings(page);
            expect.soft(await blockingViolations(page), `${mode}, the settings`).toEqual([]);
            await page.keyboard.press('Escape');
            await expect(page.getByRole('dialog')).toHaveCount(0);
        }
    });
}
