import { expect, type Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, saveLastBlock, waitForBoot, waitForRemoteIdle } from './utils';
import { visitPage } from './state-utils';

// Waits for the new block before typing: until it has the cursor, what is typed
// goes to the block before it.
const writeNextBlock = async (page: Page, text: string) => {
  await page.keyboard.press('End');
  await page.keyboard.press('Enter');
  await expect(page.locator('.block-input-textarea:focus')).toHaveValue('');
  await page.keyboard.type(text);
  await page.keyboard.press('Escape');
};

// The connection drops while two people have a page open. What each does in
// the meantime has to be there for both once it is back.
test('edits made without a connection are sent when it is back', async ({ page, context, browser }) => {
  test.setTimeout(120_000);
  await bootWithFeatures(page);
  const title = `offline ${Date.now().toString(36)}`;
  await createPage(page, title);
  await saveLastBlock(page, 'before');
  await waitForRemoteIdle(page);

  // A context of its own, so that only the first one goes offline.
  const otherContext = await browser.newContext();
  const other = await otherContext.newPage();
  await waitForBoot(other);
  await visitPage(other, title);
  await expect(other.locator('main').getByText('before', { exact: true }).first()).toBeVisible();

  await context.setOffline(true);
  await page.evaluate(() => (window as unknown as { __ATHENS_BEHAVIOR__: { dropConnection: () => void } })
    .__ATHENS_BEHAVIOR__.dropConnection());
  const notice = page.getByRole('status').filter({ hasText: 'Changes are not being saved' });
  await expect(notice).toBeVisible({ timeout: 15_000 });

  await writeNextBlock(page, 'written offline');
  await expect(page.locator('main').getByText('written offline', { exact: true }).first()).toBeVisible();
  await other.locator('main .block-container').filter({ hasText: 'before' }).first().click();
  await writeNextBlock(other, 'written meanwhile');
  await expect(other.locator('main').getByText('written meanwhile', { exact: true }).first()).toBeVisible();
  await waitForRemoteIdle(other);
  await expect(other.locator('main').getByText('written offline')).toHaveCount(0);

  await context.setOffline(false);
  await expect(notice).toHaveCount(0, { timeout: 40_000 });
  await waitForRemoteIdle(page);
  const blocks = (p: Page) => p.locator('main .block-container .block-content')
    .evaluateAll(els => els.map(el => el.textContent?.trim()).filter(Boolean));
  for (const text of ['before', 'written offline', 'written meanwhile']) {
    await expect(page.locator('main').getByText(text, { exact: true }).first()).toBeAttached();
    await expect(other.locator('main').getByText(text, { exact: true }).first()).toBeAttached();
  }
  await expect.poll(() => blocks(page)).toEqual(await blocks(other));

  // And on the server, not only on the two screens.
  await page.reload();
  await expect(page.locator('main').getByText('written offline', { exact: true }).first()).toBeAttached();
  await expect(page.locator('main').getByText('written meanwhile', { exact: true }).first()).toBeAttached();
  await otherContext.close();
});
