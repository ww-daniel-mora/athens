import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage, waitForRemoteIdle } from './utils';

// A second, generic query/board type alongside the task-specific /query
// (athens.types.board.handlers/convert-block-to-board!) - built as its own
// slash command so both can be compared from real use rather than
// replacing /query outright. Unlike /query, nothing here is hardcoded to
// one entity type: the entity-type picker is populated from whatever
// :entity/type values actually exist in the graph, and the group-by/
// column list is computed from whatever properties the live result set
// actually has (athens.types.board.view). This suite is the direct
// counterpart to queries.spec.ts, covering the same shape of "does the
// dynamic-discovery machinery actually work against real data" question.

test.beforeEach(async ({ page }) => {
  await waitForBoot(page);
  // Board shares the :queries flag for now - single-user instance, no
  // real audience to gate the experiment separately from the shipped
  // /query feature (see convert-block-to-board!'s docstring).
  const response = await page.request.patch('/api/v1/admin/features', {
    headers: { 'X-Requested-With': 'XMLHttpRequest' },
    data: { queries: true },
  });
  expect(response.ok()).toBeTruthy();
  await createPage(page, 'board-e2e-' + Date.now());
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

const openBoardCreation = async (page: Page) => {
  // Click explicitly rather than trusting whatever focus state a prior
  // action (e.g. createRealTask's own multi-step save/sibling-creation
  // flow) left behind - ambient :focus can be lost to an unrelated
  // transient blur/refocus in between, whereas a fresh click on the
  // actual target element is unambiguous.
  const target = page.locator('main textarea.block-input-textarea:visible').last();
  await target.click();
  await target.pressSequentially('/board');
  await page.getByText('Board', { exact: true }).last().waitFor();
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
};

// The minimal /todo flow (not /task's full tab-through creation) -
// tasks.spec.ts's own "Enter on an already-saved task creates a real
// sibling block, not a child" test proves exactly this shape (type title,
// Enter to save, Enter again on the saved title to get a real new
// sibling) works for /todo specifically; /task's multi-field tab-through
// completion does not reliably leave the same "saved title claims focus,
// second Enter makes a sibling" state (confirmed live: the second Enter
// never produced a distinct, empty, differently-id'd focused block).
// Board doesn't need any of /task's extra tab-through fields anyway -
// convert-block-to-task! always writes a default :task/status regardless
// of which flow created the task, which is all board's group-by
// discovery needs.
const createRealTask = async (page: Page, title: string) => {
  const focusedMainEditor = page.locator('main textarea.block-input-textarea:focus');
  if (await focusedMainEditor.count() === 0) {
    await page.locator('main textarea.block-input-textarea:visible').last().click();
  }
  await focusedMainEditor.pressSequentially('/todo');
  await page.getByText('Todo', { exact: true }).last().waitFor();
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
  await page.keyboard.type(title, { delay: 10 });
  await page.keyboard.press('Enter');

  const savedTitleInput = page.locator('textarea.block-input-textarea:focus');
  await savedTitleInput.waitFor();
  const savedTitleId = await savedTitleInput.getAttribute('id');
  // This Enter press intermittently doesn't register a state change on
  // the first try (confirmed live via repeated reruns - unrelated to
  // Board's own code, since it reproduces with zero Board involvement).
  // Retry a bounded number of times rather than depend on a single
  // keypress landing.
  let siblingReady = false;
  for (let attempt = 0; attempt < 5 && !siblingReady; attempt++) {
    await savedTitleInput.press('Enter');
    siblingReady = await page.waitForFunction((oldId) => {
      const active = document.activeElement as HTMLTextAreaElement | null;
      return active?.classList.contains('block-input-textarea')
        && active.id !== oldId
        && active.value === '';
    }, savedTitleId, { timeout: 5000 }).then(() => true).catch(() => false);
  }
  expect(siblingReady).toBe(true);
  // Same reasoning as deleteCurrentPage's own use of this: don't let the
  // very next action (typing a slash command into the brand-new sibling)
  // race the task-save transaction this Enter just dispatched while it's
  // still in flight (confirmed live: without this, typing into the new
  // sibling immediately afterward could hang/misfire - a race no existing
  // test exercises, since tasks.spec.ts's own "creates a real sibling"
  // test only confirms the block exists and never types into it).
  await waitForRemoteIdle(page);
};

// options-el is now a mad-libs Sentence of FieldSlot-wrapped TaskEnumPicker
// comboboxes (athens.madlibs.stepper/FieldSlot/Sentence - see the
// mad-libs-framework plan), not a ButtonGroup of QueryRadioMenu menu
// buttons - each blank is located the same way tasks.spec.ts locates a
// creation/editing step's own input, via the wrapping FieldSlot's id
// prefix (athens.types.board.view/config-step-wrapper-id: "board-config-
// <step>-<uid>").
const entityTypeInput = (page: Page) => page.locator('[id^="board-config-entity-type-"]').locator('input');
const layoutInput = (page: Page) => page.locator('[id^="board-config-layout-"]').locator('input');
const sortByInput = (page: Page) => page.locator('[id^="board-config-sort-by-"]').locator('input');
const sortDirectionInput = (page: Page) => page.locator('[id^="board-config-sort-direction-"]').locator('input');
const groupByInput = (page: Page) => page.locator('[id^="board-config-group-by-"]').locator('input');

// Clicking a TaskEnumPicker (openOnClick: true) opens the dropdown, but
// TaskEnumPicker.tsx's own filteredOptions still narrows by whatever the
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

test('/board creates a real board block, not a blank/broken one', async ({ page }) => {
  await openBoardCreation(page);

  // options-el's Entity Type and Layout blanks are the reliable "a real
  // board block exists here" signal - they always render, regardless of
  // whether an entity type has been picked yet.
  await expect(entityTypeInput(page)).toBeVisible();
  await expect(layoutInput(page)).toBeVisible();
  await expect(page.locator('main').getByText('Pick an entity type above to get started.')).toBeVisible();
});

test('the entity-type picker lists real, currently-existing types, not a hardcoded list', async ({ page }) => {
  await createRealTask(page, 'a real task for board to discover');
  // createRealTask's own second Enter leaves a fresh empty sibling focused.
  await openBoardCreation(page);
  await entityTypeInput(page).click();

  await expect(page.getByRole('option', { name: '[[athens/task]]', exact: true })).toBeVisible();
  // Nothing this suite ever creates should show up as a hardcoded/fake type.
  await expect(page.getByRole('option', { name: '[[athens/comment-thread]]', exact: true })).toHaveCount(0);
});

test('picking a real entity type and board layout renders real per-property columns, not the empty-state prompt', async ({ page }) => {
  test.setTimeout(60000);
  await createRealTask(page, 'a task with a real status property');
  await openBoardCreation(page);

  await selectComboboxOption(page, entityTypeInput, '[[athens/task]]');
  await expect(page.locator('main').getByText('Pick an entity type above to get started.')).toHaveCount(0);

  // convert-block-to-task! always writes a default :task/status, so it's
  // guaranteed to be one of the properties board's group-by picker
  // discovers from the live result set.
  await selectComboboxOption(page, groupByInput, ':task/status');

  await selectComboboxOption(page, layoutInput, 'board');

  await expect(page.locator('main').getByText('No properties to group or list by yet.')).toHaveCount(0);
  await expect(page.locator('main .board-el')).toBeVisible();
});

// convert-block-to-task! writes :task/creator once, at creation, and
// never updates it (unlike :task/assignee, which changes hands). It
// exists so "what did I hand to other people, and where does it stand?"
// is answerable as a live board - which is what replaced the deleted
// assigned/by receipt notification. Grouping a board by it is therefore
// the real user-visible surface, and is what this asserts: the property
// is discovered from the live result set (so it was actually written),
// and its column is the creating user.
test('a task records its creator, and a board can be grouped by it', async ({ page }) => {
  test.setTimeout(60000);
  await createRealTask(page, 'a task whose creator is recorded');
  await openBoardCreation(page);

  await selectComboboxOption(page, entityTypeInput, '[[athens/task]]');
  await selectComboboxOption(page, groupByInput, ':task/creator');
  await selectComboboxOption(page, layoutInput, 'board');

  await expect(page.locator('main .board-el')).toBeVisible();
  // The e2e account's display name (see expectDefaultAssignee in
  // tasks.spec.ts), rendered with its leading @ because :task/creator
  // holds a "[[@DisplayName]]" page-ref like every other person-valued
  // property. One real column, and no None column, because every task
  // created through either entry point has a creator.
  await expect(page.locator('main .board-el').getByRole('heading', { name: '@E2E Test', exact: true })).toBeVisible();
  await expect(page.locator('main .board-el').getByRole('heading', { name: 'None', exact: true })).toHaveCount(0);
});

test('the None column does not appear when every entity already has the group-by property set', async ({ page }) => {
  // board-columns used to conj a {:id "col-none" :value nil} column
  // unconditionally, so it showed up (empty, count 0) even when nothing
  // in the result set actually lacked the property - convert-block-to-
  // task! always writes a default :task/status, so a single real task
  // grouped by :task/status is exactly this case: nothing is missing
  // the property, so no None column should render at all.
  await createRealTask(page, 'a task that always has a status');
  await openBoardCreation(page);

  await selectComboboxOption(page, entityTypeInput, '[[athens/task]]');
  await selectComboboxOption(page, groupByInput, ':task/status');
  await selectComboboxOption(page, layoutInput, 'board');

  await expect(page.locator('main .board-el')).toBeVisible();
  await expect(page.locator('main .board-el').getByRole('heading', { name: 'None', exact: true })).toHaveCount(0);
});

test('the config sentence tabs forward and Shift+Tab reverses the path, same as the mad-libs framework it shares with Task', async ({ page }) => {
  await openBoardCreation(page);

  // A plain click (not a Tab) is how focus first lands anywhere in the
  // sentence - same as clicking straight into a specific saved-task field
  // rather than tabbing there from the title. athens.madlibs.stepper's own
  // current-defaults-to-0 semantics (see stepper_test.cljs) mean the very
  // next Tab still advances correctly from here with no separate "enter
  // the flow" step required, unlike Task's title -> metadata handoff.
  await entityTypeInput(page).click();

  await page.keyboard.press('Tab');
  await expect(layoutInput(page)).toBeFocused();

  await page.keyboard.press('Tab');
  await expect(sortByInput(page)).toBeFocused();

  await page.keyboard.press('Shift+Tab');
  await expect(layoutInput(page)).toBeFocused();
});

// Board's kanban columns are user-reorderable (drag a column's header) and
// the order is durable - persisted to the graph via
// athens.types.board.handlers/update-board-column-order!, not just
// client-side render state (athens.types.board.view/board-columns takes a
// custom-order argument read back from a "athens/board/column-order"
// property's own children). Proving this needs real, distinct :task/status
// values, which needs the Taskbox status chip (not the legacy checkbox
// view this suite's beforeEach otherwise gets by only enabling `queries`).
const editStatusButtons = (page: Page) => page.locator('main').getByRole('button', { name: 'Edit status' });

const setTaskStatus = async (page: Page, taskIndex: number, statusName: string) => {
  await editStatusButtons(page).nth(taskIndex).click();
  const option = page.getByRole('menuitemradio', { name: statusName, exact: true });
  await option.waitFor();
  await option.click();
};

const boardColumnHeadings = (page: Page) => page.locator('main .board-el').getByRole('heading');

test('dragging a column header reorders columns, and the order survives a reload', async ({ page }) => {
  test.setTimeout(90000);
  const tasksFlagResponse = await page.request.patch('/api/v1/admin/features', {
    headers: { 'X-Requested-With': 'XMLHttpRequest' },
    data: { tasks: true },
  });
  expect(tasksFlagResponse.ok()).toBeTruthy();

  try {
    await dragColumnHeaderTest(page);
  } finally {
    // :tasks is instance-wide, not per-session - this file's own
    // beforeEach only turns :queries on, so leaving :tasks on here leaks
    // into every later test in the run against the same shared backend
    // (real, reproduced: broke autocomplete_click.spec.ts's "/todo" test,
    // since :create-todo's own handler unifies into a real Task once
    // :tasks is live - see that file's beforeEach for the full writeup).
    await page.request.patch('/api/v1/admin/features', {
      headers: { 'X-Requested-With': 'XMLHttpRequest' },
      data: { tasks: false },
    });
  }
});


const dragColumnHeaderTest = async (page: Page) => {
  await createRealTask(page, 'reorder task alpha');
  await createRealTask(page, 'reorder task beta');
  await createRealTask(page, 'reorder task gamma');

  // Explicitly (re)selecting every status, including the already-default
  // "To Do" for the first task - on a from-scratch graph the very first
  // task's default status write can race the lazy creation of the
  // :task/status options page (a pre-existing characteristic unrelated to
  // column reordering); going through the same status menu every other
  // change already uses sidesteps that race and keeps all three statuses
  // on one consistent, known-working code path.
  await setTaskStatus(page, 0, 'To Do');
  await setTaskStatus(page, 1, 'Doing');
  await setTaskStatus(page, 2, 'Blocked');

  // The status-menu interactions above leave no block in edit mode (menu
  // focus, then close, doesn't hand focus back to any block-input-
  // textarea) - openBoardCreation's own first step assumes one is already
  // visible/focused (true right after createRealTask, not true anymore
  // here). Re-enter edit mode on the last real task, then make a fresh
  // empty sibling for the board block itself, rather than typing "/board"
  // into that task's own title.
  await page.locator('main span.block:visible').last().click();
  await page.locator('main textarea.block-input-textarea:focus').waitFor();
  await page.keyboard.press('End');
  await page.keyboard.press('Enter');

  await openBoardCreation(page);
  await selectComboboxOption(page, entityTypeInput, '[[athens/task]]');
  await selectComboboxOption(page, groupByInput, ':task/status');
  await selectComboboxOption(page, layoutInput, 'board');
  await page.locator('main .board-el').waitFor();

  const headings = boardColumnHeadings(page);
  // Heading index 0 is "All" (the swimlane name, not a draggable column)
  // - real columns start at index 1. All + 3 real columns; no trailing
  // None since every task here has a real :task/status set (board-
  // columns only adds a None column when something actually lacks the
  // group-by property).
  await expect(headings).toHaveCount(4);
  const before = await headings.allTextContents();

  const firstColumn = await headings.nth(1).boundingBox();
  const thirdColumn = await headings.nth(3).boundingBox();
  expect(firstColumn).toBeTruthy();
  expect(thirdColumn).toBeTruthy();

  await page.mouse.move(firstColumn!.x + firstColumn!.width / 2, firstColumn!.y + firstColumn!.height / 2);
  await page.mouse.down();
  // Exceed dnd-kit PointerSensor's activationConstraint distance (8px)
  // with intermediate steps so the drag actually activates rather than
  // registering as a click (see DndContext.tsx's own comment on why that
  // constraint exists at all).
  await page.mouse.move(firstColumn!.x + firstColumn!.width / 2 + 20, firstColumn!.y + firstColumn!.height / 2, { steps: 5 });
  await page.mouse.move(thirdColumn!.x + thirdColumn!.width / 2, thirdColumn!.y + thirdColumn!.height / 2, { steps: 15 });
  await page.waitForTimeout(100);
  await page.mouse.up();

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
  // unrelated to Board's own persistence. Fall back to the sidebar link
  // rather than assuming a fixed delay is always enough.
  const pageResolved = await page.locator('main .board-el')
    .waitFor({ timeout: 15000 }).then(() => true).catch(() => false);
  if (!pageResolved && pageTitle) {
    await page.getByText(pageTitle, { exact: false }).first().click();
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
// athens.types.board.handlers/convert-block-to-board! now writes
// "table"/":create/time"/"desc" as real properties the moment a board
// is created, rather than leaving them to a merge-time display
// fallback (the previous shape of athens.types.board.view's own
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
test('Backspace deletes each field character by character, defaults included, then deletes the block', async ({ page }) => {
  test.setTimeout(60000);
  await createRealTask(page, 'a task for the backspace-delete board');
  await openBoardCreation(page);

  await selectComboboxOption(page, entityTypeInput, '[[athens/task]]');
  await selectComboboxOption(page, groupByInput, ':task/status');
  await selectComboboxOption(page, layoutInput, 'board');
  await page.locator('main .board-el').waitFor();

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
  await expect(groupByInput(page)).toHaveValue(':task/status');

  // group-by has a real committed value - delete its displayed text
  // character by character, then one more Backspace both clears it AND
  // moves back to sort-direction, together, in the same keystroke.
  await deleteDisplayedText(page, groupByInput);
  await page.keyboard.press('Backspace');
  await expect(sortDirectionInput(page)).toBeFocused();
  await expect(sortDirectionInput(page)).toHaveValue('desc');
  await expect(entityTypeInput(page)).toHaveValue('[[athens/task]]');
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
  // property, it's a real value board.handlers/convert-block-to-board!
  // wrote the moment this board was created. Proof: sort-direction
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
  await expect(entityTypeInput(page)).toHaveValue('[[athens/task]]');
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
  // task on it, are untouched).
  await deleteDisplayedText(page, entityTypeInput);
  await page.keyboard.press('Backspace');
  await expect(entityTypeInput(page)).toHaveCount(0);
  await expect(page.locator('main').getByText('a task for the backspace-delete board').first()).toBeVisible();
});
