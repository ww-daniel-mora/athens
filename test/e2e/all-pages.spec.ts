import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage } from './utils';
import { visit, waitForStableLayout } from './state-utils';

// The table shows the dates when it has room for them, whatever the window's
// width: a sidebar takes room from the table, not from the window.
test('the pages table shows its date columns only when they fit', async ({ page }) => {
  await bootWithFeatures(page);
  await createPage(page, `all pages ${Date.now().toString(36)}`);
  await visit(page, '/pages');
  const created = page.getByRole('columnheader', { name: 'Created' });
  const fits = () => page.locator('[role=table] [role=presentation]').evaluate(el => el.scrollWidth <= el.clientWidth);

  for (const [width, shown] of [[1280, true], [900, false], [412, false]] as const) {
    await page.setViewportSize({ width, height: 900 });
    await waitForStableLayout(page);
    await expect(created, `${width}px wide`).toBeVisible({ visible: shown });
    expect(await fits(), `${width}px wide`).toBe(true);
  }
});
