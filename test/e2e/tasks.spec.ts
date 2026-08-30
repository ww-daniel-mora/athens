import { expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage, inputInAthena, waitForPageNavigation, pageTitleLocator, saveLastBlockAndEnter } from './utils';

// BETA_COMPLETION_ROADMAP.md's Tasks entry was marked "Graduated" once
// already; live use immediately surfaced a UX rebuild, and it now
// explicitly won't graduate a second time without automated coverage of
// the actual UI flow a user drives (the /task tab sequence, Enter-anytime
// submission, Esc-cancel) - unit tests already cover the pure functions
// (shared_test.cljs) and the local creation-state machine (creation_test.cljs),
// but nothing before this exercised the real interaction.

test.beforeEach(async ({ page }) => {
  await waitForBoot(page);
  // Tasks is an instance-wide flag (default off, see instance_features.sql) -
  // the e2e account is always this instance's first account, i.e. its admin
  // (see utils.ts's waitForBoot/ensureLoggedIn), so it can enable the flag
  // directly via the same admin API the Settings UI itself calls (same
  // pattern as reactions.spec.ts).
  const response = await page.request.patch('/api/v1/admin/features', {
    headers: { 'X-Requested-With': 'XMLHttpRequest' },
    data: { tasks: true },
  });
  expect(response.ok()).toBeTruthy();
  await createPage(page, 'tasks-e2e-' + Date.now());
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

// Taskbox (view/task-status-view-v2) renders as a menu-trigger button, not
// a native checkbox - confirmed live (no `input[type=checkbox]` or
// `[role=checkbox]` exists anywhere in a task row). aria-label="Edit status"
// is a static string (Taskbox.tsx), present whenever the :tasks flag is on
// (every test here enables it in beforeEach) - the reliable "a real task
// exists here" signal, during creation and once saved alike. Scoped to
// `main` - confirmed live that the left sidebar's own "Assigned to Me" list
// (views/left_sidebar/tasks.cljs) renders its own Taskbox per task too, and
// accumulates every task this e2e user has ever created across the whole
// run (it queries the graph globally, not the current page), which would
// otherwise make this locator match more than one element as the suite
// progresses.
const taskStatusButton = (page: Page) => page.locator('main').getByRole('button', { name: 'Edit status' });

// A just-submitted task's title re-enters edit mode immediately and stays
// there (see task-creating-el's finish!/focus-step! docstrings - a
// deliberate, permanent refocus, not a transient animation) - its read-only
// span.block sibling exists in the DOM but is the hidden one at that point,
// so the only reliable, unambiguous check right after submission is the
// live focused textarea's own value.
const focusedTitleHasValue = (page: Page, text: string) =>
  // The creation and saved editors use the same property uid, so focus and
  // value alone do not prove the graph transaction has crossed into the
  // persisted row. Scope to the saved surface before sending the next key.
  expect(page.locator('main [data-task-state="saved"] textarea.block-input-textarea:focus')).toHaveValue(text);

const creationStepInput = (page: Page, step: string) =>
  page.locator(`[id^="task-creating-${step}-"]`).locator('input');

const savedStepInput = (page: Page, step: string) =>
  page.locator(`[id^="task-editing-${step}-"]`).locator('input');

const tabToCreationStep = async (page: Page, step: string) => {
  await page.keyboard.press('Tab');
  await expect(creationStepInput(page, step)).toBeFocused();
};

// stepper.cljs's keyboard-driver only intercepts Backspace once the
// focused field's own displayed text is already empty - a committed
// value backspaces character by character first, like ordinary text
// editing, before the extra Backspace (on an already-empty input)
// actually clears the property / walks the sentence back a step.
const backspaceFieldToEmpty = async (page: Page, input: (page: Page) => ReturnType<Page['locator']>) => {
  while ((await input(page).inputValue()) !== '') {
    await page.keyboard.press('Backspace');
  }
  await page.keyboard.press('Backspace');
};

const expectDefaultAssignee = async (page: Page) => {
  // Task conversion assigns the current user in the same graph transaction
  // that creates the task shell. The assignee step therefore starts with a
  // committed value; it does not need an open dropdown or a highlighted
  // suggestion before Tab can preserve it.
  await expect(creationStepInput(page, 'assignee')).toHaveValue('E2E Test');
};

// Opens the /task or /todo inline creation flow on the page's one empty
// block. textarea_keydown.cljs's slash-options captions are exactly
// "Task"/"Todo" - typing "/word" filters the slash menu down to that single
// match, ArrowDown highlights it, Enter selects it (the same interaction
// this session's own throwaway verification scripts already proved works
// live against this exact menu). task-creating-el's component-did-mount
// then focuses the title field itself (focus-step! block-uid :title), so
// the very next keystroke types straight into the title - no extra click.
const openTaskCreation = async (page: Page, slash: 'task' | 'todo') => {
  const focusedMainEditor = page.locator('main textarea.block-input-textarea:focus');
  if (await focusedMainEditor.count() === 0) {
    await page.locator('main textarea.block-input-textarea:visible').last().click();
  }
  // Target the browser-owned editor directly. A global `.last()` can select
  // a later-mounted copy of the same graph block in Assigned to Me, while a
  // sibling created by Enter is already the correct focused input in main.
  await focusedMainEditor.pressSequentially('/' + slash);
  await page.getByText(slash === 'task' ? 'Task' : 'Todo', { exact: true }).last().waitFor();
  const sourceId = await focusedMainEditor.getAttribute('id');
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
  await page.waitForFunction((oldId) => {
    const active = document.activeElement as HTMLTextAreaElement | null;
    return active?.classList.contains('block-input-textarea')
      && active.id !== oldId
      && active.closest('[data-task-state="creating"]') !== null;
  }, sourceId);
  await expect(page.locator('main [data-task-state="creating"]')).toBeVisible();
};

test('status target and task title are aligned without persistent shortcut instructions', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('Review the Q3 roadmap with Sarah and confirm every milestone');

  const surface = page.locator('main [data-task-state="creating"]');
  const statusTarget = surface.getByRole('button', { name: /Mark task/ });
  const statusIndicator = surface.locator('[data-task-status-indicator]');
  const titleInput = surface.locator('textarea.block-input-textarea');
  const [targetBox, indicatorBox, firstLineCenter] = await Promise.all([
    statusTarget.boundingBox(),
    statusIndicator.boundingBox(),
    titleInput.evaluate((element) => {
      const rect = element.getBoundingClientRect();
      const style = getComputedStyle(element);
      return rect.y
        + parseFloat(style.borderTopWidth)
        + parseFloat(style.paddingTop)
        + parseFloat(style.lineHeight) / 2;
    }),
  ]);

  expect(targetBox).not.toBeNull();
  expect(indicatorBox).not.toBeNull();
  expect(targetBox!.width).toBeGreaterThanOrEqual(24);
  expect(targetBox!.height).toBeGreaterThanOrEqual(24);
  expect(Math.abs(
    (indicatorBox!.y + indicatorBox!.height / 2) - firstLineCenter,
  )).toBeLessThanOrEqual(2);
  await expect(surface).not.toContainText(/Enter to save|Esc to cancel|Tab →/);

  await page.keyboard.press('Enter');
  const savedSurface = page.locator('main [data-task-state="saved"]');
  const savedTarget = savedSurface.getByRole('button', { name: /Mark task/ });
  const savedIndicator = savedSurface.locator('[data-task-status-indicator]');
  const savedTitle = savedSurface.locator('textarea.block-input-textarea');
  const [savedTargetBox, savedIndicatorBox, savedFirstLineCenter] = await Promise.all([
    savedTarget.boundingBox(),
    savedIndicator.boundingBox(),
    savedTitle.evaluate((element) => {
      const rect = element.getBoundingClientRect();
      const style = getComputedStyle(element);
      return rect.y
        + parseFloat(style.borderTopWidth)
        + parseFloat(style.paddingTop)
        + parseFloat(style.lineHeight) / 2;
    }),
  ]);

  expect(savedTargetBox).not.toBeNull();
  expect(savedIndicatorBox).not.toBeNull();
  expect(savedTargetBox!.width).toBeGreaterThanOrEqual(24);
  expect(savedTargetBox!.height).toBeGreaterThanOrEqual(24);
  expect(Math.abs(
    (savedIndicatorBox!.y + savedIndicatorBox!.height / 2) - savedFirstLineCenter,
  )).toBeLessThanOrEqual(2);
});

test('saved task exposes To Do and the current-user assignee without a details popover', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('defaulted native row');
  await page.keyboard.press('Enter');

  const surface = page.locator('main [data-task-state="saved"]');
  await expect(surface.getByRole('button', { name: /current status To Do/ })).toBeVisible();
  await expect(surface.getByText('E2E Test', { exact: true })).toBeVisible();
  await expect(surface.getByRole('button', { name: /Details|Edit task/i })).toHaveCount(0);
  await expect(page.getByText('Task details', { exact: true })).toHaveCount(0);
  await expect(page.getByText('Description', { exact: true })).toHaveCount(0);

  await surface.locator('[data-task-title-slot]').click();
  await expect(page.getByText('Task details', { exact: true })).toHaveCount(0);
});

