import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, deleteCurrentPage, openCurrentPageInSidebar, waitForRemoteIdle } from './utils';
import { createType, createTypedBlock, stamp } from './types-utils';
import { centre, chooseOption, touchDrag, touchSwipe, waitForStableLayout } from './state-utils';

// What a finger drags: right sidebar items, board columns and board cards. A
// held finger drags and a swipe scrolls. Where a moving finger cannot be sent
// (Firefox), or there is none (desktop), the reorder is done with the mouse.

const isPhone = (page: Page) => page.viewportSize()!.width < 768;

type Point = { x: number, y: number };

const drag = async (page: Page, finger: boolean, from: Point, to: Point, lifted: Locator) => {
  if (finger) {
    await touchDrag(page, from, to, lifted);
    return;
  }
  await page.mouse.move(from.x, from.y);
  await page.mouse.down();
  await page.mouse.move(to.x, to.y, { steps: 20 });
  await page.mouse.up();
};

test('right sidebar items are dragged by their header, and a swipe scrolls', async ({ page, browserName, hasTouch }) => {
  const finger = hasTouch && browserName === 'chromium';
  await bootWithFeatures(page, {});
  const id = stamp();
  const titles = [`touch first ${id}`, `touch second ${id}`];
  const sidebar = page.locator('#right-sidebar');
  const headers = sidebar.locator('.sidebar-item-header').filter({ hasText: id });
  const title = (name: string) => sidebar.getByRole('button', { name, exact: true });

  for (const name of titles) {
    await createPage(page, name);
    await openCurrentPageInSidebar(page, name);
    // The drawer covers the page.
    if (isPhone(page)) {
      await sidebar.getByRole('button', { name: 'Close right sidebar' }).click();
      await expect(sidebar).toHaveCount(0);
    }
  }
  if (isPhone(page)) {
    await page.getByRole('button', { name: 'More', exact: true }).click();
    await page.getByRole('menuitem', { name: 'Show right sidebar' }).click();
  }
  await expect(headers).toHaveCount(2);
  const before = await headers.allInnerTexts();
  const swapped = [before[1], before[0]];

  // Closed, so both headers are on screen together. At the left end: in a
  // narrow drawer the item's buttons cover the middle.
  const leftEnd = async (name: string) => {
    const box = (await title(name).boundingBox())!;
    return { x: box.x + 12, y: box.y + box.height / 2 };
  };
  for (const name of before) {
    await title(name).click({ position: { x: 8, y: 10 } });
    await expect(headers.filter({ hasText: name }).locator('..').locator('.node-page')).toHaveCount(0);
    await waitForRemoteIdle(page);
  }

  if (finger) {
    const scroller = sidebar.locator('.right-sidebar-content');
    const size = page.viewportSize()!;
    // Ends just under the second header, so the drawer has something to scroll.
    const second = (await title(before[1]).boundingBox())!;
    await page.setViewportSize({ width: size.width, height: Math.ceil(second.y + second.height) + 4 });
    const from = await leftEnd(before[1]);
    await touchSwipe(page, from, { x: from.x, y: 5 });
    await expect.poll(() => scroller.evaluate(el => el.scrollTop)).toBeGreaterThan(0);
    await expect(headers).toHaveText(before);
    await page.setViewportSize(size);
    await waitForStableLayout(page);
    await scroller.evaluate(el => el.scrollTo(0, 0));
  }

  await drag(page, finger, await leftEnd(before[1]), await leftEnd(before[0]),
    sidebar.getByRole('button', { name: `Reorder ${before[1]}`, exact: true }));
  await expect(headers).toHaveText(swapped);
  await waitForRemoteIdle(page);

  // Saved on the user's page, so take both out again. The last button beside an
  // item's title removes it.
  for (const name of titles) {
    await headers.filter({ hasText: name }).getByRole('button', { name: 'Close', exact: true }).last().click();
    await expect(title(name)).toHaveCount(0);
    await waitForRemoteIdle(page);
  }
});

