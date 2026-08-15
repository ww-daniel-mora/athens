import { expect } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage } from './utils';

// Regression coverage for a real bug: clicking an autocomplete suggestion
// (slash commands, [[page refs]], #hashtags, ::properties, ;;templates) did
// nothing, because the click blurred the textarea first, and the click
// handler's target lookup + text-replacement mechanism both depended on
// that textarea still being focused. See MODERNIZATION_LEARNINGS.md for the
// full root-cause writeup. No prior e2e coverage existed for this feature
// at all - which is exactly how it went unnoticed.

test.beforeEach(async ({ page }) => {
  await waitForBoot(page);
  await createPage(page, 'autocomplete-click-test');
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

test('clicking a slash command option replaces the trigger text', async ({ page }) => {
  await page.locator('.block-body').first().click();
  await page.keyboard.type('/todo', { delay: 15 });
  await expect(page.locator('[id^="dropdown-item-"]').first()).toBeVisible();

  await page.locator('[id^="dropdown-item-"]').first().click();

  // Renders as a real checkbox, not the literal "{{[[TODO]]}}" text.
  await expect(page.locator('.block-body input[type="checkbox"]')).toBeVisible();
  await page.locator('.block-body').first().click();
  const value = await page.locator('.block-body textarea[id^="editable-uid-"]').first().inputValue();
  expect(value.trim()).toBe('{{[[TODO]]}}');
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
