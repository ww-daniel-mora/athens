import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, waitForRemoteIdle } from './utils';
import { typeOnScreen } from './state-utils';

// Every inline menu (/, [[, ((, #, ;;, ::) picked by pointer - a tap on the
// touch projects - and typing with no delay between keys, where the second key
// of a pair arrives before the next frame.

const focused = (page: Page) => page.locator('main textarea.block-input-textarea:focus');

// A page with a template (a block with one child), a block to refer to, and an
// empty last block for the test to type in.
// Tab and Shift+Tab reach the screen through the server.
const nested = (page: Page) => page.locator('main .block-container .block-container textarea.block-input-textarea:focus');

const setUp = async (page: Page, hasTouch: boolean) => {
  const id = `${Date.now()}${Math.floor(Math.random() * 1000)}`;
  const target = `Target${id}`;
  await bootWithFeatures(page, { properties: true });
  await createPage(page, target);
  await createPage(page, `menus-${id}`);
  const first = page.locator('main .block-body').first();
  await (hasTouch ? first.tap() : first.click());
  await focused(page).waitFor();
  await page.keyboard.type(`Recipe${id}`);
  await page.keyboard.press('Enter');
  await expect(focused(page)).toHaveValue('');
  await waitForRemoteIdle(page);
  await page.keyboard.press('Tab');
  await expect(nested(page)).toHaveValue('');
  await waitForRemoteIdle(page);
  await page.keyboard.type(`Step${id}`);
  await page.keyboard.press('Enter');
  await expect(focused(page)).toHaveValue('');
  await waitForRemoteIdle(page);
  await expect(nested(page)).toHaveValue('');
  await page.keyboard.press('Shift+Tab');
  await expect(nested(page)).toHaveCount(0);
  await expect(focused(page)).toHaveValue('');
  await waitForRemoteIdle(page);
  // The editor must still have the focus when the item gets its click: a blur
  // there would save the trigger text over what the item writes.
  const pick = async (item: Locator) => {
    await item.waitFor();
    await page.evaluate(() => {
      const editor = document.activeElement;
      document.addEventListener('click',
        () => { (window as any).__focusKept = document.activeElement === editor; },
        { capture: true, once: true });
    });
    await (hasTouch ? item.tap() : item.click());
    expect(await page.evaluate(() => (window as any).__focusKept)).toBe(true);
  };
  return { id, target, pick };
};

const suggestion = (page: Page, text: string | RegExp) =>
  page.locator('[id^="inline-search-item"]', { hasText: text }).first();

test('a slash command picked from the menu', async ({ page, hasTouch }) => {
  const { pick } = await setUp(page, hasTouch);
  await page.keyboard.type('/todo');
  await pick(page.locator('[id^="dropdown-item-"]').first());
  await expect(focused(page)).toHaveValue('{{[[TODO]]}} ');
});

test('a page link picked from the [[ menu', async ({ page, hasTouch }) => {
  const { target, pick } = await setUp(page, hasTouch);
  await page.keyboard.type(`see [[${target.slice(0, -1)}`);
  await pick(suggestion(page, target));
  await expect(focused(page)).toHaveValue(`see [[${target}]]`);
});

test('a block reference picked from the (( menu', async ({ page, hasTouch }) => {
  const { id, pick } = await setUp(page, hasTouch);
  await page.keyboard.type(`((Step${id}`);
  await pick(suggestion(page, `Step${id}`));
  await expect(focused(page)).toHaveValue(/^\(\([a-zA-Z0-9-]+\)\)$/);
});

test('a page picked from the # menu', async ({ page, hasTouch }) => {
  const { target, pick } = await setUp(page, hasTouch);
  await page.keyboard.type(`#${target.slice(0, -1)}`);
  await pick(suggestion(page, target));
  await expect(focused(page)).toHaveValue(`#[[${target}]]`);
});

test('a template picked from the ;; menu', async ({ page, hasTouch }) => {
  const { id, pick } = await setUp(page, hasTouch);
  await page.keyboard.type(`;;Recipe${id}`);
  await pick(suggestion(page, `Recipe${id}`));
  // The template's children are pasted in; the trigger text goes.
  await expect(page.locator('main span.block', { hasText: `Step${id}` })).toHaveCount(2);
  await expect(page.locator('main textarea.block-input-textarea', { hasText: ';;' })).toHaveCount(0);
});

test('an existing property picked from the :: menu', async ({ page, hasTouch }) => {
  const { target, pick } = await setUp(page, hasTouch);
  await page.keyboard.press('Tab');
  await expect(nested(page)).toHaveValue('');
  await waitForRemoteIdle(page);
  await page.keyboard.type(`::${target.slice(0, -1)}`);
  await pick(suggestion(page, new RegExp(`^${target}$`)));
  // The picked page is the key, not the half-typed query.
  await expect(page.getByRole('button', { name: 'Property name' }).filter({ hasText: new RegExp(`^:?${target}:?$`) })).toBeVisible();
});

