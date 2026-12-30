import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { createPage, deleteCurrentPage, bootWithFeatures, saveLastBlock, saveLastBlockAndEnter, waitForRemoteIdle, lastBlockSelector } from './utils';
import { addTypeProperty, createType, makeCurrentPageAType, runTypeCommand, showSidebar, stamp, openFilledPicker } from './types-utils';
import { closeLeftDrawer, openLeftSidebar } from './state-utils';

// User-defined types (docs/adr/0008-user-defined-types-and-one-query-block.md):
// a page marked as a type lists its properties, gets a /Name slash command,
// and every block of that type shows one live slot per type property.

test.beforeEach(async ({ page }) => {
  await bootWithFeatures(page, { properties: true, queries: true });
});

test('a page made a type gets a slash command, and its blocks show live slots', async ({ page }) => {
  const id = stamp();
  const typeName = `Book${id}`;
  const author = `Author${id}`;
  const year = `Year${id}`;

  await createPage(page, typeName);
  await makeCurrentPageAType(page);
  await addTypeProperty(page, author);

  const contentPage = `types-e2e-${id}`;
  await createPage(page, contentPage);
  await runTypeCommand(page, typeName);

  const rail = page.locator('main .typed-rail').first();
  await expect(rail).toBeVisible();
  await expect(rail.getByText(typeName, { exact: true })).toBeVisible();
  const authorSlot = rail.getByText(author, { exact: true });
  await expect(authorSlot).toBeVisible();

  // The block's own text is the title, typed straight into the block.
  await page.keyboard.type('The Dispossessed');
  await page.keyboard.press('Escape');

  // Filling a slot: click the empty pill, type, Enter.
  await authorSlot.click();
  const input = rail.locator('input');
  await expect(input).toBeFocused();
  await input.fill('Le Guin');
  await input.press('Enter');
  await expect(rail.getByText('Le Guin', { exact: true })).toBeVisible();
  await waitForRemoteIdle(page);

  // Live schema: a property added to the type shows up on the existing block.
  await rail.getByText(typeName, { exact: true }).click();
  await expect(page.locator('main .type-schema')).toBeVisible();
  await addTypeProperty(page, year);
  await createPage(page, contentPage);
  await expect(page.locator('main .typed-rail').first().getByText(year, { exact: true })).toBeVisible();
  await expect(page.locator('main .typed-rail').first().getByText('Le Guin', { exact: true })).toBeVisible();

  await deleteCurrentPage(page);
});

test('a picker that already has a value opens with every option, and typing replaces the value', async ({ page }) => {
  await createPage(page, `Picker${stamp()}`);
  await page.getByRole('button', { name: 'Properties', exact: true }).click();
  const picker = page.locator('main').getByLabel('Property kind');
  await expect(picker).toHaveValue('Text');

  await picker.click();
  const options = page.getByRole('option');
  await expect(options.filter({ hasText: /^Text$/ })).toBeVisible();
  await expect(options.filter({ hasText: /^Choice$/ })).toBeVisible();

  await expect.poll(() => picker.evaluate((el: HTMLInputElement) =>
    el.value.slice(el.selectionStart!, el.selectionEnd!))).toBe('Text');
  await page.keyboard.type('Cho');
  await expect(picker).toHaveValue('Cho');
  await expect(options).toHaveText(['Choice']);
  await options.first().click();
  await expect(picker).toHaveValue('Choice');
});

