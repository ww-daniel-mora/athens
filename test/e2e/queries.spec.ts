import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { createPage, deleteCurrentPage, bootWithFeatures, waitForRemoteIdle } from './utils';
import { createType, createTypedBlock, runTypeCommand, stamp } from './types-utils';
import { expectNoSidewaysScroll, openLeftSidebar } from './state-utils';

// The query block (/query, athens.types.query.handlers/convert-block-to-query!).
// Nothing is hardcoded to one entity type: the entity-type picker is
// populated from whatever :entity/type values exist in the graph, and the
// group-by/column list is computed from whatever properties the live result
// set has (athens.types.query.view). See
// docs/adr/0008-user-defined-types-and-one-query-block.md.

test.beforeEach(async ({ page }) => {
  // Everything else is explicitly off: this suite inherited whatever the
  // previous spec left enabled, and :comments in particular took it from 1
  // failure to 6.
  await bootWithFeatures(page, { queries: true, properties: true });
});

test.afterEach(async ({ page }, testInfo) => {
  // A skipped test made no page of its own; "the current page" would be
  // today's note.
  if (testInfo.expectedStatus === 'skipped') return;
  await deleteCurrentPage(page);
});

// Every test that needs entities makes its own one-property type, so the
// query has real, distinct values to discover: blocks of type Item<id>,
// each with a Stage<id> text property.
const setUpType = async (page: Page) => {
  const id = stamp();
  const typeName = `Item${id}`;
  const stage = `Stage${id}`;
  await createType(page, typeName, [stage]);
  await createPage(page, 'queries-e2e-' + id);
  return { typeName, stage, entityType: `[[${typeName}]]` };
};

const openQueryCreation = async (page: Page) => {
  // Click explicitly rather than trusting whatever focus state a prior
  // action left behind - ambient :focus can be lost to an unrelated
  // transient blur/refocus in between, whereas a fresh click on the
  // actual target element is unambiguous.
  const target = page.locator('main textarea.block-input-textarea:visible').last();
  await target.click();
  await target.pressSequentially('/query');
  await page.getByText('Query', { exact: true }).last().waitFor();
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
};

// options-el is a mad-libs Sentence of FieldSlot-wrapped EnumPicker
// comboboxes (athens.madlibs.stepper/FieldSlot/Sentence). Each blank is
// located via the wrapping FieldSlot's id prefix
// (athens.types.query.view/config-step-wrapper-id: "query-config-
// <step>-<uid>").
const entityTypeInput = (page: Page) => page.locator('[id^="query-config-entity-type-"]').locator('input');
const layoutInput = (page: Page) => page.locator('[id^="query-config-layout-"]').locator('input');
const sortByInput = (page: Page) => page.locator('[id^="query-config-sort-by-"]').locator('input');
const sortDirectionInput = (page: Page) => page.locator('[id^="query-config-sort-direction-"]').locator('input');
const groupByInput = (page: Page) => page.locator('[id^="query-config-group-by-"]').locator('input');

// Clicking a EnumPicker (openOnClick: true) opens the dropdown, but
// EnumPicker.tsx's own filteredOptions still narrows by whatever the
// field's *current* value is (confirmed live: clicking Layout, already
// showing "table", only listed "table" - "board" was filtered out since
// it doesn't contain "table" as a substring). Clearing the field first and
// typing the target option's own text is what a real user would do to
// change an already-set field to something else entirely, and guarantees
// a match since an option's text always contains itself. Ark UI/Zag
// renders each choice with role="option" (confirmed against
// @zag-js/combobox's own connect.mjs), not "menuitemradio" like the old
// QueryRadioMenu this replaces. Retries the open+select cycle for the same
// reason board's old selectMenuOption did - opening a dropdown
// intermittently doesn't register on the first click (confirmed live via
// repeated reruns, unrelated to Board's own logic).
const selectComboboxOption = async (page: Page, input: (page: Page) => ReturnType<Page['locator']>, optionName: string) => {
  for (let attempt = 0; attempt < 5; attempt++) {
    const field = input(page);
    await field.click();
    await field.fill('');
    await field.pressSequentially(optionName, { delay: 5 });
    const option = page.getByRole('option', { name: optionName, exact: true });
    const appeared = await option.waitFor({ timeout: 5000 }).then(() => true).catch(() => false);
    if (appeared) {
      await option.click();
      return;
    }
    await page.keyboard.press('Escape');
  }
  throw new Error(`combobox option "${optionName}" never appeared after retries`);
};

