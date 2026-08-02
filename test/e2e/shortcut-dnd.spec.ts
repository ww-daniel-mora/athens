import { expect } from '@playwright/test';
import { test } from './web-test';
import { createPage, deleteCurrentPage, waitForBoot, waitForPageNavigation } from './utils';

const waitForRemoteIdle = async (page) => {
  await page.waitForFunction(() => (window as any).__ATHENS_BEHAVIOR__?.synced?.());
};

const openPageMenu = async (page) => {
  await page.locator('h1.page-title').getByRole('button', { name: 'Page menu' }).click();
};

const addCurrentPageAsShortcut = async (page, title: string) => {
  await openPageMenu(page);
  await page.getByRole('menuitem', { name: 'Add Shortcut' }).click();
  await waitForRemoteIdle(page);
  await expect(page.getByRole('button', { name: title, exact: true })).toBeVisible();
};

test('sidebar shortcuts can be reordered and retain their order', async ({ page }) => {
  const firstTitle = 'dnd-shortcut-first';
  const secondTitle = 'dnd-shortcut-second';

  await waitForBoot(page);
  await createPage(page, firstTitle);
  await addCurrentPageAsShortcut(page, firstTitle);
  await createPage(page, secondTitle);
  await addCurrentPageAsShortcut(page, secondTitle);

  let first = page.getByRole('button', { name: firstTitle, exact: true });
  let second = page.getByRole('button', { name: secondTitle, exact: true });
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
  first = page.getByRole('button', { name: firstTitle, exact: true });
  second = page.getByRole('button', { name: secondTitle, exact: true });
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
