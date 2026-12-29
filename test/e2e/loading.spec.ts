import { test } from './web-test';
import { expect, type Page } from '@playwright/test';
import { visitPage } from './state-utils';
import { showSidebar } from './types-utils';
import { bootWithFeatures, createPage, saveLastBlock, saveLastBlockAndEnter, waitForBoot, waitForRemoteIdle } from './utils';

// The app starts with the names of the pages, and asks for blocks when they are looked at.
// Here the questions wait until `answer` is called.
const holdQuestions = async (page: Page) => {
  let holding = true;
  let waiting: (() => void)[] = [];
  await page.routeWebSocket(/.*/, ws => {
    const server = ws.connectToServer();
    ws.onMessage(message => {
      if (holding && String(message).includes('graph/read')) waiting.push(() => server.send(message));
      else server.send(message);
    });
  });
  return {
    answer: () => {
      holding = false;
      waiting.forEach(send => send());
      waiting = [];
    },
  };
};

// Each message of the server takes this much longer.
const slowConnection = (page: Page, delay: number) =>
  page.routeWebSocket(/.*/, ws => {
    const server = ws.connectToServer();
    let last = Promise.resolve();
    ws.onMessage(message => server.send(message));
    server.onMessage(message => {
      const due = new Promise(resolve => setTimeout(resolve, delay));
      last = last.then(() => due).then(() => ws.send(message));
    });
  });

const main = (page: Page) => page.locator('main');
const lines = (page: Page) => main(page).locator('.loading-lines').first();

const makePage = async (page: Page, name: string) => {
  await bootWithFeatures(page);
  const title = `${name} ${Date.now().toString(36)}`;
  await createPage(page, title);
  await saveLastBlock(page, 'what is on it');
  await waitForRemoteIdle(page);
  return title;
};

test('a page has its title and grey lines until its blocks are here', async ({ page, context }) => {
  const title = await makePage(page, 'slow');
  const later = await context.newPage();
  const questions = await holdQuestions(later);
  await waitForBoot(later);
  await later.goto(`/#/page-t/${encodeURIComponent(title)}`);
  await expect(main(later).getByText(title).first()).toBeVisible();
  await expect(lines(later)).toBeVisible();
  await expect(main(later).getByText('Type to begin...')).toHaveCount(0);

  questions.answer();
  await expect(main(later).getByText('what is on it', { exact: true }).first()).toBeVisible();
  await expect(main(later).locator('.loading-lines')).toHaveCount(0);
});

test('the address of a block shows that it is loading, and then the block', async ({ page, context }) => {
  await makePage(page, 'zoomed');
  const uid = await page.locator('main .block-container').first().getAttribute('data-uid');
  const later = await context.newPage();
  const questions = await holdQuestions(later);
  await waitForBoot(later);
  await later.goto(`/#/page/${uid}`);
  await expect(lines(later)).toBeVisible();
  questions.answer();
  await expect(main(later).getByText('what is on it', { exact: true }).first()).toBeVisible();
  await later.goto('/#/page/no-such-block');
  await expect(later.getByText(/not found|doesn't exist|couldn't find/i).first()).toBeVisible();
});

test('without a connection a page says that it is not on this device', async ({ page, context }) => {
  test.setTimeout(60_000);
  const title = await makePage(page, 'away');
  // The block that someone else is in loads for everyone, so not one of this page.
  await makePage(page, 'elsewhere');
  const later = await context.newPage();
  await waitForBoot(later);
  await context.setOffline(true);
  await later.evaluate(() => (window as any).__ATHENS_BEHAVIOR__.dropConnection());
  await later.evaluate(title => { location.hash = `#/page-t/${encodeURIComponent(title)}`; }, title);
  await expect(main(later).getByText('It loads when there is a connection.').first()).toBeVisible({ timeout: 20_000 });
  await context.setOffline(false);
  await expect(main(later).getByText('what is on it', { exact: true }).first()).toBeVisible({ timeout: 40_000 });
});