// stepper.cljs's keyboard-driver only intercepts Backspace once the
// currently-focused field's own displayed text is already empty - a
// committed value backspaces character by character first, like
// ordinary text editing. Deletes `target`'s own displayed text down to
// blank (native, local-only - `target` must already be focused); the
// caller sends the one further Backspace that actually triggers the
// clear/walk-back itself, then asserts the result via Playwright's own
// retrying `expect` (the graph mutation that clear triggers is async, so
// a hand-rolled single-shot check here isn't a reliable enough signal
// that it's actually settled - confirmed live, it wasn't).
const deleteDisplayedText = async (page: Page, target: (page: Page) => ReturnType<Page['locator']>) => {
  while ((await target(page).inputValue()) !== '') {
    await page.keyboard.press('Backspace');
  }
};

test('/query creates a real query block, not a blank/broken one', async ({ page }) => {
  await createPage(page, 'queries-e2e-' + stamp());
  await openQueryCreation(page);

  // options-el's Entity Type and Layout blanks are the reliable "a real
  // board block exists here" signal - they always render, regardless of
  // whether an entity type has been picked yet.
  await expect(entityTypeInput(page)).toBeVisible();
  await expect(layoutInput(page)).toBeVisible();
  await expect(page.locator('main').getByText('Pick an entity type above to get started.')).toBeVisible();
});

test('the entity-type picker lists the types that blocks have, not every type there is', async ({ page }) => {
  const { typeName, entityType } = await setUpType(page);
  const option = page.getByRole('option', { name: entityType, exact: true });

  // One listed type, so that a list still empty cannot pass for one without it.
  const other = await setUpType(page);
  await createTypedBlock(page, other.typeName, 'an item to list', 'alpha');
  await openQueryCreation(page);
  await entityTypeInput(page).click();
  await expect(page.getByRole('option', { name: other.entityType, exact: true })).toBeVisible();
  await expect(option).toHaveCount(0);

  await createPage(page, 'queries-e2e-' + stamp());
  await createTypedBlock(page, typeName, 'an item to discover', 'alpha');
  await openQueryCreation(page);
  await entityTypeInput(page).click();
  await expect(option).toBeVisible();
});

test('picking a real entity type and board layout renders real per-property columns, not the empty-state prompt', async ({ page }) => {
  test.setTimeout(60000);
  const { typeName, stage, entityType } = await setUpType(page);
  await createTypedBlock(page, typeName, 'an item with a stage', 'alpha');
  await openQueryCreation(page);

  await selectComboboxOption(page, entityTypeInput, entityType);
  await expect(page.locator('main').getByText('Pick an entity type above to get started.')).toHaveCount(0);

  // The item's Stage value makes Stage one of the properties the group-by
  // picker discovers from the live result set.
  await selectComboboxOption(page, groupByInput, stage);

  await selectComboboxOption(page, layoutInput, 'board');

  await expect(page.locator('main').getByText('No properties to group or list by yet.')).toHaveCount(0);
  await expect(page.locator('main .board-el')).toBeVisible();
});

