import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, menuButtonLocator } from './utils';

// The menu standing open at the left, or on a phone the sheet of its button. It
// can start open or closed.
test('the menu opens and closes', async ({ page }) => {
  await bootWithFeatures(page);
  const settings = page.locator('.menu-foot').getByRole('button', { name: 'Settings' });
  const isOpen = await settings.isVisible();
  for (const next of [!isOpen, isOpen]) {
    await page.locator(menuButtonLocator).click();
    await expect(settings).toBeVisible({ visible: next });
  }
});