test('saved title tabs through inline properties and Shift+Tab reverses the path', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('edit properties in place');
  await page.keyboard.press('Enter');
  await expect(page.locator('main [data-task-state="saved"]')).toBeVisible();
  await focusedTitleHasValue(page, 'edit properties in place');

  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'assignee')).toBeFocused();
  await expect(savedStepInput(page, 'assignee')).toHaveValue('E2E Test');

  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'tags')).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'due-date')).toBeFocused();
  await page.keyboard.press('Shift+Tab');
  await expect(savedStepInput(page, 'tags')).toBeFocused();
  await page.keyboard.press('Shift+Tab');
  await expect(savedStepInput(page, 'assignee')).toBeFocused();
  await page.keyboard.press('Shift+Tab');
  await focusedTitleHasValue(page, 'edit properties in place');
});

// cmd-enter-handler (inline_task_title.cljs) used to blur the title after
// toggling status - confirmed live this left nothing focused for a second
// ctrl+enter to route through, so the very first toggle (To Do -> Done)
// worked but flipping back silently did nothing. The second press below
// is the actual regression check.
test('ctrl+enter toggles task status back and forth on repeated presses', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('toggle me twice');
  await page.keyboard.press('Enter');
  await expect(page.locator('main [data-task-state="saved"]')).toBeVisible();
  await focusedTitleHasValue(page, 'toggle me twice');

  const surface = page.locator('main [data-task-state="saved"]');
  await page.keyboard.press('Control+Enter');
  await expect(surface.getByRole('button', { name: /current status Done/ })).toBeVisible();
  await focusedTitleHasValue(page, 'toggle me twice'); // still focused - the fix

  await page.keyboard.press('Control+Enter');
  await expect(surface.getByRole('button', { name: /current status To Do/ })).toBeVisible();
});