test('a board card opens in the right sidebar from its context menu', async ({ page }) => {
  test.setTimeout(60000);
  const { typeName, stage, entityType } = await setUpType(page);
  await createTypedBlock(page, typeName, 'a card with a menu', 'alpha');
  await openQueryCreation(page);
  await selectComboboxOption(page, entityTypeInput, entityType);
  await selectComboboxOption(page, groupByInput, stage);
  await selectComboboxOption(page, layoutInput, 'board');

  await page.locator('main .board-el').getByText('a card with a menu').click({ button: 'right' });
  await page.getByRole('menuitem', { name: 'Open in right sidebar' }).click();
  const sidebar = page.locator('#right-sidebar');
  await expect(sidebar.getByText('a card with a menu').first()).toBeVisible();

  // The account all tests share remembers the item and the open sidebar.
  await sidebar.getByRole('button', { name: 'Remove from sidebar' }).click();
  await expect(sidebar.getByText('a card with a menu')).toHaveCount(0);
  await waitForRemoteIdle(page);
  // With nothing left in it, the desktop sidebar has closed by itself.
  const close = sidebar.getByRole('button', { name: 'Close right sidebar' });
  if (await close.isVisible()) await close.click();
  await expect(sidebar).toHaveCount(0);
});

test('the None column does not appear when every entity already has the group-by property set', async ({ page }) => {
  // board-columns used to conj a {:id "col-none" :value nil} column
  // unconditionally, so it showed up (empty, count 0) even when nothing
  // in the result set actually lacked the property - a single item with a
  // Stage, grouped by Stage, is exactly this case: nothing is missing the
  // property, so no None column should render at all.
  const { typeName, stage, entityType } = await setUpType(page);
  await createTypedBlock(page, typeName, 'an item that has a stage', 'alpha');
  await openQueryCreation(page);

  await selectComboboxOption(page, entityTypeInput, entityType);
  await selectComboboxOption(page, groupByInput, stage);
  await selectComboboxOption(page, layoutInput, 'board');

  await expect(page.locator('main .board-el')).toBeVisible();
  await expect(page.locator('main .board-el').getByRole('heading', { name: 'None', exact: true })).toHaveCount(0);
});

test('the config sentence tabs forward and Shift+Tab reverses the path, same as the mad-libs framework it shares with typed blocks', async ({ page, hasTouch }) => {
  await createPage(page, 'queries-e2e-' + stamp());
  await openQueryCreation(page);

  // On a coarse pointer the sentence does not take over Tab (ADR 0028 rule
  // 2): every blank is mounted, and the touch path is to tap the one you want,
  // in any order. Picking a value by touch is ticket M2-6: the list is filtered
  // by what the blank already says.
  if (hasTouch) {
    await waitForRemoteIdle(page);
    for (const input of [layoutInput, entityTypeInput, sortByInput, sortDirectionInput, groupByInput, layoutInput]) {
      await input(page).tap();
      await expect(input(page)).toHaveAttribute('aria-expanded', 'true');
      // An open list can cover the next blank; a tap outside (on the
      // sentence's first word) closes it.
      await page.locator('main').getByText('Show', { exact: true }).tap();
      await expect(input(page)).toHaveAttribute('aria-expanded', 'false');
    }
    return;
  }

  // A plain click (not a Tab) is how focus first lands anywhere in the
  // sentence; the next Tab goes on from there.
  await entityTypeInput(page).click();
  await expect(entityTypeInput(page)).toHaveAttribute('aria-expanded', 'true');
  // The combobox focuses its input once more in the frame after it opens. No
  // person presses Tab that soon.
  await page.evaluate(() => new Promise(done => requestAnimationFrame(() => requestAnimationFrame(done))));

  await page.keyboard.press('Tab');
  await expect(layoutInput(page)).toBeFocused();

  await page.keyboard.press('Tab');
  await expect(sortByInput(page)).toBeFocused();

  await page.keyboard.press('Shift+Tab');
  await expect(layoutInput(page)).toBeFocused();

  // Keys pressed without waiting for each other, as when typing quickly.
  for (let i = 0; i < 3; i++) await page.keyboard.press('Tab');
  await expect(groupByInput(page)).toBeFocused();

  // The keyboard is not trapped: Tab leaves the sentence at its end.
  await page.keyboard.press('Tab');
  await expect(groupByInput(page)).not.toBeFocused();
});