for (const composes of [false, true]) {
  test.describe(composes ? 'an on-screen keyboard that composes' : 'an on-screen keyboard', () => {
    test('links a page', async ({ page, hasTouch }) => {
      const { target, pick } = await setUp(page, hasTouch);
      await typeOnScreen(page, `see [[${target.slice(0, -1)}`, composes);
      await pick(suggestion(page, target));
      await expect(focused(page)).toHaveValue(`see [[${target}]]`);
      await expect(focused(page)).toHaveJSProperty('selectionStart', `see [[${target}]]`.length);
    });

    test('filters the commands, and Enter takes the first', async ({ page, hasTouch }) => {
      await setUp(page, hasTouch);
      await typeOnScreen(page, '/embe', composes);
      const items = page.locator('[id^="dropdown-item-"]');
      await expect(items).toHaveText([/YouTube Embed/, /iframe Embed/, /Block Embed/]);
      await page.keyboard.press('Enter');
      await expect(focused(page)).toHaveValue('{{[[youtube]]: }}');
    });

    test('closes a menu whose trigger is deleted, and Enter keeps the text', async ({ page, hasTouch }) => {
      await setUp(page, hasTouch);
      // Typed in a composition, brackets do not close by themselves.
      if (!composes) {
        await typeOnScreen(page, '[[');
        await expect(focused(page)).toHaveValue('[[]]');
        await expect(page.locator('.autocomplete-popover')).toBeVisible();
        await typeOnScreen(page, '\b');
        await expect(focused(page)).toHaveValue('[]');
        await expect(page.locator('.autocomplete-popover')).toBeHidden();
        await typeOnScreen(page, '\b');
        await expect(focused(page)).toHaveValue('');
      }
      for (const trigger of ['/', '#', ';;']) {
        await typeOnScreen(page, trigger, composes);
        await expect(page.locator('.autocomplete-popover')).toBeVisible();
        await typeOnScreen(page, '\b', composes);
        await expect(page.locator('.autocomplete-popover')).toBeHidden();
        await focused(page).fill('');
      }
      await typeOnScreen(page, '/\bhello world', composes);
      await page.keyboard.press('Enter');
      await expect(focused(page)).toHaveValue('');
      await expect(page.locator('main span.block', { hasText: /^hello world$/ })).toHaveCount(1);
    });
  });
}

test('an on-screen keyboard types over the closing half of a pair', async ({ page, hasTouch }) => {
  await setUp(page, hasTouch);
  await typeOnScreen(page, '[[new page]]');
  await expect(focused(page)).toHaveValue('[[new page]]');
  await expect(page.locator('.autocomplete-popover')).toBeHidden();
});

test('a slash command after an earlier slash replaces its own text only', async ({ page, hasTouch }) => {
  await setUp(page, hasTouch);
  await page.keyboard.type('a/b /');
  await page.keyboard.press('Backspace');
  await expect(page.locator('.autocomplete-popover')).toBeHidden();
  await page.keyboard.type('/todo');
  await page.keyboard.press('Enter');
  await expect(focused(page)).toHaveValue('a/b {{[[TODO]]}} ');
});

for (const [open, close] of [['[[', ']]'], ['((', '))']]) {
  test(`${open} typed with no delay closes as a pair, 20 times`, async ({ page, hasTouch }) => {
    test.setTimeout(120_000);
    await setUp(page, hasTouch);
    for (let i = 0; i < 20; i++) {
      await page.keyboard.type(`${open}ab`);
      await expect(focused(page)).toHaveValue(`${open}ab${close}`);
      await page.keyboard.press('Escape');
      await focused(page).fill('');
    }
  });
}

test('a property typed with no delay right after indenting keeps its key and value, 20 times', async ({ page, hasTouch }) => {
  test.setTimeout(300_000);
  const { id } = await setUp(page, hasTouch);
  for (let i = 0; i < 20; i++) {
    const [key, value] = [`Key${i}of${id}`, `value${i}`];
    await createPage(page, `property-${i}-${id}`);
    const first = page.locator('main .block-body').first();
    await (hasTouch ? first.tap() : first.click());
    await focused(page).waitFor();
    await page.keyboard.type('Book');
    await page.keyboard.press('Enter');
    await expect(focused(page)).toHaveValue('');
    await waitForRemoteIdle(page);
    await page.keyboard.press('Tab');
    // The indented editor is on screen; the server's reply may not be in yet.
    await expect(nested(page)).toHaveValue('');
    await page.keyboard.type(`::${key}`);
    await page.keyboard.press('Enter');
    await page.keyboard.type(value);
    await expect(page.getByRole('button', { name: 'Property name' }).filter({ hasText: key })).toBeVisible();
    await expect(focused(page)).toHaveValue(value);
    await waitForRemoteIdle(page);
    await expect(focused(page)).toHaveValue(value);
  }
});