test('saved inline editors commit optional tags and priority without creating empty saved fields', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('commit compact metadata');
  await page.keyboard.press('Enter');
  await expect(page.locator('main [data-task-state="saved"]')).toBeVisible();
  await focusedTitleHasValue(page, 'commit compact metadata');

  const savedSurface = page.locator('main [data-task-surface="inline"]');
  await expect(savedSurface.getByText('No tags', { exact: true })).toHaveCount(0);
  await expect(savedSurface.getByText('No due date', { exact: true })).toHaveCount(0);

  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'assignee')).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'tags')).toBeFocused();
  await page.keyboard.type('native,');
  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'due-date')).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'priority')).toBeFocused();
  await savedStepInput(page, 'priority').pressSequentially('Critical', { delay: 5 });
  await expect(savedStepInput(page, 'priority')).toHaveValue('Critical');
  await page.keyboard.press('Enter');

  await expect(page.locator('main [data-task-state="saved"]').getByText('native', { exact: true })).toBeVisible();
  await expect(page.locator('main [data-task-state="saved"]').getByText('Critical', { exact: true }))
    .toBeVisible({ timeout: 15_000 });
  await expect(page.getByText('Task details', { exact: true })).toHaveCount(0);
});

test('ordinary indented child blocks provide parsed and editable task notes', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('task with native notes');
  await page.keyboard.press('Enter');
  await expect(page.locator('main [data-task-state="saved"]')).toBeVisible();
  await focusedTitleHasValue(page, 'task with native notes');

  const taskSurface = page.locator('main [data-task-surface="inline"]');
  const titleInput = page.locator('textarea.block-input-textarea:focus');
  const titleId = await titleInput.getAttribute('id');
  await titleInput.press('Enter');
  await page.waitForFunction((oldId) => {
    const active = document.activeElement as HTMLTextAreaElement | null;
    return active?.classList.contains('block-input-textarea')
      && active.id !== oldId
      && active.value === '';
  }, titleId);
  const noteInput = page.locator('main textarea.block-input-textarea:focus');
  await page.keyboard.press('Tab');
  // Indenting reparents the block and therefore remounts its editor. Resolve
  // the focused textarea again instead of retaining the detached sibling DOM
  // node that existed before Tab.
  const indentedNoteInput = page.locator('main textarea.block-input-textarea:focus');
  await expect(indentedNoteInput).toBeFocused();
  await expect.poll(async () => {
    const [taskRect, noteRect] = await Promise.all([
      taskSurface.boundingBox(),
      indentedNoteInput.boundingBox(),
    ]);
    return taskRect && noteRect ? noteRect.x - taskRect.x : 0;
  }).toBeGreaterThan(16);
  const noteEditorId = await indentedNoteInput.getAttribute('id');
  const noteUid = noteEditorId?.replace(/^editable-uid-/, '');
  expect(noteUid).toBeTruthy();
  // Set the complete Athens source in one input event. Character-by-character
  // `[[` entry intentionally opens the global page-link autocomplete, which
  // is a separate interaction and can replace the editor while Playwright is
  // still emitting the remaining synthetic keys.
  await indentedNoteInput.fill('Coordinate [[Launch planning]] before Tuesday');
  await expect(indentedNoteInput).toHaveValue('Coordinate [[Launch planning]] before Tuesday');
  const [taskBox, noteBox] = await Promise.all([taskSurface.boundingBox(), indentedNoteInput.boundingBox()]);
  expect(taskBox).not.toBeNull();
  expect(noteBox).not.toBeNull();
  await taskSurface.locator('[data-task-title-slot]').click();

  const noteContainer = page.locator(`main [data-uid="${noteUid}"]`).last();
  const renderedNote = noteContainer.locator('span.block:visible').filter({ hasText: 'Coordinate' }).first();
  await expect(renderedNote).toBeVisible({ timeout: 15_000 });
  await expect(noteContainer.getByText('Launch planning', { exact: true }).last())
    .toBeVisible({ timeout: 15_000 });

  // Firefox keeps the non-focused editor mounted transparently over its
  // parsed span. Click the block at its visible row coordinates: that hits
  // the transparent native textarea in Firefox and the parsed block in the
  // other engines, exactly as a user's pointer does.
  await page.mouse.click(noteBox!.x + 8, noteBox!.y + noteBox!.height / 2);
  const editingNote = noteContainer.locator('textarea.block-input-textarea:focus');
  await editingNote.fill('Coordinate [[Launch planning]] before Wednesday');
  await taskSurface.locator('[data-task-title-slot]').click();
  await expect(noteContainer.locator('span.block:visible').filter({ hasText: 'before Wednesday' }))
    .toBeVisible({ timeout: 15_000 });
});