// Kanban columns are user-reorderable (drag a column's header) and the
// order is durable - persisted to the graph via
// athens.types.query.handlers/update-query-column-order!, not just
// client-side render state (athens.types.query.view/board-columns takes a
// custom-order argument read back from a "athens/query/column-order"
// property's own children). Proving this needs real, distinct values of
// the group-by property: three items with three different stages.
const boardColumnHeadings = (page: Page) => page.locator('main .board-el').getByRole('heading');

test('dragging a column header reorders columns, and the order survives a reload', async ({ page }) => {
  test.setTimeout(90000);
  await dragColumnHeaderTest(page);
});


const dragColumnHeaderTest = async (page: Page) => {
  const { typeName, stage, entityType } = await setUpType(page);
  await createTypedBlock(page, typeName, 'reorder item alpha', 'alpha');
  await createTypedBlock(page, typeName, 'reorder item beta', 'beta');
  await createTypedBlock(page, typeName, 'reorder item gamma', 'gamma');

  await openQueryCreation(page);
  await selectComboboxOption(page, entityTypeInput, entityType);
  await selectComboboxOption(page, groupByInput, stage);
  await selectComboboxOption(page, layoutInput, 'board');
  await page.locator('main .board-el').waitFor();

  const headings = boardColumnHeadings(page);
  // Heading index 0 is "All" (the swimlane name, not a draggable column)
  // - real columns start at index 1. All + 3 real columns; no trailing
  // None since every item here has a Stage (board-columns only adds a
  // None column when something actually lacks the group-by property).
  await expect(headings).toHaveCount(4);
  const before = await headings.allTextContents();

  // Onto the neighbouring column. A phone shows only part of it, and a pointer
  // cannot be released outside the screen (Firefox leaves the drag hanging).
  await headings.nth(1).evaluate(el => el.scrollIntoView({ block: 'center' }));
  const firstColumn = await headings.nth(1).boundingBox();
  const secondColumn = await headings.nth(2).boundingBox();
  expect(firstColumn).toBeTruthy();
  expect(secondColumn).toBeTruthy();

  await page.mouse.move(firstColumn!.x + firstColumn!.width / 2, firstColumn!.y + firstColumn!.height / 2);
  await page.mouse.down();
  // Exceed dnd-kit PointerSensor's activationConstraint distance (8px)
  // with intermediate steps so the drag actually activates rather than
  // registering as a click (see DndContext.tsx's own comment on why that
  // constraint exists at all).
  await page.mouse.move(firstColumn!.x + firstColumn!.width / 2 + 20, firstColumn!.y + firstColumn!.height / 2, { steps: 5 });
  const dropX = Math.min(secondColumn!.x + secondColumn!.width / 2, page.viewportSize()!.width - 8);
  await page.mouse.move(dropX, secondColumn!.y + secondColumn!.height / 2, { steps: 15 });
  await page.waitForTimeout(100);
  await page.mouse.up();

  // No drag preview (a second copy of a heading) left behind.
  await expect(headings).toHaveCount(4);
  await expect(async () => {
    const after = await headings.allTextContents();
    expect(after).not.toEqual(before);
  }).toPass({ timeout: 5000 });
  const afterDrag = await headings.allTextContents();
  const pageTitle = await page.locator('h1.page-title .block').first().textContent();

  await page.reload();
  // A hard reload's WS reconnect + DataScript rehydration can briefly
  // race the router into a transient 404 before the real page resolves -
  // a pre-existing characteristic of this app's title-based routing,
  // unrelated to the query block's own persistence. Fall back to opening
  // the page by name rather than assuming a fixed delay is always enough.
  const pageResolved = await page.locator('main .board-el')
    .waitFor({ timeout: 15000 }).then(() => true).catch(() => false);
  if (!pageResolved && pageTitle) {
    await createPage(page, pageTitle.trim());
    await page.locator('main .board-el').waitFor({ timeout: 15000 });
  }

  const afterReload = await boardColumnHeadings(page).allTextContents();
  expect(afterReload).toEqual(afterDrag);
};