test('a choice property with a complete value gives the block a working checkbox', async ({ page }) => {
  const id = stamp();
  const typeName = `Chore${id}`;
  const state = `State${id}`;

  // The property page: kind Choice, two values, the second one complete.
  await createPage(page, state);
  await page.getByRole('button', { name: 'Properties', exact: true }).click();
  const kindPicker = page.locator('main').getByLabel('Property kind');
  await openFilledPicker(kindPicker, 'Text');
  await kindPicker.fill('Choice');
  await page.getByRole('option', { name: 'Choice', exact: true }).click();
  await expect(page.locator('main').getByText('Complete value', { exact: true })).toBeVisible();

  await createPage(page, typeName);
  await makeCurrentPageAType(page);
  await addTypeProperty(page, state);

  await createPage(page, `types-e2e-${id}`);
  await runTypeCommand(page, typeName);
  await page.keyboard.type('Water the plants');
  await page.keyboard.press('Escape');

  // Create both choice values from the slot editor.
  const rail = page.locator('main .typed-rail').first();
  await rail.getByText(state, { exact: true }).click();
  const input = rail.locator('input');
  await input.fill('Open');
  await input.press('Enter');
  await expect(rail.getByText('Open', { exact: true })).toBeVisible();
  await rail.getByText('Open', { exact: true }).click();
  await expect(rail.locator('input')).toBeFocused();
  await rail.locator('input').fill('Closed');
  await rail.locator('input').press('Enter');
  await expect(rail.getByText('Closed', { exact: true })).toBeVisible();
  await waitForRemoteIdle(page);

  // Mark "Closed" complete on the property page.
  await createPage(page, state);
  const completePicker = page.locator('main').getByLabel('Complete value');
  if (!(await completePicker.isVisible())) {
    await page.getByRole('button', { name: 'Properties', exact: true }).click();
  }
  await page.locator('main').getByLabel('Complete value').click();
  await page.locator('main').getByLabel('Complete value').fill('Closed');
  await page.getByRole('option', { name: 'Closed', exact: true }).click();
  await waitForRemoteIdle(page);

  await createPage(page, `types-e2e-${id}`);
  const checkbox = page.locator('main .typed-block').first().getByRole('button', { name: /^Mark not complete/ });
  await expect(checkbox).toBeVisible();
  await checkbox.click();
  await expect(page.locator('main .typed-rail').first().getByText('Open', { exact: true })).toBeVisible();
  await page.locator('main .typed-block').first().getByRole('button', { name: /^Mark complete/ }).click();
  await expect(page.locator('main .typed-rail').first().getByText('Closed', { exact: true })).toBeVisible();

  await deleteCurrentPage(page);
});