test('task creation tabs through Title -> Assignee -> Tags -> Due date -> Priority, each field collapsing to a pill once tabbed past', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('write the roadmap doc', { delay: 10 });

  await tabToCreationStep(page, 'assignee');
  await expectDefaultAssignee(page);
  await tabToCreationStep(page, 'tags');
  // The task shell was assigned to the signed-in user atomically at
  // conversion time, so tabbing past the field preserves that value.
  // "Unassigned" remains a real selectable option (task-assignee-view's own
  // docstring). Scoped to
  // .chakra-badge (field-pill's own class) - a bare getByText also matches
  // the combobox's own (closed, hidden) listbox item carrying the same text,
  // confirmed live.
  await expect(page.locator('main').locator('.chakra-badge', { hasText: 'E2E Test' })).toBeVisible();

  await tabToCreationStep(page, 'due-date'); // tags left empty, collapses to its pill
  await expect(page.locator('main').getByText('No tags', { exact: true })).toBeVisible();

  await tabToCreationStep(page, 'priority'); // due date left unset, collapses to its pill
  await expect(page.locator('main').getByText('No due date', { exact: true })).toBeVisible();

  await page.keyboard.press('Tab'); // priority is the last step - Tab here submits (finish!)
  await expect(taskStatusButton(page)).toBeVisible();
  await focusedTitleHasValue(page, 'write the roadmap doc');
});

test('Shift+Tab steps backward through the creation flow', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('shift tab test', { delay: 10 });

  await tabToCreationStep(page, 'assignee');
  await expectDefaultAssignee(page);
  await tabToCreationStep(page, 'tags');
  await tabToCreationStep(page, 'due-date');

  // step-wrapper-id (view.cljs) is "task-creating-<step>-<uid>" - only the
  // currently-*active* step renders with this id; a step tabbed past
  // collapses to a pill instead (no such id at all). due-date should be
  // active here, tags should not.
  await expect(page.locator('[id^="task-creating-due-date-"]')).toBeVisible();

  await page.keyboard.press('Shift+Tab'); // due date -> back to tags
  await expect(creationStepInput(page, 'tags')).toBeFocused();
  await expect(page.locator('[id^="task-creating-due-date-"]')).toHaveCount(0);
});

test('Enter at the very first step submits immediately with defaults for every field not yet visited', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('ship it now', { delay: 10 });
  await page.keyboard.press('Enter');

  await expect(taskStatusButton(page)).toBeVisible();
  await focusedTitleHasValue(page, 'ship it now');
});

test('Esc cancels task creation, reverting to a plain block with no task chrome', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('never mind', { delay: 10 });
  await page.keyboard.press('Escape');

  await expect(page.locator('main').getByText('never mind')).not.toBeVisible();
  await expect(taskStatusButton(page)).not.toBeVisible();
});

test('/todo opens the minimal, title-only flow (no tab-through)', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('buy milk', { delay: 10 });
  await page.keyboard.press('Enter');

  await expect(taskStatusButton(page)).toBeVisible();
  await focusedTitleHasValue(page, 'buy milk');
});

// athens.listeners/unfocus is a raw document mousedown listener,
// independent of React - confirmed live it was treating a mouse click
// inside the slash-menu popover as "outside the block" (the popover's own
// Portal-rendered content matched none of its allowlisted selectors),
// clobbering :editing/uid back to nil and force-blurring the just-created
// task's title. Keyboard selection (openTaskCreation's own ArrowDown+Enter)
// never fires mousedown, so it never exercised this path - this test
// specifically drives the menu with a real mouse click instead.
test('mouse-clicking the slash-menu option focuses the new task title, same as keyboard selection', async ({ page }) => {
  const focusedMainEditor = page.locator('main textarea.block-input-textarea:focus');
  if (await focusedMainEditor.count() === 0) {
    await page.locator('main textarea.block-input-textarea:visible').last().click();
  }
  await focusedMainEditor.pressSequentially('/task');
  const sourceId = await focusedMainEditor.getAttribute('id');
  await page.getByText('Task', { exact: true }).last().click();

  await page.waitForFunction((oldId) => {
    const active = document.activeElement as HTMLTextAreaElement | null;
    return active?.classList.contains('block-input-textarea')
      && active.id !== oldId
      && active.closest('[data-task-state="creating"]') !== null;
  }, sourceId, { timeout: 5_000 });
  await expect(page.locator('main [data-task-state="creating"]')).toBeVisible();

  await page.keyboard.type('typed right after a mouse click', { delay: 10 });
  await expect(page.locator('main [data-task-state="creating"] textarea.block-input-textarea'))
    .toHaveValue('typed right after a mouse click');
});

