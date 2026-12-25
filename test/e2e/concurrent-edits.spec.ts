import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, saveLastBlock, waitForBoot, waitForRemoteIdle } from './utils';
import { visitPage } from './state-utils';

// Two tabs are two clients: each has its own connection and its own copy of
// the graph, so one sees the other's edits as somebody else's.

test('text typed in a block that another client deletes can still be copied', async ({ page, context }) => {
  await bootWithFeatures(page);
  const title = `concurrent ${Date.now().toString(36)}`;
  await createPage(page, title);
  await saveLastBlock(page, 'saved text');
  await waitForRemoteIdle(page);

  const other = await context.newPage();
  await waitForBoot(other);
  await visitPage(other, title);
  const block = other.locator('main .block-container').filter({ hasText: 'saved text' }).first();
  await expect(block).toBeVisible();

  // Typing here, not saved yet: the editor waits for a pause of two seconds.
  await page.locator('main .block-container').filter({ hasText: 'saved text' }).first().click();
  const editor = page.locator('.block-input-textarea:focus');
  await expect(editor).toHaveValue('saved text');
  await editor.evaluate((el: HTMLTextAreaElement) => el.setSelectionRange(el.value.length, el.value.length));

  // Selected in the other tab beforehand, so that the deletion lands inside
  // that pause.
  await block.click();
  await expect(other.locator('.block-input-textarea:focus')).toHaveValue('saved text');
  await other.keyboard.press('Shift+ArrowDown');
  await expect(other.locator('.block-container.is-selected')).toHaveCount(1);
  await page.keyboard.type(' and more');
  await other.keyboard.press('Backspace');
  await expect(other.locator('main').getByText('saved text')).toHaveCount(0);

  const message = page.getByRole('status').filter({ hasText: 'This block was deleted while you were typing' });
  await expect(message).toBeVisible();
  await expect(message).toContainText('saved text and more');
  await expect(message.getByRole('button', { name: 'Copy text' })).toBeVisible();
});