test('a block with properties can be made into a type, and becomes its first instance', async ({ page }) => {
  const id = stamp();
  const typeName = `Novel${id}`;
  const writer = `Writer${id}`;

  await createPage(page, `types-e2e-${id}`);
  await saveLastBlock(page, 'Dune');
  // Give Dune a Writer property from the keyboard: a child block that `::`
  // turns into a property of its parent.
  const editor = page.locator('main textarea.block-input-textarea:focus');
  await page.locator(lastBlockSelector).click();
  await page.keyboard.press('End');
  await page.keyboard.press('Enter');
  await expect(editor).toHaveValue('');
  await waitForRemoteIdle(page);
  await page.keyboard.press('Tab');
  await expect(page.locator('main .block-container .block-container textarea.block-input-textarea:focus')).toHaveValue('');
  await page.keyboard.type(`::${writer}`);
  await page.keyboard.press('Enter');
  await page.keyboard.type('Herbert');
  await expect(page.getByRole('button', { name: 'Property name' }).filter({ hasText: writer })).toBeVisible();
  await page.keyboard.press('Escape');
  await waitForRemoteIdle(page);

  // Dune is the page's first block; its bullet opens the block menu.
  await page.locator('main').getByRole('button', { name: 'Block anchor' }).first().click();
  await page.getByRole('menuitem', { name: 'Make a type from these properties' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Type name').fill(typeName);
  await dialog.getByRole('button', { name: 'Make type' }).click();

  const rail = page.locator('main .typed-rail').first();
  await expect(rail.getByText(typeName, { exact: true })).toBeVisible();
  await expect(rail.getByText('Herbert', { exact: true })).toBeVisible();
  // The value lives in the rail now, not also as a child property block.
  await expect(page.locator('main').getByRole('button', { name: 'Property name' }).filter({ hasText: writer })).toHaveCount(0);
  await waitForRemoteIdle(page);

  // And the new type is a slash command.
  await deleteCurrentPage(page);
  await createPage(page, `types-e2e-slash-${id}`);
  await runTypeCommand(page, typeName);
  await expect(page.locator('main .typed-rail').first().getByText(writer, { exact: true })).toBeVisible();
  await deleteCurrentPage(page);
});

const setUpTwoPropertyType = async (page: Page, id: string) => {
  const typeName = `Trip${id}`;
  const where = `Where${id}`;
  const who = `Who${id}`;
  await createPage(page, typeName);
  await makeCurrentPageAType(page);
  await addTypeProperty(page, where);
  await addTypeProperty(page, who);
  await createPage(page, `types-e2e-${id}`);
  return { typeName, where, who };
};

test('creating a typed block tabs through its slots, and Enter finishes', async ({ page }) => {
  const id = stamp();
  const { typeName } = await setUpTwoPropertyType(page, id);
  await runTypeCommand(page, typeName);

  await page.keyboard.type('Summer trip');
  await page.keyboard.press('Tab');
  const rail = page.locator('main .typed-rail').first();
  const slotInput = rail.locator('input');
  await expect(slotInput).toBeFocused();
  await page.keyboard.type('Lisbon');
  await page.keyboard.press('Tab');
  await expect(slotInput).toBeFocused();
  await page.keyboard.type('Ada');
  await page.keyboard.press('Enter');

  await expect(rail.getByText('Lisbon', { exact: true })).toBeVisible();
  await expect(rail.getByText('Ada', { exact: true })).toBeVisible();
  await expect(rail.locator('input')).toHaveCount(0);
  // Finishing puts the cursor back in the title, with its text kept.
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue('Summer trip');
  await waitForRemoteIdle(page);

  // Enter at the end of a typed block's title makes a sibling, not a child.
  await page.keyboard.press('End');
  await page.keyboard.press('Enter');
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue('');
  await page.keyboard.type('next block');
  await page.keyboard.press('Escape');
  // A child would render inside the typed block's own container.
  const typedContainer = page.locator('main .block-container').filter({ has: page.locator('.typed-block') }).last();
  await expect(page.locator('main span.block').filter({ hasText: /^next block$/ })).toBeVisible();
  await expect(typedContainer).not.toContainText('next block');

  await deleteCurrentPage(page);
});

test('a title typed right after the slash command is not overwritten by the replaced editor', async ({ page }) => {
  // The editor the slash command was typed in is replaced by the typed
  // block's own, and used to leave a 2s autosave behind that then wrote its
  // empty draft over the new title. The fake clock moves time so that the old
  // editor's timer comes due while the new one's (which would hide the
  // damage by saving the title again) has not.
  await page.clock.install();
  const id = stamp();
  const { typeName } = await setUpTwoPropertyType(page, id);
  await runTypeCommand(page, typeName);
  await page.clock.fastForward(1_000);

  await page.keyboard.type('Autumn trip');
  await page.keyboard.press('Tab');
  const rail = page.locator('main .typed-rail').first();
  await expect(rail.locator('input')).toBeFocused();
  await waitForRemoteIdle(page);
  await page.clock.fastForward(1_200);
  await page.keyboard.type('Porto');
  await page.keyboard.press('Tab');
  await page.keyboard.type('Grace');
  await page.keyboard.press('Enter');

  await expect(rail.getByText('Porto', { exact: true })).toBeVisible();
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue('Autumn trip');

  await deleteCurrentPage(page);
});

test('Shift+Tab from the first slot returns to the title; Escape ends creation', async ({ page }) => {
  const id = stamp();
  const { typeName } = await setUpTwoPropertyType(page, id);
  await runTypeCommand(page, typeName);

  await page.keyboard.type('Weekend');
  await page.keyboard.press('Tab');
  const rail = page.locator('main .typed-rail').first();
  await expect(rail.locator('input')).toBeFocused();
  await page.keyboard.press('Shift+Tab');
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue('Weekend');

  // Escape leaves the slots empty and ends creation: Tab no longer enters a slot.
  await page.keyboard.press('Escape');
  await expect(rail.locator('input')).toHaveCount(0);
  await waitForRemoteIdle(page);

  await deleteCurrentPage(page);
});

test('Backspace on an empty typed title deletes the block', async ({ page }) => {
  const id = stamp();
  const { typeName } = await setUpTwoPropertyType(page, id);
  await saveLastBlockAndEnter(page, 'keep me');
  await page.keyboard.type('/' + typeName);
  await expect(page.getByText('Your types', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: typeName, exact: true }).click();
  await expect(page.locator('main .typed-rail')).toHaveCount(1);
  await page.keyboard.press('Backspace');
  await expect(page.locator('main .typed-rail')).toHaveCount(0);
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue('keep me');

  await deleteCurrentPage(page);
});

const newTypedBlockAfterCurrent = async (page: Page, typeName: string, title: string, value: string) => {
  await page.keyboard.press('End');
  await page.keyboard.press('Enter');
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue('');
  await page.keyboard.type('/' + typeName);
  await page.getByRole('button', { name: typeName, exact: true }).click();
  await page.keyboard.type(title);
  await page.keyboard.press('Tab');
  await expect(page.locator('main .typed-rail input')).toBeFocused();
  await page.keyboard.type(value);
  await page.keyboard.press('Enter');
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue(title);
};

// Choosing the type and pressing Tab happen in one browser task here, so no
// frame passes between them.
test('Tab right after choosing a type opens the first slot and stays there', async ({ page }) => {
  const id = stamp();
  const typeName = `Instant${id}`;
  await createType(page, typeName, [`Where${id}`]);
  await createPage(page, `types-e2e-${id}`);

  await page.locator('main textarea.block-input-textarea:visible').last().click();
  await page.locator('main textarea.block-input-textarea:focus').pressSequentially('/' + typeName);
  const choice = page.getByRole('button', { name: typeName, exact: true });
  await expect(choice).toBeVisible();
  const titleHasFocus = await choice.evaluate((button: HTMLElement) => {
    button.click();
    const title = document.activeElement!;
    title.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', keyCode: 9, bubbles: true, cancelable: true } as KeyboardEventInit));
    return title.matches('.typed-block textarea');
  });
  expect(titleHasFocus).toBe(true);

  const slot = page.locator('main .typed-rail input');
  await expect(slot).toBeFocused();
  // Longer than any wait for a field to appear, so a late focus change shows.
  await page.waitForTimeout(500);
  await expect(slot).toBeFocused();
  await deleteCurrentPage(page);
});

// Regression: finishing a typed block replaced its title field, and a key
// pressed at that moment went to the old one.
test('Enter twice in a row finishes a typed block and starts the next one', async ({ page }) => {
  const id = stamp();
  const typeName = `Quick${id}`;
  await createPage(page, typeName);
  await makeCurrentPageAType(page);
  await addTypeProperty(page, `Where${id}`);
  await createPage(page, `types-e2e-${id}`);

  await runTypeCommand(page, typeName);
  await page.keyboard.type('Errand A');
  await page.keyboard.press('Tab');
  await expect(page.locator('main .typed-rail input')).toBeFocused();
  await page.keyboard.type('home');
  await page.keyboard.press('Enter');
  // The time between two presses of someone who types very quickly.
  await page.waitForTimeout(60);
  await page.keyboard.press('Enter');

  const editor = page.locator('main textarea.block-input-textarea:focus');
  await expect(editor).toHaveValue('');
  await page.keyboard.type('next block');
  await expect(editor).toHaveValue('next block');
  await expect(page.locator('main .typed-block').first()).toContainText('Errand A');
  await deleteCurrentPage(page);
});

test('a query filters by a condition, lists results, and can be pinned to the sidebar', async ({ page }) => {
  const id = stamp();
  const typeName = `Errand${id}`;
  const place = `Place${id}`;
  await createPage(page, typeName);
  await makeCurrentPageAType(page);
  await addTypeProperty(page, place);
  await createPage(page, `types-e2e-${id}`);

  await runTypeCommand(page, typeName);
  await page.keyboard.type('Errand A');
  await page.keyboard.press('Tab');
  await expect(page.locator('main .typed-rail input')).toBeFocused();
  await page.keyboard.type('home');
  await page.keyboard.press('Enter');
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue('Errand A');
  await newTypedBlockAfterCurrent(page, typeName, 'Errand B', 'office');
  await waitForRemoteIdle(page);

  // A query block after them, selecting the type.
  await page.keyboard.press('End');
  await page.keyboard.press('Enter');
  await expect(page.locator('main textarea.block-input-textarea:focus')).toHaveValue('');
  await page.keyboard.type('/query');
  await page.getByRole('button', { name: 'Query', exact: true }).click();
  const entityType = page.locator('[id^="query-config-entity-type-"]').locator('input');
  await entityType.click();
  await entityType.fill(typeName);
  await page.getByRole('option', { name: typeName, exact: true }).click();
  const results = page.locator('main .board-el');
  await expect(results.getByText('Errand A', { exact: true })).toBeVisible();
  await expect(results.getByText('Errand B', { exact: true })).toBeVisible();

  // where Place contains "off"
  await page.getByRole('button', { name: '+ Add condition' }).click();
  const condition = page.locator('main .query-condition').first();
  const propPicker = condition.getByPlaceholder('Property', { exact: true });
  await propPicker.click();
  await propPicker.fill(place);
  await page.getByRole('option', { name: place, exact: true }).click();
  const operand = condition.getByPlaceholder('text');
  await operand.fill('off');
  await operand.press('Enter');
  await expect(results.getByText('Errand B', { exact: true })).toBeVisible();
  await expect(results.getByText('Errand A', { exact: true })).toHaveCount(0);

  // List layout.
  const layout = page.locator('[id^="query-config-layout-"]').locator('input');
  await openFilledPicker(layout, 'table');
  await layout.fill('list');
  await page.getByRole('option', { name: 'list', exact: true }).click();
  await expect(page.locator('main .query-list .query-list-row')).toHaveCount(1);
  await waitForRemoteIdle(page);

  // Pin it: its section in the sidebar shows the same single result.
  await page.locator('main').getByRole('button', { name: 'Block anchor' }).nth(2).click();
  await page.getByRole('menuitem', { name: 'Pin to sidebar' }).click();
  const pinned = page.locator('.pinned-query').filter({ hasText: `types-e2e-${id}` });
  await showSidebar(page);
  await expect(pinned).toBeVisible();
  await expect(pinned.locator('.pinned-query-count')).toHaveText('1');
  await expect(pinned.locator('.pinned-query-row').getByText('Errand B', { exact: true })).toBeVisible();

  await closeLeftDrawer(page);
  await deleteCurrentPage(page);
  // Look in the sidebar itself: a closed drawer would pass trivially.
  await openLeftSidebar(page);
  await expect(page.locator('.pinned-query').filter({ hasText: `types-e2e-${id}` })).toHaveCount(0);
});

test('a new graph starts with a Task type and a pinned My tasks query that tracks it', async ({ page }) => {
  const id = stamp();
  const myTasks = page.locator('.pinned-query').filter({ hasText: 'My tasks' });
  await showSidebar(page);
  await expect(myTasks).toBeVisible();

  await createPage(page, `types-e2e-${id}`);
  await runTypeCommand(page, 'Task');
  const title = `water the plants ${id}`;
  await page.keyboard.type(title);
  // Status is skipped when creating, so the first slot is Assignee.
  await page.keyboard.press('Tab');
  const assignee = page.locator('main .typed-rail input');
  await expect(assignee).toBeFocused();
  await assignee.fill('');
  await assignee.pressSequentially('E2E Test', { delay: 5 });
  await page.getByRole('option', { name: 'E2E Test', exact: true }).click();
  // Escape leaves the remaining slots empty.
  await page.keyboard.press('Escape');
  await waitForRemoteIdle(page);

  // Assigned to me and not complete: it's in My tasks.
  await showSidebar(page);
  const row = myTasks.locator('.pinned-query-row').filter({ hasText: title });
  await expect(row).toBeVisible();

  // Checking it off completes it, so it leaves the list.
  await row.getByRole('button', { name: /^Mark complete/ }).click();
  await expect(row).toHaveCount(0);
  await expect(page.locator('main .typed-rail').first().getByText('Done', { exact: true })).toBeVisible();

  await closeLeftDrawer(page);
  await deleteCurrentPage(page);
});
// How far things in the last typed block are from where they belong: the middle
// of the first line of its text, or the start of the type's name.
const strays = (page: Page) => page.locator('main .typed-block').last().evaluate(block => {
  const box = (el: Element) => el.getBoundingClientRect();
  const middle = (el: Element) => box(el).top + box(el).height / 2;
  const words = (el: Element) => {
    const range = document.createRange();
    range.selectNodeContents(el);
    return range.getBoundingClientRect();
  };
  const text = block.querySelector('textarea')!;
  const style = getComputedStyle(text);
  const line = box(text).top + parseFloat(style.paddingTop) + parseFloat(style.lineHeight) / 2;
  const chips = [...block.querySelectorAll('.typed-rail .chakra-badge, .typed-rail button')];
  const start = words(chips[0]).left;
  const edge = box(block).left;
  // On a narrow screen no other chip fits beside the name.
  const beside = chips.slice(1).find(c => box(c).top < box(chips[0]).bottom);
  return {
    checkbox: middle(block.querySelector('[data-task-status-indicator]')!) - line,
    menuArrow: middle(block.querySelector('[aria-label="Edit status"] svg')!) - line,
    bullet: middle(block.closest('.block-container')!.querySelector('.anchor [data-bullet]')!) - line,
    checkboxStart: box(block.querySelector('[data-task-status-indicator]')!).left - start,
    firstOfEachRow: Math.max(...chips.filter(c => box(c).left - edge < 5).map(c => Math.abs(words(c).left - start))),
    besideTheName: beside ? words(chips[0]).top - words(beside).top : 0,
  };
});

for (const width of [undefined, 330, 300, 270]) {
  test(`a task is level with its bullet and starts where its chips do, ${width ?? 'usual'} width`, async ({ page }) => {
    await createPage(page, `Line${stamp()}`);
    await runTypeCommand(page, 'Task');
    await page.keyboard.type('Pack');
    await expect(page.locator('main .typed-rail')).toContainText('Task');
    // It comes with the page that says what a status is.
    await expect(page.locator('main [data-task-status-indicator]').first()).toBeVisible();
    if (width) await page.setViewportSize({ width, height: 800 });
    // The slots move in.
    await expect.poll(async () => Object.entries(await strays(page)).filter(([, by]) => Math.abs(by) >= 1)).toEqual([]);
  });
}
