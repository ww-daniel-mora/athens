import { expect } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, pageTitleLocator, todaysDate, menuButtonLocator } from './utils';

test('boot test', async ({ page }) => {
  await waitForBoot(page);
  // The way to the left sidebar is visible.
  await expect(page.locator(menuButtonLocator).first()).toBeVisible();
  // Todays daily note is visible.
  await expect(page.locator(pageTitleLocator).first()).toHaveText(todaysDate());
});
