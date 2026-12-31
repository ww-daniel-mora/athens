import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import {
    saveLastBlockAndEnter, waitForBoot, createPage, deleteCurrentPage, bootWithFeatures
} from './utils';


const rightClickFirstBullet = async (page: Page) => {
  await page.click('.block-body >> nth=0 >> [aria-label="Block anchor"]', {
    button: 'right'
  });
};

const firstBullet = (page: Page) => page.locator('.block-body >> nth=0 >> [aria-label="Block anchor"]');

const expectUsableMenuAtBullet = async (page: Page) => {
  const anchorBox = await firstBullet(page).boundingBox();
  const menu = page.locator('.app-context-menu');
  const menuBox = await menu.boundingBox();
  const firstItemBox = await menu.getByRole('menuitem').first().boundingBox();
  const iconBoxes = await menu.locator('[role="menuitem"] svg').evaluateAll(icons =>
    icons.map(icon => {
      const rect = icon.getBoundingClientRect();
      return { width: rect.width, height: rect.height };
    }));

  expect(anchorBox).not.toBeNull();
  expect(menuBox).not.toBeNull();
  expect(firstItemBox).not.toBeNull();

  // Floating UI may flip above the anchor near a viewport edge. In either
  // placement the menu must remain horizontally aligned and vertically
  // adjacent to the bullet, never stranded at the viewport origin.
  expect(Math.abs(menuBox!.x - anchorBox!.x)).toBeLessThanOrEqual(4);
  const verticalGap = Math.min(
    Math.abs(menuBox!.y - (anchorBox!.y + anchorBox!.height)),
    Math.abs((menuBox!.y + menuBox!.height) - anchorBox!.y),
  );
  expect(verticalGap).toBeLessThanOrEqual(12);
  expect(firstItemBox!.height).toBeLessThanOrEqual(48);
  expect(iconBoxes.length).toBeGreaterThan(0);
  for (const iconBox of iconBoxes) {
    expect(iconBox.width).toBeLessThanOrEqual(32);
    expect(iconBox.height).toBeLessThanOrEqual(32);
  }
};

test.describe("no blocks selected", () => {
  const copySelector = 'text="Copy block ref"';

  test.beforeEach(async ({ page }) => {
    // Plain blocks only. Declared rather than inherited: instance features
    // live in SecureStore's SQLite and outlive both the test and the backend
    // process, so without this the suite runs against whatever the previously
    // executed spec happened to leave switched on.
    await bootWithFeatures(page);
    await createPage(page, 'copy-refs-no-selection');
    await saveLastBlockAndEnter(page, "alice");
    await rightClickFirstBullet(page);
  });

  test.afterEach(async ({ page }) => {
    await deleteCurrentPage(page);
  });

  test('right-click one block', async ({ page }) => {
    await expect(page.locator(copySelector)).toBeVisible();
    await expectUsableMenuAtBullet(page);
  });

  test('clicking out of the context menu onto the surrounding page closes context menu', async ({ page }) => {
    // Over the title: on a phone the menu covers the middle of the page.
    await page.locator('.node-page').click({ position: { x: 4, y: 4 } });
    await expect(page.locator(copySelector)).not.toBeVisible();
  });

  // This should close the context menu but doesn't yet.
  test('clicking out of the context menu on the block itself closes context menu', async ({ page }) => {
    await page.click('text=alice');
    await expect(page.locator(copySelector)).not.toBeVisible();
  });
})


test('left-clicking a bullet opens a compact menu anchored to that bullet', async ({ page }) => {
  await waitForBoot(page);
  await createPage(page, 'left-click-block-menu');
  await saveLastBlockAndEnter(page, 'left-click me');

  await firstBullet(page).click();
  await expect(page.locator('text="Copy block ref"')).toBeVisible();
  await expectUsableMenuAtBullet(page);

  await deleteCurrentPage(page);
});


test('tapping a bullet opens a menu that fits the screen, acts and zooms in', async ({ page, hasTouch }) => {
  test.skip(!hasTouch, 'touch projects only');
  await bootWithFeatures(page, { reactions: true, comments: true });
  const title = `block menu by touch ${Date.now()}`;
  await createPage(page, title);
  await saveLastBlockAndEnter(page, 'tap me');
  await page.keyboard.press('Escape');

  const bullet = page.locator('main .block-body').filter({ hasText: 'tap me' }).getByRole('button', { name: 'Block anchor' });
  const menu = page.locator('.app-context-menu');
  await bullet.tap();
  const items = menu.getByRole('menuitem');
  await expect(items.filter({ hasText: 'Open block' })).toBeVisible();

  const viewport = page.viewportSize()!;
  for (const item of await items.all()) {
    // Polled: the menu scales in.
    await expect.poll(async () => {
      const box = (await item.boundingBox())!;
      return box.width >= 43.99 && box.height >= 43.99
        && box.x >= 0 && box.y >= 0
        && box.x + box.width <= viewport.width && box.y + box.height <= viewport.height;
    }, { message: `${await item.textContent()} is a full touch target on screen` }).toBe(true);
  }

  await items.filter({ hasText: 'Add comment' }).tap();
  await expect(menu).not.toBeVisible();
  await expect(page.getByPlaceholder('Comment', { exact: true })).toBeVisible();

  await bullet.tap();
  await items.filter({ hasText: 'Open block' }).tap();
  await expect(page).toHaveURL(/#\/page\/[^/]+$/);
  await expect(page.locator('main h1.page-title')).toContainText('tap me');
});


test('copy-refs with multiple blocks selected', async ({ page }) => {
  // Setup
  await waitForBoot(page);
  await createPage(page, 'copy-refs-multiple');

  await saveLastBlockAndEnter(page, "one");
  await saveLastBlockAndEnter(page, "two");
  await saveLastBlockAndEnter(page, "three");

  // Drag and drop up from three to one
  await page.dragAndDrop("text=three", "text=one");

  await rightClickFirstBullet(page);

  // Should see an option to copy all selected refs
    // TODO: this doesn't work right now, Stuart needs to take a look
  // await expect(page.locator('text="Copy selected block refs"')).toBeVisible();

  // Teardown
  await deleteCurrentPage(page);
});
