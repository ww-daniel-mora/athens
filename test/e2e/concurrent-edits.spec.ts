import { expect, type Page } from '@playwright/test';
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

test('two people who write on one page at the same time see the same page', async ({ page, browser }) => {
  // Athens starts three times in it, which takes more than 30 seconds on a slow machine.
  test.setTimeout(90_000);
  await bootWithFeatures(page);
  const title = `together ${Date.now().toString(36)}`;
  await createPage(page, title);
  await saveLastBlock(page, 'shared');
  await waitForRemoteIdle(page);
  const otherContext = await browser.newContext();
  const other = await otherContext.newPage();
  await waitForBoot(other);
  await visitPage(other, title);

  const write = async (who: Page, name: string) => {
    await who.locator('main .block-container').filter({ hasText: 'shared' }).first().click();
    for (const n of [1, 2, 3]) {
      await who.keyboard.press('End');
      await who.keyboard.press('Enter');
      await expect(who.locator('.block-input-textarea:focus')).toHaveValue('');
      await who.keyboard.type(`${name} ${n}`);
    }
    // One level in, under the block before it.
    await who.keyboard.press('Tab');
    await who.keyboard.press('Escape');
  };
  await Promise.all([write(page, 'one'), write(other, 'two')]);

  // Each block and the one that it is under. A block that had the cursor also has its text
  // in an editor.
  const outline = (who: Page) => who.locator('main .block-container').evaluateAll(blocks => {
    const text = (block?: Element | null) => {
      const content = block?.querySelector('.block-content')?.cloneNode(true) as Element | undefined;
      content?.querySelectorAll('textarea').forEach(editor => editor.remove());
      return content?.textContent?.trim();
    };
    return blocks.map(block => [text(block), text(block.parentElement?.closest('.block-container'))]);
  });
  const texts = ['one 1', 'one 2', 'one 3', 'shared', 'two 1', 'two 2', 'two 3'];
  for (const who of [page, other]) {
    await expect.poll(async () => (await outline(who)).map(([text]) => text).filter(Boolean).sort()).toEqual(texts);
  }
  await expect.poll(async () => JSON.stringify(await outline(page)) === JSON.stringify(await outline(other))).toBe(true);
  const seen = await outline(page);
  expect(seen).toContainEqual(['one 3', 'one 2']);
  expect(seen).toContainEqual(['two 3', 'two 2']);

  await page.reload();
  await expect.poll(() => outline(page)).toEqual(seen);
  await otherContext.close();
});
