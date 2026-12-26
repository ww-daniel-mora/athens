import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, waitForRemoteIdle } from './utils';
import { addTypeProperty, makeCurrentPageAType, openFilledPicker, runTypeCommand, stamp } from './types-utils';

// Creating a typed block on a phone: committing one slot's value opens the
// next, with no Tab key.

const kinds = ['Text', 'Number', 'Date', 'Person', 'Page', 'Choice'];

const setKind = async (page: Page, key: string, kind: string) => {
  await createPage(page, key);
  await page.getByRole('button', { name: 'Properties', exact: true }).click();
  const picker = page.locator('main').getByLabel('Property kind');
  await openFilledPicker(picker, 'Text');
  await picker.fill(kind);
  await page.getByRole('option', { name: kind, exact: true }).click();
  await expect(picker).toHaveValue(kind);
  await waitForRemoteIdle(page);
};

const setUpType = async (page: Page, wanted: string[]) => {
  const id = stamp();
  const keys = wanted.map((kind, i) => `${kind}${i}${id}`);
  for (let i = 0; i < wanted.length; i++) {
    if (wanted[i] !== 'Text') await setKind(page, keys[i], wanted[i]);
  }
  const typeName = `Touch${id}`;
  await createPage(page, typeName);
  await makeCurrentPageAType(page);
  for (const key of keys) await addTypeProperty(page, key);
  await createPage(page, `touch-${id}`);
  await page.locator('main .block-body').first().click();
  await runTypeCommand(page, typeName);
  await page.keyboard.type('Plan the trip');
  return keys;
};

const title = 'main .typed-block textarea.block-input-textarea:focus';
const slot = 'main .typed-rail input';

test.beforeEach(async ({ page, hasTouch }) => {
  test.skip(!hasTouch, 'the touch flow; a keyboard walks the slots with Tab');
  await bootWithFeatures(page, { properties: true });
});

test('committing each kind of slot opens the next one', async ({ page }) => {
  test.setTimeout(90_000);
  const keys = await setUpType(page, kinds);
  const rail = page.locator('main .typed-rail');
  const input = page.locator(slot);

  await rail.getByText(keys[0], { exact: true }).tap();
  await expect(input).toBeFocused();
  await input.fill('by train');
  await input.press('Enter');

  await expect(input).toHaveAttribute('inputmode', 'decimal');
  await expect(input).toBeFocused();
  await input.fill('3');
  await input.press('Enter');

  await expect(input).toHaveAttribute('type', 'date');
  await expect(input).toBeFocused();
  // Digit by digit: the year is one from its first digit on.
  await input.pressSequentially('03142027', { delay: 20 });

  await expect(input).toHaveAttribute('role', 'combobox');
  await expect(input).toBeFocused();
  await input.tap();
  const list = page.getByRole('listbox');
  await expect(list).toBeInViewport({ ratio: 1 });
  await page.getByRole('option', { name: 'E2E Test', exact: true }).tap();

  await expect(rail.getByText('E2E Test', { exact: true })).toBeVisible();
  await expect(input).toBeFocused();
  await input.fill(`Lisbon ${keys[0]}`);
  await input.press('Enter');

  await expect(rail.getByText(`Lisbon ${keys[0]}`, { exact: true })).toBeVisible();
  await expect(input).toBeFocused();
  await input.fill('Booked');
  await input.press('Enter');

  await expect(page.locator(title)).toHaveValue('Plan the trip');
  await expect(input).toHaveCount(0);
  for (const value of ['by train', '3', 'E2E Test', 'Booked']) {
    await expect(rail.getByText(value, { exact: true })).toBeVisible();
  }
  await expect(rail).toContainText('2027');
  expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBe(0);
});

test('Done ends creation with the remaining slots empty', async ({ page }) => {
  const keys = await setUpType(page, ['Text', 'Text']);
  const rail = page.locator('main .typed-rail');
  await rail.getByText(keys[0], { exact: true }).tap();
  await expect(page.locator(slot)).toBeFocused();
  await page.locator(slot).fill('half done');
  await rail.getByRole('button', { name: 'Done' }).tap();
  await expect(page.locator(title)).toHaveValue('Plan the trip');
  await expect(page.locator(slot)).toHaveCount(0);
  await expect(rail.getByText('half done', { exact: true })).toBeVisible();
  await expect(rail.getByRole('button', { name: 'Done' })).toHaveCount(0);
});

// Enter and the letter are sent in one browser task, so no frame passes
// between them.
const enterThen = (page: Page, letter: string) => page.evaluate((text) => {
  document.activeElement!.dispatchEvent(new KeyboardEvent('keydown',
    { key: 'Enter', keyCode: 13, bubbles: true, cancelable: true } as KeyboardEventInit));
  document.execCommand('insertText', false, text);
}, letter);

test('a letter typed right after Enter is in the next slot, and after the last one in the title', async ({ page }) => {
  test.setTimeout(60_000);
  const keys = await setUpType(page, ['Text', 'Choice', 'Text']);
  const rail = page.locator('main .typed-rail');
  const input = page.locator(slot);

  await rail.getByText(keys[0], { exact: true }).tap();
  await input.fill('by train');
  await enterThen(page, 'B');
  await expect(input).toHaveAttribute('role', 'combobox');
  await expect(input).toHaveValue('B');
  // A picker commits in a microtask, so here the letter is a key press of its
  // own, as it is from a keyboard.
  await page.keyboard.press('Enter');
  await page.keyboard.type('c');
  await expect(input).not.toHaveAttribute('role', 'combobox');
  await expect(input).toHaveValue('c');
  await enterThen(page, 'z');
  await expect(input).toHaveCount(0);
  await expect(page.locator(title)).toHaveValue(/z/);
  for (const value of ['by train', 'B', 'c']) {
    await expect(rail.getByText(value, { exact: true })).toBeVisible();
  }
});

test('Enter on a picker with nothing chosen moves on', async ({ page }) => {
  const keys = await setUpType(page, ['Choice', 'Text']);
  const input = page.locator(slot);
  await page.locator('main .typed-rail').getByText(keys[0], { exact: true }).tap();
  await expect(input).toHaveAttribute('role', 'combobox');
  await expect(input).toBeFocused();
  await input.press('Enter');
  await expect(input).not.toHaveAttribute('role', 'combobox');
  await expect(input).toBeFocused();
});

test('a choice that is there already is confirmed with Enter and with a tap', async ({ page }) => {
  const keys = await setUpType(page, ['Choice', 'Text']);
  const input = page.locator(slot);
  const rail = page.locator('main .typed-rail');
  await rail.getByText(keys[0], { exact: true }).tap();
  await expect(input).toHaveAttribute('role', 'combobox');
  await input.fill('B');
  await page.keyboard.press('Enter');
  await expect(input).not.toHaveAttribute('role', 'combobox');

  for (const confirm of [
    () => page.keyboard.press('Enter'),
    async () => {
      await input.tap();
      await page.getByRole('option', { name: 'B', exact: true }).tap();
    },
  ]) {
    await rail.getByText('B', { exact: true }).tap();
    await expect(input).toHaveAttribute('role', 'combobox');
    await expect(input).toBeFocused();
    await confirm();
    await expect(input).not.toHaveAttribute('role', 'combobox');
    await expect(input).toBeFocused();
    await expect(rail.getByText('B', { exact: true })).toBeVisible();
  }
});
