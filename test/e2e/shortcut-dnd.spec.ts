import { expect } from '@playwright/test';
import { test } from './web-test';
import { createPage, deleteCurrentPage, waitForPageNavigation, bootWithFeatures } from './utils';

const waitForRemoteIdle = async (page) => {
  await page.waitForFunction(() => (window as any).__ATHENS_BEHAVIOR__?.synced?.());
};

const openPageMenu = async (page) => {
  await page.locator('h1.page-title').getByRole('button', { name: 'Page menu' }).click();
};

// A shortcut, specifically - not "any button with this page's name".
// The page-title menu trigger carries the page name too, so while the
// test is sitting on the page it just created, an unscoped by-name
// lookup matches both it and the sidebar entry, and Playwright fails the
// whole test on strict mode rather than picking one. aria-roledescription
// is what actually distinguishes them: only the sortable shortcut has it.
const shortcut = (page, title: string) =>
  page.locator('[aria-roledescription="sortable"]').filter({ hasText: title });

const addCurrentPageAsShortcut = async (page, title: string) => {
  await openPageMenu(page);
  await page.getByRole('menuitem', { name: 'Add Shortcut' }).click();
  await waitForRemoteIdle(page);
  await expect(shortcut(page, title)).toBeVisible();
};

test('sidebar shortcuts can be reordered and retain their order', async ({ page }) => {
  const firstTitle = 'dnd-shortcut-first';
  const secondTitle = 'dnd-shortcut-second';

  // No feature this suite needs, stated explicitly rather than inheriting
  // whatever the previous spec left on - :comments in particular reserves
  // a 320px rail gutter, which moves the very coordinates this drag test
  // depends on.
  await bootWithFeatures(page);
  await createPage(page, firstTitle);
  await addCurrentPageAsShortcut(page, firstTitle);
  await createPage(page, secondTitle);
  await addCurrentPageAsShortcut(page, secondTitle);

  let first = shortcut(page, firstTitle);
  let second = shortcut(page, secondTitle);
  const firstBox = await first.boundingBox();
  const secondBox = await second.boundingBox();
  expect(firstBox).not.toBeNull();
  expect(secondBox).not.toBeNull();

  await page.mouse.move(firstBox!.x + firstBox!.width / 2, firstBox!.y + firstBox!.height / 2);
  await page.mouse.down();
  await page.mouse.move(secondBox!.x + secondBox!.width / 2, secondBox!.y + secondBox!.height / 2, { steps: 12 });
  await page.mouse.up();

  await expect.poll(async () => {
    const movedFirst = await first.boundingBox();
    const movedSecond = await second.boundingBox();
    return Boolean(movedFirst && movedSecond && movedFirst.y > movedSecond.y);
  }).toBe(true);
  await waitForRemoteIdle(page);

  await page.reload();
  await page.waitForSelector('[data-athens-ready="true"]');
  first = shortcut(page, firstTitle);
  second = shortcut(page, secondTitle);
  await expect.poll(async () => {
    const persistedFirst = await first.boundingBox();
    const persistedSecond = await second.boundingBox();
    return Boolean(persistedFirst && persistedSecond && persistedFirst.y > persistedSecond.y);
  }).toBe(true);

  // Remove test data from the shared e2e backend.
  await second.click();
  await waitForPageNavigation(page, secondTitle);
  await openPageMenu(page);
  await page.getByRole('menuitem', { name: 'Remove Shortcut' }).click();
  await waitForRemoteIdle(page);
  await deleteCurrentPage(page);
  await waitForRemoteIdle(page);

  await first.click();
  await waitForPageNavigation(page, firstTitle);
  await openPageMenu(page);
  await page.getByRole('menuitem', { name: 'Remove Shortcut' }).click();
  await waitForRemoteIdle(page);
  await deleteCurrentPage(page);
  await waitForRemoteIdle(page);
});
