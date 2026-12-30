import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { visit } from './state-utils';
import { athenaInputFieldLocator, bootWithFeatures, createPage, deleteCurrentPage, inputInAthena, saveLastBlockAndEnter, waitForBoot, waitForPageNavigation, waitForRemoteIdle } from './utils';

// A day page's uid comes from its title. A renamed day page keeps it, so a page
// with the day's title cannot be made again.

const titles = (page: Page, prefix: string) => page.evaluate((start) =>
  (window as any).__ATHENS_BEHAVIOR__.snapshot(start).map((node: any) => node.title), prefix);

// Not createPage: the second time, no page is made.
const openInAthena = async (page: Page, title: string) => {
  await inputInAthena(page, title);
  await page.press(athenaInputFieldLocator, 'Enter');
};

test('making a page whose day uid is taken says so and renames nothing', async ({ page }) => {
  await bootWithFeatures(page);
  // A day of its own for each run: the backend keeps its pages between tests.
  const year = 2100 + (Date.now() % 7000);
  const day = `March 13, ${year}`;
  const renamed = `Renamed day ${year}`;
  await openInAthena(page, day);
  await expect.poll(() => titles(page, day)).toEqual([day]);
  await page.evaluate(([from, to]) => {
    const w: any = window;
    const c = w.cljs.core;
    w.re_frame.core.dispatch(c.vector(
      c.keyword('page', 'rename'),
      c.hash_map(c.keyword('old-name'), from, c.keyword('new-name'), to, c.keyword('callback'), () => {})));
  }, [day, renamed]);
  await expect.poll(() => titles(page, renamed)).toEqual([renamed]);
  await waitForRemoteIdle(page);

  await openInAthena(page, day);

  await expect(page.getByText("Can't create the page: its uid belongs to another page or block.")).toBeVisible();
  expect(await titles(page, day)).toEqual([]);
  expect(await titles(page, renamed)).toEqual([renamed]);
});

test('the page of a block that is referred to shows who refers to it', async ({ page }) => {
  await bootWithFeatures(page);
  const run = Date.now();
  await createPage(page, `referred ${run}`);
  await page.locator('.block-container').first().click();
  await saveLastBlockAndEnter(page, `target ${run}`);
  const uid = await page.locator('main .block-container').first().getAttribute('data-uid');
  await createPage(page, `referring ${run}`);
  await page.locator('.block-container').first().click();
  await saveLastBlockAndEnter(page, `look at ((${uid})) ${run}`);
  await page.keyboard.press('Escape');
  await waitForRemoteIdle(page);

  await page.goto(`/#/page/${uid}`);
  await page.locator('main').getByRole('button', { name: /Linked References/ }).click();

  await expect(page.locator('main').getByText('look at')).toBeVisible();
});

test('an address without a page offers to create it', async ({ page }) => {
  await waitForBoot(page);
  const title = `not there ${Date.now().toString(36)}`;
  await visit(page, `/page-t/${encodeURIComponent(title)}`);
  await expect(page.getByRole('heading', { name: `There is no page “${title}”` })).toBeVisible();
  await page.getByRole('button', { name: 'Create this page' }).click();
  await waitForPageNavigation(page, title);
  await deleteCurrentPage(page);
});