// There's no "Delete" item anywhere in the app's block context menu
// (generic, not Board-specific), and Board's config sentence renders no
// <textarea> at all, so the ordinary backspace-when-empty-deletes-the-
// block path never attaches - Board had no discoverable way to delete
// itself. Fixed by generalizing the "Backspace on an empty thing
// deletes/merges it" idiom (already true for ordinary blocks) into the
// shared madlibs framework itself (athens.madlibs.stepper's
// :on-backspace-try-clear/:on-backspace-exhausted).
//
// layout/sort-by/sort-direction get no special treatment anywhere, not
// just in how Backspace walks the sentence but in what they even ARE:
// athens.types.query.handlers/convert-block-to-query! now writes
// "table"/":create/time"/"desc" as real properties the moment a board
// is created, rather than leaving them to a merge-time display
// fallback (the previous shape of athens.types.query.view's own
// DEFAULT-PROPS) - so there's never a state where one of these three
// fields shows text nobody actually committed. Every step's displayed
// text, real or starting value, is deleted character by character the
// same way, and once it's empty, the very same Backspace both clears
// the committed value (genuinely removing it, since it's a real
// property) AND moves back exactly one step, in the same keystroke -
// no field ever gets an extra "now empty, still parked here" stop of
// its own. Three earlier designs each special-cased default-looking
// fields differently and were all reverted after direct user feedback
// - defaults behaving any differently from a real choice, anywhere in
// the system, was itself what read as arbitrary.
test('Tab right after opening a field moves on, however slowly the screen redraws', async ({ page, hasTouch }) => {
  test.skip(hasTouch, 'Tab needs a keyboard');
  await setUpType(page);
  await openQueryCreation(page);
  await expect(entityTypeInput(page)).toBeVisible();
  await waitForRemoteIdle(page);

  // Work left for a later frame now runs long after the next key.
  await page.evaluate(() => {
    window.requestAnimationFrame = callback => window.setTimeout(() => callback(performance.now()), 300);
    window.cancelAnimationFrame = id => window.clearTimeout(id);
  });
  await entityTypeInput(page).click();
  await page.keyboard.press('Tab');
  await expect(layoutInput(page)).toBeFocused();
  await page.evaluate(() => new Promise(resolve => setTimeout(resolve, 1000)));
  await expect(layoutInput(page)).toBeFocused();
});