// TaskDatePicker wraps @zag-js/date-picker, whose own default (fixOnBlur:
// true) "fixes" an un-parseable/empty typed value on blur by falling back
// to its internal focusedValue cursor - which defaults to today the
// moment the field mounts with no real selection. This app's own Tab
// handling force-blurs the active field on every Tab press (to trigger
// other fields' blur-driven commits), which was silently promoting that
// internal today-cursor into a real, saved due date - confirmed live, an
// untouched due-date field (still showing the empty mm/dd/yyyy
// placeholder right up until Tab) produced a saved task due today.
test('tabbing past an untouched due-date field leaves the task with no due date', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('no due date should stick', { delay: 10 });

  await tabToCreationStep(page, 'assignee');
  await tabToCreationStep(page, 'tags');
  await tabToCreationStep(page, 'due-date');
  await expect(creationStepInput(page, 'due-date')).toHaveValue('');

  await tabToCreationStep(page, 'priority'); // due date never touched, tabbed straight past
  await page.keyboard.press('Tab'); // priority is the last step - submits
  await expect(taskStatusButton(page)).toBeVisible();

  // The saved view only ever shows a pill for a field with a real value
  // (see the "commit optional tags and priority" test above - "No due
  // date"/"No tags" are never rendered once saved, only during creation),
  // so absence of due-date text there doesn't by itself prove the
  // underlying property is unset. Tab into the real saved editor and read
  // its actual value directly instead.
  await focusedTitleHasValue(page, 'no due date should stick');
  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'assignee')).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'tags')).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(savedStepInput(page, 'due-date')).toBeFocused();
  await expect(savedStepInput(page, 'due-date')).toHaveValue('');
});

// task-creating-el used to bundle the title AND every completed-field
// pill into TaskSurface's single, non-wrapping :title slot instead of the
// purpose-built, wrap-aware :metadata slot task-el (the saved/editing
// side) already used - confirmed live, by the Priority step (the widest
// accumulation of pills) the row visibly overflowed onto a second line
// instead of wrapping cleanly like every earlier step did. Comparing the
// row's own bounding-box height at Due-date (known single-line) against
// Priority (previously broken) catches a regression without hardcoding a
// pixel threshold that would drift with font/theme changes.
test('the creation row stays a single line through every step, including the last (Priority)', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('row should never wrap', { delay: 10 });

  const surface = page.locator('main [data-task-state="creating"]');

  await tabToCreationStep(page, 'assignee');
  await tabToCreationStep(page, 'tags');
  await tabToCreationStep(page, 'due-date');
  const dueDateHeight = (await surface.boundingBox())!.height;

  await tabToCreationStep(page, 'priority');
  const priorityHeight = (await surface.boundingBox())!.height;

  expect(priorityHeight).toBeLessThanOrEqual(dueDateHeight + 4);
});

// assignee-pill used to render a SimpleAvatar (an initials circle)
// directly beside a separate name Badge, 1px apart with no truncation
// handling - confirmed live this read as two garbled/overlapping elements
// under width pressure. Now plain text, matching TaskSurface.stories.tsx's
// own documented metadata-rail design (no avatar).
test('the assignee pill renders as plain text, not a separate avatar element', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('assignee pill should be plain text', { delay: 10 });
  await tabToCreationStep(page, 'assignee');
  await expectDefaultAssignee(page);
  await tabToCreationStep(page, 'tags'); // assignee collapses to its pill

  const surface = page.locator('main [data-task-state="creating"]');
  await expect(surface.getByText('E2E Test', { exact: true })).toBeVisible();
  await expect(surface.locator('.chakra-avatar')).toHaveCount(0);
});

test('Enter on an already-saved task creates a real sibling block, not a child', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('first task', { delay: 10 });
  await page.keyboard.press('Enter');
  await expect(taskStatusButton(page)).toBeVisible();

  // The saved task claims pending focus from its mount lifecycle, so a
  // second Enter has a real title textarea to act on without a click.
  const titleInput = page.locator('textarea.block-input-textarea:focus');
  await titleInput.waitFor();
  await titleInput.evaluate((el: HTMLTextAreaElement) => el.setSelectionRange(el.value.length, el.value.length));
  const previousId = await titleInput.getAttribute('id');

  await titleInput.press('Enter');

  // Same "a real, distinct, empty focused block appeared" check
  // utils.ts's own saveLastBlockAndEnter already relies on elsewhere in
  // this suite - a spurious child would still satisfy a plain "some empty
  // textarea exists" check, so this also confirms it isn't the same node
  // re-rendered in place.
  await page.waitForFunction((oldId) => {
    const active = document.activeElement as HTMLTextAreaElement | null;
    return active?.classList.contains('block-input-textarea')
      && active.id !== oldId
      && active.value === '';
  }, previousId);
});

test('Backspace on an empty saved task title deletes the whole task', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('temporary', { delay: 10 });
  await page.keyboard.press('Enter');
  await expect(taskStatusButton(page)).toBeVisible();

  // Already refocused post-submission (see the previous test's comment).
  const titleInput = page.locator('textarea.block-input-textarea:focus');
  await titleInput.waitFor();
  // Exercise the native editing sequence a user actually performs. `fill('')`
  // synthesizes a framework input event with browser-specific focus/selection
  // behavior and does not test the Backspace boundary we care about.
  await titleInput.press('ControlOrMeta+A');
  await titleInput.press('Backspace');
  await expect(titleInput).toHaveValue('');
  await titleInput.press('Backspace');

  await expect(taskStatusButton(page)).not.toBeVisible();
});

