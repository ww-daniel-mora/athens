import { expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage } from './utils';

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
  expect(page.locator('textarea.block-input-textarea:focus')).toHaveValue(text);

const creationStepInput = (page: Page, step: string) =>
  page.locator(`[id^="task-creating-${step}-"]`).locator('input');

const tabToCreationStep = async (page: Page, step: string) => {
  await page.keyboard.press('Tab');
  await expect(creationStepInput(page, step)).toBeFocused();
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