test('Backspace deletes each field character by character, defaults included, then deletes the block', async ({ page, hasTouch }) => {
  test.setTimeout(60000);
  const { typeName, stage, entityType } = await setUpType(page);
  await createTypedBlock(page, typeName, 'an item for the backspace-delete board', 'alpha');
  await openQueryCreation(page);

  await selectComboboxOption(page, entityTypeInput, entityType);
  await selectComboboxOption(page, groupByInput, stage);
  await selectComboboxOption(page, layoutInput, 'board');
  await page.locator('main .board-el').waitFor();

  // A touch screen has no Backspace walk-back: the block's menu deletes it.
  if (hasTouch) {
    const query = page.locator('main .block-container').filter({ has: page.locator('.board-el') }).last();
    await query.getByRole('button', { name: 'Block anchor' }).first().tap();
    await page.getByRole('menuitem', { name: 'Delete query' }).tap();
    await expect(page.locator('main .board-el')).toHaveCount(0);
    await waitForRemoteIdle(page);
    await expect(entityTypeInput(page)).toHaveCount(0);
    return;
  }

  // sort-by/sort-direction are deliberately left untouched (still at
  // their defaults, ":create/time"/"desc"). Each Tab's own refocus lands
  // asynchronously (options-el's own focus-config-step! docstring - a
  // combobox-to-combobox transition needs a macrotask before the DOM
  // focus call sticks), so wait for real focus, not just a value match
  // (every field's value is always live regardless of which one
  // currently has focus, so a value check alone wouldn't prove focus
  // actually landed before the next key).
  await entityTypeInput(page).click();
  await expect(entityTypeInput(page)).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(layoutInput(page)).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(sortByInput(page)).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(sortDirectionInput(page)).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(groupByInput(page)).toBeFocused();
  await expect(groupByInput(page)).toHaveValue(stage);

  // group-by has a real committed value - delete its displayed text
  // character by character, then one more Backspace both clears it AND
  // moves back to sort-direction, together, in the same keystroke.
  await deleteDisplayedText(page, groupByInput);
  await page.keyboard.press('Backspace');
  await expect(sortDirectionInput(page)).toBeFocused();
  await expect(sortDirectionInput(page)).toHaveValue('desc');
  await expect(entityTypeInput(page)).toHaveValue(entityType);
  await expect(layoutInput(page)).toHaveValue('board');
  // Clearing group-by (a grouping key) also retriggers board-el's own
  // query-data/columns recompute, not just group-by's own input value -
  // the checks above already confirm the visible state has settled, but
  // confirmed live that continuing to delete characters immediately
  // after (Playwright's keystrokes land far faster back-to-back than
  // any real typist's) could still race that wider re-render. A real
  // user's own inter-key latency never gets close to this.
  await page.waitForTimeout(200);

  // sort-direction's own starting text ("desc") is just this field's
  // displayed text, deleted character by character exactly like a real
  // value - it's not a display-time fallback standing in for an unset
  // property, it's a real value query.handlers/convert-block-to-query!
  // wrote the moment this query block was created. Proof: sort-direction
  // itself now reads truly blank, not "desc" again - there's no merge
  // fallback left to silently re-supply it once the real property is
  // gone.
  await deleteDisplayedText(page, sortDirectionInput);
  await page.keyboard.press('Backspace');
  await expect(sortByInput(page)).toBeFocused();
  await expect(sortByInput(page)).toHaveValue(':create/time');
  await expect(sortDirectionInput(page)).toHaveValue('');

  await deleteDisplayedText(page, sortByInput);
  await page.keyboard.press('Backspace');
  await expect(layoutInput(page)).toBeFocused();
  await expect(layoutInput(page)).toHaveValue('board');
  await expect(sortByInput(page)).toHaveValue('');

  // layout has a real committed value again - same character-by-
  // character deletion, then the clearing Backspace moves on to
  // entity-type in the same keystroke.
  await deleteDisplayedText(page, layoutInput);
  await page.keyboard.press('Backspace');
  await expect(entityTypeInput(page)).toBeFocused();
  await expect(entityTypeInput(page)).toHaveValue(entityType);
  // Clearing layout also flips board-el's own layout branch (the board
  // <-> table view itself, not just this field's value) - same settle
  // reasoning as group-by above.
  await page.waitForTimeout(200);

  // entity-type is the last (and first) real value backward - deleted
  // the same way. It's already the first step, so there's nowhere left
  // to retreat to: the same final Backspace that clears its real value
  // also deletes the whole board block, together, in one keystroke -
  // exactly the same "clear and retreat happen in the same press"
  // pattern as every other field, just with "retreat" meaning
  // on-backspace-exhausted instead of another step back (the config
  // sentence disappears entirely; the page itself, and the unrelated
  // item on it, are untouched).
  await deleteDisplayedText(page, entityTypeInput);
  await page.keyboard.press('Backspace');
  await expect(entityTypeInput(page)).toHaveCount(0);
  await expect(page.locator('main').getByText('an item for the backspace-delete board').first()).toBeVisible();
});