// Same shared madlibs-framework Backspace behavior as Board's config
// sentence (athens.madlibs.stepper's :on-backspace-try-clear/
// :on-backspace-exhausted) - Task's own metadata steps (Assignee/Tags/
// Due date/Priority) had no Backspace story at all before this. Unlike
// Board, there's no new "delete the block" call needed here: once every
// metadata field is empty, Backspace hands focus back to the title,
// whose own existing (unchanged) empty-title Backspace handler - proven
// by the test right above this one - takes it from there.
test('Backspace through empty metadata fields clears the default assignee, then hands focus back to the title', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('a task for metadata backspace', { delay: 10 });

  await tabToCreationStep(page, 'assignee');
  await expectDefaultAssignee(page);

  // Assignee starts with a real (self-assigned-by-default) value -
  // backspaces its displayed text character by character, then the
  // trailing Backspace (now on an empty input) clears it, staying on
  // the assignee step.
  await backspaceFieldToEmpty(page, (p) => creationStepInput(p, 'assignee'));
  await expect(creationStepInput(page, 'assignee')).toHaveValue('');
  await expect(creationStepInput(page, 'assignee')).toBeFocused();
  // Clearing assignee also retriggers this row's own default-assignee-
  // pill recompute, not just the input's own value - the checks above
  // already confirm the field ITSELF has settled, but confirmed live
  // that firing the next walk-back-triggering Backspace immediately
  // after (Playwright's keystrokes land far faster back-to-back than any
  // real typist's) could still race that wider re-render and land
  // nowhere. A real user's own inter-key latency never gets close to
  // this.
  await page.waitForTimeout(200);

  // Tags/Due date/Priority were never touched - nothing left to clear
  // anywhere in metadata, so this Backspace hands focus back to the
  // title instead.
  await page.keyboard.press('Backspace');
  const titleInput = page.locator('main [data-task-state="creating"] textarea.block-input-textarea:focus');
  await expect(titleInput).toBeVisible();
  await expect(titleInput).toHaveValue('a task for metadata backspace');

  // The title's own existing empty-backspace-deletes-the-task behavior
  // is untouched by any of this.
  await titleInput.press('ControlOrMeta+A');
  await titleInput.press('Backspace');
  await expect(titleInput).toHaveValue('');
  await titleInput.press('Backspace');

  await expect(taskStatusButton(page)).not.toBeVisible();
});

test('rapid keyboard creation produces five distinct tasks without timing gaps', async ({ page }) => {
  for (let index = 0; index < 5; index += 1) {
    await openTaskCreation(page, 'todo');
    const title = `rapid task ${index + 1}`;
    await page.keyboard.type(title);
    await page.keyboard.press('Enter');
    await focusedTitleHasValue(page, title);
    if (index < 4) {
      const current = page.locator('textarea.block-input-textarea:focus');
      const currentId = await current.getAttribute('id');
      await current.press('Enter');
      await page.waitForFunction((oldId) => {
        const active = document.activeElement as HTMLTextAreaElement | null;
        return active?.classList.contains('block-input-textarea')
          && active.id !== oldId
          && active.value === '';
      }, currentId);
    }
  }
  await expect(taskStatusButton(page)).toHaveCount(5);
});

test('task surface has no automatically detectable accessibility violations', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('accessible task');
  await page.keyboard.press('Enter');
  await focusedTitleHasValue(page, 'accessible task');

  const results = await new AxeBuilder({ page }).include('[data-task-surface="inline"]').analyze();
  expect(results.violations).toEqual([]);
});

test('task creation remains complete with reduced motion requested', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('reduced motion task');
  await page.keyboard.press('Enter');
  await focusedTitleHasValue(page, 'reduced motion task');
});