// Undo needs all that went away, also what was never on this device.
test('a page that is deleted before its blocks are here comes back whole', async ({ page, context }) => {
  const title = await makePage(page, 'deleted');
  const later = await context.newPage();
  const questions = await holdQuestions(later);
  await waitForBoot(later);
  await later.goto(`/#/page-t/${encodeURIComponent(title)}`);
  await expect(lines(later)).toBeVisible();
  await later.getByRole('button', { name: 'Page menu' }).first().click();
  await later.getByRole('menuitem', { name: 'Delete page' }).click();
  const pages = () => later.evaluate(title => (window as any).__ATHENS_BEHAVIOR__.snapshot(title)
    .map((p: any) => p.children.map((block: any) => block.string)), title);
  expect(await pages()).toHaveLength(1);

  questions.answer();
  await expect.poll(pages).toEqual([]);
  await later.keyboard.press('ControlOrMeta+z');
  await expect.poll(pages).toEqual([['what is on it']]);
  await waitForRemoteIdle(later);
  await visitPage(page, title);
  await expect(main(page).getByText('what is on it', { exact: true }).first()).toBeVisible();
});

// It was found on the server. Nobody has opened the page that it is on.
test('a mention on a page that was never open can be linked', async ({ page, context }) => {
  const name = `subject${Date.now().toString(36)}`;
  await bootWithFeatures(page);
  await createPage(page, `about ${name}`);
  await saveLastBlock(page, `all of ${name} here`);
  await createPage(page, name);
  await waitForRemoteIdle(page);
  const later = await context.newPage();
  await waitForBoot(later);
  await visitPage(later, name);
  await later.getByRole('button', { name: 'Unlinked References' }).click();
  await later.getByRole('button', { name: 'Link', exact: true }).first().click();
  await expect(main(later).getByText('Linked References').first()).toBeVisible();
  await waitForRemoteIdle(later);
  await visitPage(page, `about ${name}`);
  await expect(main(page).getByText(`all of [[${name}]] here`).or(main(page).getByRole('button', { name })).first()).toBeVisible();
});

// Of the page that a link is on, only the block with the link is here at first.
test('a block in the list of links is moved between those beside it, and back', async ({ page, context }) => {
  const name = `target${Date.now().toString(36)}`;
  const from = `from ${name}`;
  await bootWithFeatures(page);
  await createPage(page, name);
  await createPage(page, from);
  await saveLastBlockAndEnter(page, 'first');
  await saveLastBlockAndEnter(page, `second [[${name}]]`);
  await saveLastBlock(page, 'third');
  await waitForRemoteIdle(page);
  const later = await context.newPage();
  // So that the key comes before the blocks beside this one.
  await slowConnection(later, 400);
  await waitForBoot(later);
  await visitPage(later, name);
  const outline = () => page.evaluate(title => (window as any).__ATHENS_BEHAVIOR__.snapshot(title)
    .map((p: any) => p.children.map((block: any) => [block.string, block.children.length])), from);
  const before = [[['first', 0], [`second [[${name}]]`, 0], ['third', 0]]];
  expect(await outline()).toEqual(before);

  await expect(later.getByRole('button', { name: /Linked References 1/ })).toBeVisible();
  // At the start: the link is further on.
  await main(later).locator('.block-content').filter({ hasText: 'second' }).first().click({ position: { x: 8, y: 8 } });
  await expect(main(later).locator('textarea:focus')).toHaveValue(`second [[${name}]]`);
  await later.keyboard.press('Tab');
  await expect.poll(outline).toEqual([[['first', 1], ['third', 0]]]);
  await later.keyboard.press('ControlOrMeta+z');
  await expect.poll(outline).toEqual(before);
});

test('the menu for "/" has the types of the person when they come after it was opened', async ({ page }) => {
  const questions = await holdQuestions(page);
  await bootWithFeatures(page);
  await createPage(page, `menu ${Date.now().toString(36)}`);
  await main(page).locator('textarea:focus').pressSequentially('/Task');
  await expect(page.getByText('Your types', { exact: true })).toHaveCount(0);
  questions.answer();
  await expect(page.getByText('Your types', { exact: true })).toBeVisible();
});

// A new graph has a query in the left sidebar, which reads the kinds of its properties.
test('nothing loads for ever', async ({ page }) => {
  await bootWithFeatures(page, { queries: true, properties: true });
  await page.goto('/#/pages');
  await waitForRemoteIdle(page);
  await showSidebar(page);
  await expect(page.locator('.pinned-query').first()).toBeVisible();
  await expect(page.locator('.loading-lines')).toHaveCount(0);
});