test('board columns and cards are dragged by touch, and a swipe scrolls', async ({ page, browserName, hasTouch }) => {
  test.setTimeout(120_000);
  const finger = hasTouch && browserName === 'chromium';
  await bootWithFeatures(page, { queries: true, properties: true });
  const id = stamp();
  const typeName = `Card${id}`;
  const stage = `Stage${id}`;
  await createType(page, typeName, [stage]);
  await createPage(page, 'touch-drag-' + id);
  await createTypedBlock(page, typeName, 'card one', 'alpha');
  await createTypedBlock(page, typeName, 'card two', 'beta');

  const editor = page.locator('main textarea.block-input-textarea:visible').last();
  await editor.click();
  await editor.pressSequentially('/query');
  await page.getByRole('button', { name: 'Query', exact: true }).click();
  await chooseOption(page, 'entity-type', `[[${typeName}]]`);
  await chooseOption(page, 'group-by', stage);
  await chooseOption(page, 'layout', 'board');

  const board = page.locator('main .board-el');
  const scroller = board.locator('.query-board-scroller');
  const headings = board.getByRole('heading', { name: /^(alpha|beta)$/ });
  const column = (name: string) => scroller.locator(':scope > div').filter({ has: page.getByRole('heading', { name, exact: true }) });
  // first(): while one is dragged, a second copy of it follows the finger.
  const card = (name: string) => board.locator('[aria-roledescription="sortable"]').filter({ hasText: name }).first();
  const header = (name: string) => board.getByRole('button').filter({ has: page.getByRole('heading', { name, exact: true }) }).first();
  await expect(headings).toHaveText(['alpha', 'beta']);
  await scroller.evaluate(el => el.scrollIntoView({ block: 'center' }));

  // A phone shows only part of the next column, and a finger stays on screen.
  const onScreen = (point: Point) => ({ x: Math.min(point.x, page.viewportSize()!.width - 8), y: point.y });

  // Once the momentum of a swipe or a drag's edge scrolling has ended.
  const rewind = async () => {
    await waitForStableLayout(page);
    await scroller.evaluate(el => el.scrollTo(0, 0));
    await waitForStableLayout(page);
  };

  if (finger && isPhone(page)) {
    for (const target of [header('alpha'), card('card one').getByText('card one')]) {
      const from = await centre(target);
      await touchSwipe(page, from, { x: from.x - 120, y: from.y });
      await expect.poll(() => scroller.evaluate(el => el.scrollLeft)).toBeGreaterThan(0);
      await expect(headings).toHaveText(['alpha', 'beta']);
      await expect(column('alpha').getByText('card one')).toBeVisible();
      await rewind();
    }
  }

  // Dragging leaves the page where it is, whichever field was used last.
  const pageScroll = () => page.locator('#main-layout').evaluate(el => el.scrollTop);
  const before = await pageScroll();
  await drag(page, finger, await centre(header('alpha')), onScreen(await centre(header('beta'))), header('alpha'));
  await expect(headings).toHaveText(['beta', 'alpha']);
  expect(Math.abs(await pageScroll() - before)).toBeLessThan(20);
  await waitForRemoteIdle(page);
  await rewind();

  // By the title: a card is short, and its button is near the middle.
  const cardTitle = (name: string) => card(name).getByText(name);
  await drag(page, finger, await centre(cardTitle('card two')), onScreen(await centre(cardTitle('card one'))), card('card two'));
  await expect(column('alpha').getByText('card two')).toBeVisible();
  await waitForRemoteIdle(page);

  // The button on a card is not a drag handle: a press that slips far enough to
  // start a drag, and stays on the button, is still a click.
  await waitForStableLayout(page);
  const open = await centre(card('card one').getByRole('button', { name: 'Open in right sidebar' }));
  await page.mouse.move(open.x - 5, open.y);
  await page.mouse.down();
  await page.mouse.move(open.x + 5, open.y, { steps: 5 });
  await page.mouse.up();
  const sidebar = page.locator('#right-sidebar');
  await expect(sidebar.getByText('card one').first()).toBeVisible();
  await sidebar.getByRole('button', { name: 'Close', exact: true }).last().click();
  await expect(sidebar.getByText('card one')).toHaveCount(0);
  await waitForRemoteIdle(page);
  if (isPhone(page)) {
    await sidebar.getByRole('button', { name: 'Close right sidebar' }).click();
    await expect(sidebar).toHaveCount(0);
  }
  await deleteCurrentPage(page);
});
