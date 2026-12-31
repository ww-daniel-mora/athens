import { Browser, expect, Page } from '@playwright/test';
import { closeMenu, goToSection, openMenu, openSettings } from './state-utils';
import { test } from './web-test';
import { bootWithFeatures, createPage, exactBlock, saveLastBlock } from './utils';

// Where the default theme names the open graph: over the menu, and on a phone on its button.
const openGraph = (page: Page) => page.locator('[data-testid="graph-row"], .navigation-bar .menu-door').first();
const inSwitcher = (page: Page, name: string | RegExp) => page.getByRole('menu', { name: 'Graphs' }).getByRole('menuitem', { name });
const openSwitcher = async (page: Page) => {
    await openMenu(page);
    await page.getByRole('button', { name: /^Graph: / }).click();
};
// Each graph is a load of the whole page, which takes seconds in a build for tests.
const ready = (page: Page) => expect(page.locator('[data-athens-ready="true"]')).toBeVisible({ timeout: 30_000 });

// A test here loads the page up to eight times.
test.describe.configure({ timeout: 120_000 });

const newGraph = async (page: Page, name: string, color: string) => {
    await openSwitcher(page);
    await inSwitcher(page, 'New graph').click();
    const form = page.getByRole('dialog', { name: 'New graph' });
    await form.getByLabel('Name').fill(name);
    // The input itself is hidden in its colored tile.
    await form.locator('label').filter({ has: page.getByRole('radio', { name: color }) }).click();
    await expect(form.getByRole('radio', { name: color })).toBeChecked();
    await form.getByRole('button', { name: 'Make graph' }).click();
    await expect(page).toHaveURL(/\/g\/[a-z0-9]+\/(#.*)?$/, { timeout: 30_000 });
    await ready(page);
    await expect(openGraph(page)).toContainText(name);
};

const goTo = async (page: Page, name: string) => {
    await ready(page);
    await openSwitcher(page);
    await inSwitcher(page, new RegExp(name)).click();
    await expect(openGraph(page)).toContainText(name, { timeout: 30_000 });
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
    await expect(openGraph(page)).toContainText(name);
    // The first graph is still one tap away, and then it is the last one.
    await goTo(page, 'Athens');
    await page.goto('/');
    await ready(page);
    await expect(openGraph(page)).toContainText('Athens');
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
    await expect(openGraph(page)).toContainText(name);
});

test('An owner changes the name, and an address of no graph says so', async ({ page }) => {
    const name = `Work ${Date.now()}`;
    await bootWithFeatures(page);
    await newGraph(page, name, 'teal');
    await openSettings(page, 'Name and color');
    await page.getByLabel('Name', { exact: true }).fill(`${name} notes`);
    // Going elsewhere saves it, and so does closing with the text half done.
    await goToSection(page, 'People');
    await expect(page.getByRole('dialog', { name: 'Settings' }).getByText(`${name} notes`, { exact: true })).toBeVisible();
    await goToSection(page, 'Name and color');
    await page.getByLabel('Name', { exact: true }).fill(`${name} and more`);
    await page.keyboard.press('Escape');
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await expect(openGraph(page)).toContainText(`${name} and more`);

    await page.goto('/g/nothere/');
    await expect(page.getByText('This graph is not open to you')).toBeVisible();
    await page.getByRole('button', { name: 'Go to your graphs' }).click();
    await ready(page);
    await expect(openGraph(page)).toContainText('Athens');
});

const openPeople = async (page: Page) => {
    await openSettings(page, 'People');
    return page.getByRole('dialog', { name: 'Settings' });
};

/** Someone else in a browser of their own, who accepted this invite. */
const guest = async (browser: Browser, link: string, name: string, email: string) => {
    const page = await (await browser.newContext()).newPage();
    const answer = await page.request.post('/api/v1/auth/complete-invite', {
        data: { inviteToken: link.split('/').pop(), displayName: name, email, password: 'a password for tests' },
        headers: { 'X-Requested-With': 'XMLHttpRequest' },
    });
    expect(answer.ok(), await answer.text()).toBe(true);
    await page.goto('/');
    await ready(page);
    return page;
};

test('An owner invites, adds and removes people, and who is taken out no longer sees the graph', async ({ page, browser }) => {
    const stamp = Date.now();
    const name = `Club ${stamp}`;
    const email = `bo-${stamp}@example.com`;
    await bootWithFeatures(page);
    await newGraph(page, name, 'brown');
    await createPage(page, 'Dates');
    await saveLastBlock(page, 'Thursday');

    // No account has this address yet, and an admin can invite.
    const form = await openPeople(page);
    await form.getByRole('button', { name: 'Add a person' }).click();
    await form.getByLabel('Email').fill(email);
    await form.getByLabel('Email').press('Enter');
    await form.getByRole('button', { name: 'Make an invite link' }).click();
    const link = await form.getByText(/^http.*invite/).innerText({ timeout: 10_000 });

    // The list of accounts names the graph of each invite, and leads here to make one.
    await goToSection(page, 'Accounts');
    await expect(form.getByText(`to ${name}`, { exact: true })).toBeVisible();
    await form.getByRole('button', { name: `Invite someone to ${name}` }).click();
    await expect(form.getByRole('button', { name: 'Add a person' })).toBeVisible();

    // The graph is the only one that Bo is in, so the bare address goes there.
    const bo = await guest(browser, link, `Bo ${stamp}`, email);
    await expect(openGraph(bo)).toContainText(name);
    await expect(bo).toHaveURL(/\/g\//);

    // Bo can be taken out while the graph is open there.
    await page.keyboard.press('Escape');
    await page.reload();
    await ready(page);
    await openMenu(page);
    await expect(page.getByTestId('graph-row')).toContainText(`You and Bo ${stamp}`);
    await closeMenu(page);
    await openPeople(page);
    await form.getByRole('button', { name: `Change Bo ${stamp}` }).click();
    await page.getByRole('menuitem', { name: 'Remove from this graph' }).click();
    await expect(form.getByText(`Bo ${stamp}`)).toHaveCount(0);
    await expect(bo.getByText('You are not in a graph')).toBeVisible({ timeout: 30_000 });

    // With an account, the address is enough. An owner more, and the first one can leave.
    await form.getByRole('button', { name: 'Add a person' }).click();
    await form.getByLabel('Email').fill(email);
    await form.getByRole('button', { name: 'Add', exact: true }).click();
    await form.getByRole('button', { name: `Change Bo ${stamp}` }).click();
    await page.getByRole('menuitem', { name: 'Make an owner' }).click();
    await expect(form.getByText('Owner', { exact: true })).toHaveCount(2);
    await bo.reload();
    await ready(bo);
    await expect(openGraph(bo)).toContainText(name);

    await form.getByRole('button', { name: 'Leave this graph' }).click();
    await form.getByRole('button', { name: 'Leave', exact: true }).click();
    await expect(page).toHaveURL(/localhost:\d+\/(#.*)?$/, { timeout: 30_000 });
    await ready(page);
    await expect(openGraph(page)).toContainText('Athens');
    await openSwitcher(page);
    await expect(inSwitcher(page, 'New graph')).toBeVisible();
    await expect(inSwitcher(page, new RegExp(name))).toHaveCount(0);

    // As an admin, whoever left still sees that the graph is there.
    const all = await (await page.request.get('/api/v1/admin/graphs?limit=1000')).json();
    expect(all.data).toContainEqual(expect.objectContaining({ name, owners: [expect.objectContaining({ displayName: `Bo ${stamp}` })] }));
    await bo.context().close();
});

test('A new graph is closed to agents until you say otherwise', async ({ page }) => {
    const name = `Agents ${Date.now()}`;
    await bootWithFeatures(page);
    await newGraph(page, name, 'blue');
    await openSettings(page, 'AI agents');
    const choice = (graph: string) => page.getByLabel(`What your agents may do in ${graph}`, { exact: true });
    await expect(choice(name)).toHaveValue('none');
    // The first graph is on the same list, and stays as it is.
    const before = await choice('Athens').inputValue();
    await choice(name).selectOption('Read');
    // To leave the page before that could stop the request.
    await expect(page.getByRole('dialog', { name: 'Settings' }).getByText('Saved', { exact: true })).toBeVisible();
    await page.reload();
    await openSettings(page, 'AI agents');
    await expect(choice(name)).toHaveValue('read');
    await expect(choice('Athens')).toHaveValue(before);
});

test('An owner deletes a graph, and it is gone for everyone who has it open', async ({ page, browser }) => {
    const stamp = Date.now();
    const name = `Old plans ${stamp}`;
    await bootWithFeatures(page);
    await newGraph(page, name, 'red');
    const address = new URL(page.url()).pathname;
    const graph = address.split('/')[2];
    await createPage(page, 'Plan');
    await saveLastBlock(page, 'start over');
    const invite = await page.request.post('/api/v1/admin/invites', {
        data: { kind: 'link', role: 'member', graph },
        headers: { 'X-Requested-With': 'XMLHttpRequest' },
    });
    const bo = await guest(browser, (await invite.json()).url, `Bo ${stamp}`, `bo-${stamp}@example.com`);
    await expect(openGraph(bo)).toContainText(name);

    await openSettings(page, 'Name and color');
    const form = page.getByRole('dialog', { name: 'Settings' });
    await form.getByRole('button', { name: 'Delete this graph' }).click();
    await expect(form.getByText('You and the other person in it')).toBeVisible();
    await expect(form.getByRole('button', { name: 'Delete for good' })).toBeDisabled();
    await form.getByLabel(`Type ${name} to delete it`).fill(name);
    await form.getByRole('button', { name: 'Delete for good' }).click();

    await expect(page).toHaveURL(/localhost:\d+\/(#.*)?$/, { timeout: 30_000 });
    await ready(page);
    await expect(openGraph(page)).toContainText('Athens');
    await openSwitcher(page);
    await expect(inSwitcher(page, 'New graph')).toBeVisible();
    await expect(inSwitcher(page, new RegExp(name))).toHaveCount(0);
    await expect(bo.getByText('You are not in a graph')).toBeVisible({ timeout: 30_000 });
    expect((await page.request.get(`${address}api/v1/pages`)).status()).toBe(404);
    await bo.context().close();

    // The first graph stays.
    await page.reload();
    await openSettings(page, 'Name and color');
    await expect(page.getByLabel('Name', { exact: true })).toHaveValue('Athens');
    await expect(page.getByRole('button', { name: 'Delete this graph' })).toHaveCount(0);
});
