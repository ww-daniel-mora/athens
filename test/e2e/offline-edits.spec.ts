import { expect, type Page } from '@playwright/test';
import { enableSave, test } from './web-test';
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

// The block and not its text: the text field lies over the text of a block that
// has the pointer.
const openBlock = (page: Page, text: string) =>
  page.locator('main .block-container').filter({ hasText: text }).first().click();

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
  const notice = page.getByRole('status').filter({ hasText: 'Your changes are kept on this device' });
  await expect(notice).toBeVisible({ timeout: 15_000 });

  await writeNextBlock(page, 'written offline');
  await expect(page.locator('main').getByText('written offline', { exact: true }).first()).toBeVisible();
  await openBlock(other, 'before');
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

// The page is gone before the server has answered. What was written is still on the device.
test('edits made without a connection are still there in a page that is opened later', async ({ page, context }) => {
  test.setTimeout(120_000);
  await bootWithFeatures(page);
  const title = `kept ${Date.now().toString(36)}`;
  await createPage(page, title);
  await saveLastBlock(page, 'before');
  await waitForRemoteIdle(page);

  await context.setOffline(true);
  await page.evaluate(() => (window as unknown as { __ATHENS_BEHAVIOR__: { dropConnection: () => void } })
    .__ATHENS_BEHAVIOR__.dropConnection());
  await writeNextBlock(page, 'first');
  await openBlock(page, 'first');
  await writeNextBlock(page, 'second');
  await expect(page.locator('main').getByText('second', { exact: true }).first()).toBeVisible();
  await page.close();
  await context.setOffline(false);

  const later = await context.newPage();
  await waitForBoot(later);
  await waitForRemoteIdle(later);
  await visitPage(later, title);
  const blocks = () => later.evaluate(title => (window as any).__ATHENS_BEHAVIOR__.snapshot(title)
    .flatMap((p: any) => p.children.map((block: any) => block.string)), title);
  await expect.poll(blocks).toEqual(['before', 'first', 'second']);

  // From the server now, once.
  await later.reload();
  await waitForBoot(later);
  await visitPage(later, title);
  await expect.poll(blocks).toEqual(['before', 'first', 'second']);
});

// Text becomes an edit some time after the last key. Leaving does not wait for that.
test('text that is being typed is there after a reload', async ({ page }) => {
  await bootWithFeatures(page);
  const title = `typing ${Date.now().toString(36)}`;
  await createPage(page, title);
  await saveLastBlock(page, 'before');
  await waitForRemoteIdle(page);
  await openBlock(page, 'before');
  await page.keyboard.press('End');
  await page.keyboard.type(' and after');
  await page.reload();
  await waitForBoot(page);
  await visitPage(page, title);
  await expect.poll(() => page.evaluate(title => (window as any).__ATHENS_BEHAVIOR__.snapshot(title)
    .flatMap((p: any) => p.children.map((block: any) => block.string)), title)).toEqual(['before and after']);
});

// A phone closes a page that is not on screen without a word.
test('text that is being typed is saved when the page is hidden', async ({ page }) => {
  await bootWithFeatures(page);
  const title = `hidden ${Date.now().toString(36)}`;
  await createPage(page, title);
  await saveLastBlock(page, 'before');
  await waitForRemoteIdle(page);
  await openBlock(page, 'before');
  await page.keyboard.press('End');
  await page.keyboard.type(' and after');
  // At once, so not by the save that follows a pause.
  expect(await page.evaluate(title => {
    Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true });
    document.dispatchEvent(new Event('visibilitychange'));
    return (window as any).__ATHENS_BEHAVIOR__.snapshot(title)[0].children[0].string;
  }, title)).toBe('before and after');
});

test('a page is left without a question once the changes are on the device', async ({ page, context }) => {
  await bootWithFeatures(page);
  await createPage(page, `leave ${Date.now().toString(36)}`);
  await saveLastBlock(page, 'before');
  await waitForRemoteIdle(page);
  await page.evaluate(enableSave);
  const questions: string[] = [];
  page.on('dialog', async dialog => {
    questions.push(dialog.type());
    await dialog.dismiss();
  });

  await context.setOffline(true);
  await page.evaluate(() => (window as unknown as { __ATHENS_BEHAVIOR__: { dropConnection: () => void } })
    .__ATHENS_BEHAVIOR__.dropConnection());
  await openBlock(page, 'before');
  await page.keyboard.press('End');
  await page.keyboard.type(' and after');
  // Not on the device yet, so the browser asks.
  await page.close({ runBeforeUnload: true });
  await expect.poll(() => questions).toEqual(['beforeunload']);
  // Now it is.
  await page.waitForTimeout(1000);
  await page.close({ runBeforeUnload: true });
  await expect.poll(() => page.isClosed()).toBe(true);
  expect(questions).toEqual(['beforeunload']);
});