test('the tags suggestion dropdown is not clipped by an ancestor', async ({ page }) => {
  // Seed a known tag first (find-all-known-tags/
  // TaskTagsInput's own knownTags prop needs a real existing tag to
  // suggest against. A second sibling on this same disposable page is the
  // repro target, so afterEach has exactly one owned page to clean up even
  // when the test fails.
  await openTaskCreation(page, 'task');
  await page.keyboard.type('seed task', { delay: 10 });
  await tabToCreationStep(page, 'assignee');
  await expectDefaultAssignee(page);
  await tabToCreationStep(page, 'tags');
  await page.keyboard.type('google,', { delay: 20 });
  await expect(page.locator('[id^="task-creating-tags-"]').getByText('google', { exact: true })).toBeVisible();
  await page.keyboard.press('Enter');
  await expect(taskStatusButton(page)).toBeVisible();

  // Create a sibling on the same page. The old two-page setup leaked its
  // seed page whenever this test failed, contaminating every later run.
  const seedTitle = page.locator('textarea.block-input-textarea:focus');
  const seedTitleId = await seedTitle.getAttribute('id');
  await seedTitle.press('Enter');
  await page.waitForFunction((oldId) => {
    const active = document.activeElement as HTMLTextAreaElement | null;
    return active?.classList.contains('block-input-textarea')
      && active.id !== oldId
      && active.value === '';
  }, seedTitleId);
  await openTaskCreation(page, 'task');
  await page.keyboard.type('repro task', { delay: 10 });
  await tabToCreationStep(page, 'assignee');
  await expectDefaultAssignee(page);
  await tabToCreationStep(page, 'tags');
  await page.keyboard.type('go', { delay: 30 });

  // Not scoped to `main` - the fix portals the suggestion box to
  // document.body specifically so it's no longer a descendant of main's
  // own clipping ancestor at all.
  const suggestion = page.locator('div', { hasText: 'google' }).last();
  await suggestion.waitFor();

  // Same ancestor-walk clipping check behavior/run-differential.mjs's own
  // geometrySanity() uses for its "clipped-outline" category (see
  // clippedOutlineTolerancePx there) - generalized here to the
  // suggestion's own box rather than an outline's paint expansion, since
  // TaskTagsInput's dropdown is a plain position:absolute Box nested
  // inside the block's own DOM tree (not a portal), so it's just as
  // exposed to a clipping ancestor as an outline is.
  const clippedPx = await suggestion.evaluate((el) => {
    const clipOverflowValues = new Set(['hidden', 'clip', 'scroll', 'auto']);
    const rect = el.getBoundingClientRect();
    let maxClip = 0;
    for (let ancestor = el.parentElement; ancestor; ancestor = ancestor.parentElement) {
      const style = getComputedStyle(ancestor);
      const clipsY = clipOverflowValues.has(style.overflowY);
      const clipsX = clipOverflowValues.has(style.overflowX);
      if (!clipsX && !clipsY) continue;
      const ancestorRect = ancestor.getBoundingClientRect();
      if (clipsY) {
        maxClip = Math.max(maxClip, rect.bottom - ancestorRect.bottom, ancestorRect.top - rect.top);
      }
      if (clipsX) {
        maxClip = Math.max(maxClip, rect.right - ancestorRect.right, ancestorRect.left - rect.left);
      }
    }
    return maxClip;
  });

  expect(clippedPx).toBeLessThanOrEqual(1);
});

test('the tags input has real horizontal padding, not variant="flushed"\'s zeroed px', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('padding test', { delay: 10 });
  await tabToCreationStep(page, 'assignee');
  await expectDefaultAssignee(page);
  await tabToCreationStep(page, 'tags');

  const tagsInput = page.locator('[id^="task-creating-tags-"]').locator('input');
  await tagsInput.waitFor();
  const paddingLeft = await tagsInput.evaluate((el) => parseFloat(getComputedStyle(el).paddingLeft));
  // Chakra's own "flushed" Input variant recipe sets px: "0" explicitly -
  // confirmed by reading @chakra-ui/react's input.js recipe directly - so
  // an un-overridden flushed Input has exactly 0px here, which is what
  // put the first typed character right against the field's own edge.
  expect(paddingLeft).toBeGreaterThan(4);
});

