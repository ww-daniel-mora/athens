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
