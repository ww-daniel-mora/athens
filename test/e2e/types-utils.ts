import { expect, Locator, Page } from '@playwright/test';
import { createPage, waitForRemoteIdle, menuButtonLocator } from './utils';

// Shared helpers for user-defined types (ADR-0008), used by types.spec.ts
// and queries.spec.ts.

export const stamp = () => Date.now().toString(36);

export const makeCurrentPageAType = async (page: Page) => {
  await page.getByRole('button', { name: 'Page menu' }).first().click();
  await page.getByRole('menuitem', { name: 'Make this page a type' }).click();
  await expect(page.locator('main .type-schema')).toBeVisible();
};

export const addTypeProperty = async (page: Page, key: string) => {
  const picker = page.locator('main .type-schema').getByPlaceholder('Property', { exact: true });
  await picker.click();
  await picker.fill(key);
  await picker.press('Enter');
  await expect(page.locator('main .type-schema .type-property-row').filter({ hasText: key })).toBeVisible();
  await waitForRemoteIdle(page);
};

// A type page `typeName` with the given text properties.
export const createType = async (page: Page, typeName: string, keys: string[]) => {
  await createPage(page, typeName);
  await makeCurrentPageAType(page);
  for (const key of keys) {
    await addTypeProperty(page, key);
  }
};

// Runs /typeName in the focused (or last visible) block.
export const runTypeCommand = async (page: Page, typeName: string) => {
  const focused = page.locator('main textarea.block-input-textarea:focus');
  if (await focused.count() === 0) {
    await page.locator('main textarea.block-input-textarea:visible').last().click();
  }
  await page.locator('main textarea.block-input-textarea:focus').pressSequentially('/' + typeName);
  await expect(page.getByText('Your types', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: typeName, exact: true }).click();
};

// Creates a block of a one-property type: title, Tab, value, Enter - then a
// fresh empty sibling after it, focused, ready for the next block.
export const createTypedBlock = async (page: Page, typeName: string, title: string, value: string) => {
  await runTypeCommand(page, typeName);
  await page.keyboard.type(title);
  await page.keyboard.press('Tab');
  await expect(page.locator('main .typed-rail input')).toBeFocused();
  await page.keyboard.type(value);
  await page.keyboard.press('Enter');
  const focused = page.locator('main textarea.block-input-textarea:focus');
  await expect(focused).toHaveValue(title);
  // Not the End key: that goes to the end of the visual line, and a phone
  // wraps titles that fit on one line elsewhere.
  await focused.evaluate((el: HTMLTextAreaElement) => el.setSelectionRange(el.value.length, el.value.length));
  await page.keyboard.press('Enter');
  await expect(focused).toHaveValue('');
  await waitForRemoteIdle(page);
};

// Opens a picker that already has a value, ready to be typed over. The value
// can arrive after the field renders, and the picker highlights it a frame
// after opening. Both move the caret to the end, so text typed before then is
// appended to the current value ("TextChoice", "tablelist").
export const openFilledPicker = async (picker: Locator, current: string) => {
  await expect(picker).toHaveValue(current);
  await picker.click();
  await expect(picker).toHaveAttribute('aria-activedescendant', /option:/);
};

// Sets property page `key`'s kind from its Properties panel, e.g. 'Person'.
export const setPropertyKind = async (page: Page, key: string, kindLabel: string) => {
  await createPage(page, key);
  await page.getByRole('button', { name: 'Properties', exact: true }).click();
  const kindPicker = page.locator('main').getByLabel('Property kind');
  await openFilledPicker(kindPicker, 'Text');
  await kindPicker.fill(kindLabel);
  await page.getByRole('option', { name: kindLabel, exact: true }).click();
  await expect(kindPicker).toHaveValue(kindLabel);
  await waitForRemoteIdle(page);
};

// On a narrow viewport the left sidebar is a closed drawer; open it so
// pinned queries are on screen.
export const showSidebar = async (page: Page) => {
  const toggle = page.locator(menuButtonLocator);
  if (await page.locator('.pinned-query').first().isVisible()) return;
  if (await toggle.isVisible()) await toggle.click();
};