// At 390px: the sentence stacks, the table pins its title column, the board
// scrolls one column at a time, and a pinned result opens from the drawer.
test('a query block on a phone', async ({ page, hasTouch }) => {
  test.setTimeout(180_000);
  const press = (target: Locator) => hasTouch ? target.tap() : target.click();
  const main = page.locator('main');

  const id = stamp();
  const typeName = `Book${id}`;
  const [stage, author, publisher, year] = ['Stage', 'Author', 'Publisher', 'Year'].map(k => k + id);
  await createType(page, typeName, [stage, author, publisher, year]);
  // The property picker keeps its list open, over the toolbar.
  await page.keyboard.press('Escape');

  const wanted = 'A rather long book title that cannot fit on two lines of a narrow column';
  await createPage(page, 'queries-e2e-items-' + id);
  for (const [title, values] of [
    [wanted, ['alpha', 'Ursula Le Guin', 'Penguin', '1969']],
    ['another book', ['beta', 'Jorge Luis Borges', 'Emece', '1944']],
  ] as [string, string[]][]) {
    await runTypeCommand(page, typeName);
    await expect(main.locator('.typed-rail').last()).toBeVisible();
    await page.keyboard.type(title);
    const editor = main.locator('textarea.block-input-textarea:focus');
    await expect(editor).toHaveValue(title);
    for (const value of values) {
      await page.keyboard.press('Tab');
      await expect(main.locator('.typed-rail input:focus')).toBeVisible();
      await page.keyboard.type(value);
    }
    await page.keyboard.press('Enter');
    await expect(editor).toHaveValue(title);
    await editor.evaluate((el: HTMLTextAreaElement) => el.setSelectionRange(el.value.length, el.value.length));
    await page.keyboard.press('Enter');
    await expect(editor).toHaveValue('');
    await waitForRemoteIdle(page);
  }

  await createPage(page, 'queries-e2e-' + id);
  await openQueryCreation(page);
  await page.setViewportSize({ width: 390, height: 844 });
  await selectComboboxOption(page, entityTypeInput, `[[${typeName}]]`);
  await selectComboboxOption(page, groupByInput, stage);

  // One condition.
  await press(main.getByRole('button', { name: '+ Add condition' }));
  const condition = main.locator('.query-condition');
  await selectComboboxOption(page, () => condition.locator('input').first(), stage);
  await condition.getByPlaceholder('text').fill('alpha');
  await condition.getByPlaceholder('text').press('Enter');

  // Each blank of the sentence has a line of its own.
  const lines = main.locator('.sentence-line');
  await expect(lines).toHaveCount(5);
  const lineBoxes = await lines.evaluateAll(els => els.map(el => {
    const b = el.getBoundingClientRect();
    return { top: b.top, bottom: b.bottom, fields: el.querySelectorAll('input').length };
  }));
  lineBoxes.forEach((line, i) => {
    expect(line.fields).toBe(1);
    expect(line.bottom).toBeGreaterThan(line.top);
    if (i) expect(line.top).toBeGreaterThanOrEqual(lineBoxes[i - 1].bottom);
  });

  // The query block clips what does not fit, which no scroll position shows.
  const expectNothingClipped = () => expect.poll(() => main.locator('.query-conditions').locator('..')
    .evaluate(el => el.scrollWidth - el.clientWidth)).toBe(0);

  // A filled blank lists every option, not only the one it shows.
  await press(layoutInput(page));
  await expect(page.getByRole('option')).toHaveText(['table', 'board', 'list']);
  await page.keyboard.press('Escape');

  // The query's own property rows leave their values room to be read.
  const values = await main.locator('.block-body:has(> .prop-name) > div:has(span.block)').evaluateAll(
    els => els.map(el => el.getBoundingClientRect()).map(b => ({ width: b.width, right: b.right })));
  expect(values.length).toBeGreaterThan(3);
  for (const value of values) {
    expect(value.width).toBeGreaterThanOrEqual(64);
    expect(value.right).toBeLessThanOrEqual(390);
  }

  // Table: the condition leaves one row.
  const table = main.locator('.query-table-scroller');
  const title = table.locator('.query-table-title').nth(1);
  await expect(table.locator('.query-table-title')).toHaveCount(2);
  await expect(title).toContainText('A rather long book title');
  await expect(table).toHaveAttribute('data-more-right', '');
  await expect(title).not.toHaveCSS('box-shadow', 'none');
  const shape = () => table.evaluate(el => {
    const box = (node: Element) => node.getBoundingClientRect();
    const [, cell] = Array.from(el.querySelectorAll('.query-table-title'));
    const text = cell.firstElementChild!;
    return {
      left: box(el).left,
      right: box(el).right,
      titleLeft: box(cell).left,
      titleWidth: box(cell).width,
      textHeight: box(text).height,
      lineHeight: parseFloat(getComputedStyle(text).lineHeight),
      propertyRight: box(el.querySelectorAll('h2')[1]).right,
    };
  });
  const before = await shape();
  expect(before.titleWidth).toBeLessThanOrEqual(390 / 2);
  expect(before.textHeight).toBeLessThanOrEqual(2 * before.lineHeight + 1);
  // The first property column is whole before any scrolling.
  expect(before.propertyRight).toBeLessThanOrEqual(before.right);
  await expectNoSidewaysScroll(page);
  await expectNothingClipped();

  await table.evaluate(el => el.scrollTo({ left: el.scrollWidth }));
  await expect(table).not.toHaveAttribute('data-more-right');
  await expect(title).toHaveCSS('box-shadow', 'none');
  const after = await shape();
  expect(Math.abs(after.titleLeft - after.left)).toBeLessThanOrEqual(1);
  // The title stays pinned in the desktop layout too.
  await page.setViewportSize({ width: 900, height: 844 });
  await table.evaluate(el => el.scrollTo({ left: el.scrollWidth }));
  await expect.poll(() => table.evaluate(el => el.scrollLeft)).toBeGreaterThan(0);
  await expect.poll(async () => Math.abs((await shape()).titleLeft - (await shape()).left)).toBeLessThanOrEqual(1);
  await page.setViewportSize({ width: 390, height: 844 });

  // Board.
  await selectComboboxOption(page, layoutInput, 'board');
  const board = main.locator('.query-board-scroller');
  await expect(board.getByRole('heading', { name: 'alpha', exact: true })).toBeVisible();
  await expect(board).toHaveCSS('scroll-snap-type', 'x mandatory');
  await expectNoSidewaysScroll(page);
  await expectNothingClipped();

  // List.
  await selectComboboxOption(page, layoutInput, 'list');
  await expect(main.locator('.query-list-row')).toHaveCount(1);
  await expectNoSidewaysScroll(page);
  await expectNothingClipped();

  // Pin it from the block's menu, then open its result from the drawer.
  await press(main.getByRole('button', { name: 'Block anchor' }).first());
  await press(page.getByRole('menuitem', { name: 'Pin to sidebar' }));
  await waitForRemoteIdle(page);
  await openLeftSidebar(page);
  const result = page.locator('.pinned-query').filter({ hasText: 'queries-e2e-' + id })
    .locator('.pinned-query-row').getByText('A rather long book title');
  await expect(result).toBeVisible();
  if (hasTouch) {
    const row = await result.locator('xpath=ancestor::a[1]').boundingBox();
    expect(row!.height).toBeGreaterThanOrEqual(44);
  }
  await press(result);
  await expect(page.getByRole('button', { name: 'Find or Create a Page' })).toBeHidden();
  await expect(main.getByRole('heading', { level: 1 })).toContainText('A rather long book title');

  // Unpin it: the sidebar is shared by every test on this account.
  await page.goBack();
  await press(main.getByRole('button', { name: 'Block anchor' }).first());
  await press(page.getByRole('menuitem', { name: 'Unpin from sidebar' }));
  await waitForRemoteIdle(page);
});
