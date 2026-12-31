import { expect } from '@playwright/test';
import { test } from './web-test';
import { createPage, deleteCurrentPage, waitForPageNavigation, waitForRemoteIdle, bootWithFeatures } from './utils';
import { closeMenu, waitForStableLayout, openMenu, touchDrag } from './state-utils';

const openPageMenu = async (page) => {
  await page.locator('.toolbar, main h1.page-title').getByRole('button', { name: 'Page menu' }).click();
};

// A shortcut, specifically - not "any button with this page's name".
// The page-title menu trigger carries the page name too, so while the
// test is sitting on the page it just created, an unscoped by-name
// lookup matches both it and the sidebar entry, and Playwright fails the
// whole test on strict mode rather than picking one. aria-roledescription
// is what actually distinguishes them: only the sortable shortcut has it.
// What follows the pointer is a copy of it outside the sidebar, there until it has landed.
const shortcut = (page, title: string) =>
  page.locator('.menu-surface [aria-roledescription="sortable"]').filter({ hasText: title });

// A phone shows the first ones until the list is unfolded.
const openShortcuts = async (page) => {
  await openMenu(page);
  const folded = page.locator('.menu-lists button[aria-expanded="false"]').filter({ hasText: 'Shortcuts' });
  if (await folded.count()) await folded.click();
};

const addCurrentPageAsShortcut = async (page, title: string) => {
  await openPageMenu(page);
  await page.getByRole('menuitem', { name: 'Add shortcut' }).click();
  await waitForRemoteIdle(page);
  // Shortcuts are listed in the left sidebar, a closed sheet on a phone.
  await openShortcuts(page);
  await expect(shortcut(page, title)).toBeVisible();
  await closeMenu(page);
};

test('sidebar shortcuts can be reordered and retain their order', async ({ page, browserName, hasTouch }) => {
  // Fresh titles: a shortcut left by an earlier attempt or project would
  // already be one, and the page menu would not offer "Add shortcut".
  const id = Date.now().toString(36);
  const firstTitle = `dnd-shortcut-first-${id}`;
  const secondTitle = `dnd-shortcut-second-${id}`;

  // No feature this suite needs, stated explicitly rather than inheriting
  // whatever the previous spec left on - :comments in particular reserves
  // a 320px rail gutter, which moves the very coordinates this drag test
  // depends on.
  await bootWithFeatures(page);
  await createPage(page, firstTitle);
  await addCurrentPageAsShortcut(page, firstTitle);
  await createPage(page, secondTitle);
  await addCurrentPageAsShortcut(page, secondTitle);

  await openShortcuts(page);
  let first = shortcut(page, firstTitle);
  let second = shortcut(page, secondTitle);
  // Together in sight, whatever else other tests have put in the menu.
  await second.scrollIntoViewIfNeeded();
  await waitForStableLayout(page);
  const firstBox = await first.boundingBox();
  const secondBox = await second.boundingBox();
  expect(firstBox).not.toBeNull();
  expect(secondBox).not.toBeNull();

  const from = { x: firstBox!.x + firstBox!.width / 2, y: firstBox!.y + firstBox!.height / 2 };
  const to = { x: secondBox!.x + secondBox!.width / 2, y: secondBox!.y + secondBox!.height / 2 };
  // Emulation limit: Playwright cannot send Firefox a touch drag, so
  // firefox-touch covers the reorder itself with the mouse.
  if (hasTouch && browserName === 'chromium') {
    await touchDrag(page, from, to, first);
  } else {
    await page.mouse.move(from.x, from.y);
    await page.mouse.down();
    await page.mouse.move(to.x, to.y, { steps: 12 });
    await page.mouse.up();
  }

  await expect.poll(async () => {
    const movedFirst = await first.boundingBox();
    const movedSecond = await second.boundingBox();
    return Boolean(movedFirst && movedSecond && movedFirst.y > movedSecond.y);
  }).toBe(true);
  // Positions also change while the drag is only a preview. Document order
  // changes, and the drag overlay (a third match) is gone, only once the drop
  // has been applied; only then is there a write to wait for.
  await expect(page.locator('[aria-roledescription="sortable"]').filter({ hasText: id }))
    .toHaveText([secondTitle, firstTitle]);
  await waitForRemoteIdle(page);

  await page.reload();
  await page.waitForSelector('[data-athens-ready="true"]');
  await openShortcuts(page);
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
  await page.getByRole('menuitem', { name: 'Remove shortcut' }).click();
  await waitForRemoteIdle(page);
  await deleteCurrentPage(page);
  await waitForRemoteIdle(page);

  await openShortcuts(page);
  await first.click();
  await waitForPageNavigation(page, firstTitle);
  await openPageMenu(page);
  await page.getByRole('menuitem', { name: 'Remove shortcut' }).click();
  await waitForRemoteIdle(page);
  await deleteCurrentPage(page);
  await waitForRemoteIdle(page);
});