// A real task's own :block/string is deliberately blank (title/status
// live in properties instead) - turning the :tasks flag off used to fall
// through to the plain :default renderer, which only ever reads
// :block/string, so a real task simply disappeared instead of degrading
// to the old pre-Tasks checkbox experience. athens.types.dispatcher now
// routes a disabled task block to a dedicated legacy fallback
// (athens.types.tasks.view.legacy) that reads the real properties
// instead. The dispatch is driven by a re-frame subscription
// (:feature-flags) already keyed for remount on every renderer call site,
// so no code-side reactivity gap should be at play once :auth/instance-
// features itself actually changes in this page's app-db - the wrinkle
// is getting it to change at all, see below.
test('turning the tasks flag off shows the legacy checkbox for a real task, not a blank block', async ({ page }) => {
  await openTaskCreation(page, 'todo');
  await page.keyboard.type('survives flag off');
  await page.keyboard.press('Enter');
  await expect(page.locator('main [data-task-state="saved"]')).toBeVisible();
  const pageTitle = await page.locator(pageTitleLocator).innerText();

  const reopenPage = async () => {
    // :auth/instance-features only updates in an already-booted page via
    // the :on-success handler of an in-app dispatch (e.g. the Settings
    // toggle) - a bare page.request.patch bypasses re-frame entirely,
    // confirmed live this leaves an already-open page's app-db unaware of
    // the flip. A full page.reload() does pick up the new server value
    // (a fresh boot re-fetches it) but confirmed live that re-navigating
    // to this page's own uid-based URL before the WS handshake + graph
    // rehydration finish can transiently 404 - the router resolves once,
    // early, not reactively as the graph fills back in. Going back through
    // waitForBoot + a real search navigation (the same path createPage
    // itself already uses) sidesteps this entirely - by the time the
    // search result is clickable, the graph is genuinely ready.
    await waitForBoot(page);
    await inputInAthena(page, pageTitle);
    await Promise.all([
      page.press('[placeholder="Find or Create Page"]', 'Enter'),
      page.waitForNavigation(),
    ]);
    await waitForPageNavigation(page, pageTitle);
    // The search dialog's own backdrop can still be mid-close here and
    // intercept the next click - confirmed live (other specs never hit
    // this because none of them re-navigate via search mid-test the way
    // this one does). Wait for it to actually leave the DOM.
    await page.locator('[data-part="backdrop"]').waitFor({ state: 'hidden' }).catch(() => {});
  };

  const offResponse = await page.request.patch('/api/v1/admin/features', {
    headers: { 'X-Requested-With': 'XMLHttpRequest' },
    data: { tasks: false },
  });
  expect(offResponse.ok()).toBeTruthy();
  await reopenPage();

  // The rich task surface is gone entirely (no more "Edit status" menu
  // trigger, no more [data-task-state] surface), but the real content
  // survives as plain text plus a bare checkbox - not a blank block.
  await expect(page.locator('main [data-task-state]')).toHaveCount(0);
  await expect(page.locator('main').getByRole('button', { name: 'Edit status' })).toHaveCount(0);
  await expect(page.locator('main').getByText('survives flag off', { exact: true })).toBeVisible();
  const legacyCheckbox = page.locator('main').getByRole('checkbox');
  await expect(legacyCheckbox).toBeVisible();
  await expect(legacyCheckbox).not.toBeChecked();

  // The legacy checkbox writes to the same real :task/status property the
  // rich UI reads - not a parallel/dead state - and flipping the flag
  // back on shows exactly one status control, not a duplicate (the exact
  // stale-string double-render regression this design exists to avoid).
  // Chakra's checkbox is a visually-hidden 1x1px real <input> (sr-only
  // technique) plus a separate visible control div - Ark UI's own
  // interaction state machine is wired to that visible control/label, not
  // the raw input (confirmed live: a forced click directly on the input
  // never flipped state at all). Click the visible control, the same
  // element a real user's mouse actually lands on; keep assertions on the
  // semantic checkbox role.
  await page.locator('main [data-part="control"]').first().click();
  await expect(legacyCheckbox).toBeChecked();

  const onResponse = await page.request.patch('/api/v1/admin/features', {
    headers: { 'X-Requested-With': 'XMLHttpRequest' },
    data: { tasks: true },
  });
  expect(onResponse.ok()).toBeTruthy();
  await reopenPage();

  await expect(page.locator('main').getByRole('button', { name: /current status Done/ })).toBeVisible();
  await expect(page.locator('main').getByRole('checkbox')).toHaveCount(0);
});

// The one remaining gap BETA_COMPLETION_ROADMAP.md's Tasks entry calls out
// by name: "the legacy migration against a fixture graph" - a real,
// pre-existing {{[[TODO]]}}/{{[[DONE]]}} block, converted to a task via the
// "Convert to Task" block-context-menu item
// (athens.types.tasks.handlers/convert-block-to-task!, shared with /task and
// /todo but exercised here through its other real entry point), must strip
// the raw markup into a clean title and set the matching status - not copy
// the markup verbatim into the title (the original bug this whole
// conversion path exists to prevent, per convert-block-to-task!'s own
// docstring).
const openBlockContextMenu = async (page: Page) => {
  await page.click('.block-body >> nth=0 >> [aria-label="Block anchor"]', { button: 'right' });
  await page.getByText('Convert to Task', { exact: true }).waitFor();
};

test('converting a legacy {{[[TODO]]}} block strips the markup and sets To Do status', async ({ page }) => {
  await saveLastBlockAndEnter(page, '{{[[TODO]]}} water the plants');
  await openBlockContextMenu(page);
  await page.getByText('Convert to Task', { exact: true }).click();

  const surface = page.locator('main [data-task-state="saved"]');
  await expect(surface.getByRole('button', { name: /current status To Do/ })).toBeVisible();
  await expect(surface.getByText('water the plants', { exact: true })).toBeVisible();
  await expect(surface.getByText('TODO', { exact: false })).toHaveCount(0);
});

test('converting a legacy {{[[DONE]]}} block strips the markup and sets Done status', async ({ page }) => {
  await saveLastBlockAndEnter(page, '{{[[DONE]]}} pay rent');
  await openBlockContextMenu(page);
  await page.getByText('Convert to Task', { exact: true }).click();

  const surface = page.locator('main [data-task-state="saved"]');
  await expect(surface.getByRole('button', { name: /current status Done/ })).toBeVisible();
  await expect(surface.getByText('pay rent', { exact: true })).toBeVisible();
  await expect(surface.getByText('DONE', { exact: false })).toHaveCount(0);
});

test('converting a plain block with no legacy marker defaults to To Do, titled with its own text', async ({ page }) => {
  await saveLastBlockAndEnter(page, 'ordinary block, never a checkbox');
  await openBlockContextMenu(page);
  await page.getByText('Convert to Task', { exact: true }).click();

  const surface = page.locator('main [data-task-state="saved"]');
  await expect(surface.getByRole('button', { name: /current status To Do/ })).toBeVisible();
  await expect(surface.getByText('ordinary block, never a checkbox', { exact: true })).toBeVisible();
});
