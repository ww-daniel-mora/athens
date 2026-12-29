import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, exactBlock, saveLastBlock } from './utils';

const switcher = (page: Page) => page.locator('.graph-switcher');
const row = (page: Page, name: string | RegExp) => page.getByRole('menuitem', { name });
// Each graph is a load of the whole page, which takes seconds in a build for tests.
const ready = (page: Page) => expect(page.locator('[data-athens-ready="true"]')).toBeVisible({ timeout: 30_000 });

// A test here loads the page up to eight times.
test.describe.configure({ timeout: 120_000 });

const newGraph = async (page: Page, name: string, color: string) => {
    await switcher(page).click();
    await row(page, 'New graph').click();
    const form = page.getByRole('dialog', { name: 'New graph' });
    await form.getByLabel('Name').fill(name);
    // The input itself is hidden in its colored tile.
    await form.locator('label').filter({ has: page.getByRole('radio', { name: color }) }).click();
    await expect(form.getByRole('radio', { name: color })).toBeChecked();
    await form.getByRole('button', { name: 'Make graph' }).click();
    await expect(page).toHaveURL(/\/g\/[a-z0-9]+\/(#.*)?$/, { timeout: 30_000 });
    await ready(page);
    await expect(switcher(page)).toContainText(name);
};

const goTo = async (page: Page, name: string) => {
    await ready(page);
    await switcher(page).click();
    await row(page, new RegExp(name)).click();
    await expect(switcher(page)).toContainText(name, { timeout: 30_000 });
    await ready(page);
};

test('A new graph is empty, and what is written in it stays in it', async ({ page }) => {
    const missing: string[] = [];
    page.on('response', response => { if (response.status() === 404) missing.push(response.url()); });
    const name = `Garden ${Date.now()}`;
    await bootWithFeatures(page);
    await createPage(page, `Only in the first ${name}`);
    await saveLastBlock(page, 'a secret of the first');

    await newGraph(page, name, 'green');
    await expect.poll(() => page.evaluate(() =>
        getComputedStyle(document.documentElement).getPropertyValue('--graph-color').trim())).toMatch(/^#1f7a4d$/i);
    await page.keyboard.press('ControlOrMeta+k');
    await page.locator('#athena-input').fill('Only in the first');
    await expect(page.getByRole('button', { name: /Create page/i })).toBeVisible();
    await expect(page.locator('.athena-modal').getByText(name)).toHaveCount(0);
    await page.keyboard.press('Escape');

    await createPage(page, 'Seeds');
    await saveLastBlock(page, 'tomatoes');
    await page.reload();
    await ready(page);
    await expect(exactBlock(page, 'tomatoes')).toBeVisible();

    await goTo(page, 'Athens');
    // Back on the page that was open there.
    await expect(exactBlock(page, 'a secret of the first')).toBeVisible();
    expect(missing).toEqual([]);
});

test('Athens opens with the graph and the page that were open last', async ({ page }) => {
    const name = `Diary ${Date.now()}`;
    await bootWithFeatures(page);
    await newGraph(page, name, 'purple');
    await createPage(page, 'Dear diary');
    await saveLastBlock(page, 'it rained');
    await goTo(page, 'Athens');
    await goTo(page, name);
    await expect(exactBlock(page, 'it rained')).toBeVisible();

    await page.goto('/');
    await expect(page).toHaveURL(/\/g\/[a-z0-9]+\//);
    await expect(switcher(page)).toContainText(name);
    // The first graph is still one tap away, and then it is the last one.
    await goTo(page, 'Athens');
    await page.goto('/');
    await ready(page);
    await expect(switcher(page)).toContainText('Athens');
});

test('A search for the name of a graph goes there', async ({ page }) => {
    const name = `Recipes ${Date.now()}`;
    await bootWithFeatures(page);
    await newGraph(page, name, 'red');
    await goTo(page, 'Athens');
    await page.keyboard.press('ControlOrMeta+k');
    await page.locator('#athena-input').fill(name.toLowerCase());
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('Enter');
    await expect(page).toHaveURL(/\/g\//);
    await expect(switcher(page)).toContainText(name);
});

test('An owner changes the name, and an address of no graph says so', async ({ page }) => {
    const name = `Work ${Date.now()}`;
    await bootWithFeatures(page);
    await newGraph(page, name, 'teal');
    await switcher(page).click();
    await row(page, `Settings of ${name}`).click();
    await page.getByLabel('Name').fill(`${name} notes`);
    await page.getByLabel('Name').press('Enter');
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await expect(switcher(page)).toContainText(`${name} notes`);

    await page.goto('/g/nothere/');
    await expect(page.getByText('This graph is not open to you')).toBeVisible();
    await page.getByRole('button', { name: 'Go to your graphs' }).click();
    await ready(page);
    await expect(switcher(page)).toContainText('Athens');
});
