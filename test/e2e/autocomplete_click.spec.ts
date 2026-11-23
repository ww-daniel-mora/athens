import { expect } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage, bootWithFeatures } from './utils';

// Regression coverage for a real bug: clicking an autocomplete suggestion
// (slash commands, [[page refs]], #hashtags, ::properties, ;;templates) did
// nothing, because the click blurred the textarea first, and the click
// handler's target lookup + text-replacement mechanism both depended on
// that textarea still being focused. See MODERNIZATION_LEARNINGS.md for the
// full root-cause writeup. No prior e2e coverage existed for this feature
// at all - which is exactly how it went unnoticed.

test.beforeEach(async ({ page }) => {
  await waitForBoot(page);
  // Explicit, not assumed: instance features are shared across every spec
  // file on this run's backend, not per-session.
  await bootWithFeatures(page);
  await createPage(page, 'autocomplete-click-test');
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

test('clicking a slash command option replaces the trigger text', async ({ page }) => {
  await page.locator('.block-body').first().click();
  // /todo inserts the plain {{[[TODO]]}} checkbox markup - see
  // slash-options in textarea_keydown.cljs.
  await page.keyboard.type('/todo', { delay: 15 });
  await expect(page.locator('[id^="dropdown-item-"]').first()).toBeVisible();

  await page.locator('[id^="dropdown-item-"]').first().click();

  // The "/todo" trigger text is replaced by the checkbox markup, which
  // renders as a checkbox. This is what the original
  // click-vs-blur race bug would have prevented (see the file header):
  // the click would have been a no-op and "/todo" would still be sitting
  // there as plain text.
  await expect(page.locator('.block-body input[type="checkbox"]')).toBeVisible();
});

test('clicking a page-ref suggestion replaces the trigger text', async ({ page }) => {
  await page.locator('.block-body').first().click();
  await page.keyboard.type('see [[Welcome', { delay: 15 });
  const option = page.locator('[id^="inline-search-item"]', { hasText: 'Welcome' }).first();
  await expect(option).toBeVisible();

  await option.click();

  await page.locator('.block-body').first().click();
  const value = await page.locator('.block-body textarea[id^="editable-uid-"]').first().inputValue();
  expect(value).toBe('see [[Welcome]]');
});
