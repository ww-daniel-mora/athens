import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, lastBlockSelector, saveLastBlock, waitForRemoteIdle } from './utils';
import { visit, visitPage } from './state-utils';

test('a zoomed-in editor that is replaced does not later overwrite newer text', async ({ page }) => {
  // The fake clock keeps the zoomed-in editor's 2s autosave pending until the
  // block has newer text.
  await page.clock.install();
  await bootWithFeatures(page);
  await createPage(page, `autosave-${Date.now()}`);
  await page.locator('main .block-body').first().click();
  await saveLastBlock(page, 'start');
  const outlineUrl = page.url();

  await page.locator(lastBlockSelector).click();
  await page.keyboard.press('Control+o');
  await page.waitForURL(url => url.toString() !== outlineUrl);
  const zoomed = page.locator('main .block-page textarea.block-input-textarea').first();
  await zoomed.click();
  await zoomed.press('End');
  await page.keyboard.type(' older');

  const uid = (await zoomed.getAttribute('id'))!.replace('editable-uid-', '');

  // Replace the editor, then give the block newer text, both well inside the
  // autosave's 2s: a graph write, as another editor or client would make.
  await page.goBack();
  await expect(page.locator('main .block-page')).toHaveCount(0);
  await page.evaluate((blockUid) => {
    const w: any = window;
    const c = w.cljs.core;
    w.re_frame.core.dispatch(c.vector(
      c.keyword('block', 'save'),
      c.hash_map(c.keyword('uid'), blockUid, c.keyword('string'), 'newest', c.keyword('source'), c.keyword('test'))));
  }, uid);
  const newest = page.locator('main span.block').filter({ hasText: /^newest$/ });
  await expect(newest).toBeVisible();

  await page.clock.fastForward(3_000);
  await waitForRemoteIdle(page);
  await expect(newest).toBeVisible();
  await expect(page.locator('main span.block').filter({ hasText: 'older' })).toHaveCount(0);
});

test('what is picked from a menu after a pause is saved, however the page is left', async ({ page }) => {
  await bootWithFeatures(page);
  const name = `autosave pick ${Date.now().toString(36)}`;
  await createPage(page, name);
  await page.locator('main .block-body').first().click();
  await saveLastBlock(page, 'start');
  await visit(page, '/pages');
  await visitPage(page, name);
  const block = page.locator('main .block-body').first();
  await expect(block).toContainText('start');
  await block.click();
  await expect(block.locator('textarea')).toBeFocused();
  await page.keyboard.press('End');
  await page.keyboard.type(' [[autosave pick');
  // Longer than the autosave waits: it has saved what is typed so far.
  await page.waitForTimeout(2500);
  await waitForRemoteIdle(page);
  await page.locator('[id^="inline-search-item"]').filter({ hasText: name }).first().click();
  await expect(page.locator('textarea.block-input-textarea:focus')).toHaveValue(`start [[${name}]]`);
  // The browser's back, which does not blur the editor.
  await page.goBack();
  await expect(page).toHaveURL(/#\/pages$/);
  await waitForRemoteIdle(page);
  await page.goForward();
  await expect(block).toContainText(name);
  await expect(block).not.toContainText('[[autosave pick]]');
});
