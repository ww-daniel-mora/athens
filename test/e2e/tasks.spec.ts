import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage, lastBlockSelector, saveLastBlock } from './utils';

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

// For a task that ISN'T freshly created this same tick (e.g. one converted
// by the legacy migration during boot) - nothing has refocused its title,
// so it renders normally as span.block, unambiguously.
const savedTitle = (page: Page, text: string, exact = false) =>
  page.locator('main').locator('span.block', { hasText: exact ? new RegExp(`^${text}$`) : text });

// Opens the /task or /todo inline creation flow on the page's one empty
// block. textarea_keydown.cljs's slash-options captions are exactly
// "Task"/"Todo" - typing "/word" filters the slash menu down to that single
// match, ArrowDown highlights it, Enter selects it (the same interaction
// this session's own throwaway verification scripts already proved works
// live against this exact menu). task-creating-el's component-did-mount
// then focuses the title field itself (focus-step! block-uid :title), so
// the very next keystroke types straight into the title - no extra click.
const openTaskCreation = async (page: Page, slash: 'task' | 'todo') => {
  await page.click(lastBlockSelector);
  await page.keyboard.type('/' + slash, { delay: 20 });
  await page.waitForTimeout(200);
  await page.keyboard.press('ArrowDown');
  await page.waitForTimeout(100);
  await page.keyboard.press('Enter');
  await page.locator('textarea.block-input-textarea:focus').waitFor();
  // focus-step!'s own retry-across-animation-frames effect can refocus a
  // second time shortly after the :focus pseudo-class first flips true -
  // confirmed live this drops the very first keystroke typed immediately
  // after this wait. Give it a moment to settle before typing.
  await page.waitForTimeout(150);
};

test('task creation tabs through Title -> Assignee -> Tags -> Due date -> Priority, each field collapsing to a pill once tabbed past', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('write the roadmap doc', { delay: 10 });

  await page.keyboard.press('Tab'); // title -> assignee (now active)
  // The assignee combobox needs a beat after mounting to auto-highlight its
  // first option before a blur/Tab can commit it - confirmed live that
  // back-to-back Tabs with no gap leave assignee genuinely unset instead.
  await page.waitForTimeout(200);
  await page.keyboard.press('Tab'); // assignee -> tags
  // Confirmed live: tabbing past an untouched assignee combobox commits its
  // currently-highlighted option (the signed-in user, listed first), not a
  // literal "Unassigned" pill - Ark UI's combobox commits the highlighted
  // item on blur/Tab, the same as typeahead-select-on-blur elsewhere in this
  // app. "Unassigned" is a real, selectable option (task-assignee-view's own
  // docstring), just not what an un-interacted Tab lands on. Scoped to
  // .chakra-badge (field-pill's own class) - a bare getByText also matches
  // the combobox's own (closed, hidden) listbox item carrying the same text,
  // confirmed live.
  await expect(page.locator('main').locator('.chakra-badge', { hasText: 'E2E Test' })).toBeVisible();

  await page.keyboard.press('Tab'); // tags -> due date; tags left empty, collapses to its pill
  await expect(page.locator('main').getByText('No tags', { exact: true })).toBeVisible();

  await page.keyboard.press('Tab'); // due date -> priority; due date left unset, collapses to its pill
  await expect(page.locator('main').getByText('No due date', { exact: true })).toBeVisible();

  await page.keyboard.press('Tab'); // priority is the last step - Tab here submits (finish!)
  await expect(taskStatusButton(page)).toBeVisible();
  await focusedTitleHasValue(page, 'write the roadmap doc');
});

test('Shift+Tab steps backward through the creation flow', async ({ page }) => {
  await openTaskCreation(page, 'task');
  await page.keyboard.type('shift tab test', { delay: 10 });

  await page.keyboard.press('Tab'); // title -> assignee
  await page.waitForTimeout(200);
  await page.keyboard.press('Tab'); // assignee -> tags
  await page.waitForTimeout(200);
  await page.keyboard.press('Tab'); // tags -> due date
  await page.waitForTimeout(200);

  // step-wrapper-id (view.cljs) is "task-creating-<step>-<uid>" - only the
  // currently-*active* step renders with this id; a step tabbed past
  // collapses to a pill instead (no such id at all). due-date should be
  // active here, tags should not.
  await expect(page.locator('[id^="task-creating-due-date-"]')).toBeVisible();

  await page.keyboard.press('Shift+Tab'); // due date -> back to tags
  await page.waitForTimeout(200);

  await expect(page.locator('[id^="task-creating-tags-"]')).toBeVisible();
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

  // finish! (task-creating-el) already re-focuses the title's own textarea
  // right after submission (see its docstring - a deliberate 50ms-deferred
  // :editing/uid redispatch, so a second Enter has something real to act
  // on) - no click needed to get back into it.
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
  await titleInput.fill('');
  await titleInput.press('Backspace');

  await expect(taskStatusButton(page)).not.toBeVisible();
});

test('a legacy {{[[TODO]]}} block becomes a real task on the next boot', async ({ page }) => {
  // :tasks.migrate/run-once (athens.types.tasks.migrate) runs unconditionally
  // on every :boot/ready, regardless of the :tasks flag - it's what converts
  // real production content left over from before Tasks/Todo were unified.
  const pageTitle = await page.locator('h1.page-title .block').innerText();

  // saveLastBlock (not a hand-rolled click+fill+ArrowUp+timeout) - confirmed
  // live this matters here specifically: a flat timeout let the test
  // proceed before the block was actually server-persisted, so the content
  // was simply gone after the reboot below (goto('/') tears down the whole
  // SPA and re-fetches fresh from the backend - anything not yet round-
  // tripped through the websocket never makes it). saveLastBlock's own
  // waitForPersistedBlock+waitForRemoteIdle guarantee it actually landed
  // server-side first.
  await saveLastBlock(page, '{{[[TODO]]}} buy milk');

  // page.reload() specifically (a hard reload of a /page/<uid> deep link)
  // was confirmed live to 404 on this backend even for an entirely
  // unrelated, un-migrated page - a separate, pre-existing issue with
  // uid-route resolution on cold boot, not something this test is
  // responsible for. Sidestepped rather than worked around: goto the root
  // (still a full fresh boot - re-runs :tasks.migrate/run-once exactly like
  // any other cold load) and navigate back to this same page by title
  // (#/page-t/, the title-based route - see router.cljs's :page-by-title)
  // instead of by its uid.
  await page.goto('/');
  await page.waitForSelector('[data-athens-ready="true"]');
  // Setting window.location.hash directly (rather than a real click) was
  // confirmed live to leave whatever "/" itself renders still mounted
  // underneath - main ended up with 7 stray "Edit status" buttons from
  // unrelated tasks accumulated on this shared dev backend. createPage
  // drives the same real "Find or Create a Page" search UI every other
  // navigation in this suite uses; searching an already-existing title
  // finds and navigates to it rather than creating a duplicate.
  await createPage(page, pageTitle);

  // :tasks.migrate/run-once's own conversion (handlers/convert-block-to-task!)
  // is itself several sequential re-frame dispatches, processed after
  // :boot/ready's own dispatch-n - data-athens-ready alone doesn't guarantee
  // the migration has finished converting yet, so give it more room than the
  // default 5s before treating "no task yet" as a real failure.
  await expect(taskStatusButton(page)).toBeVisible({ timeout: 15000 });
  await expect(savedTitle(page, 'buy milk', true)).toBeVisible();
  await expect(page.locator('main').getByText('{{[[TODO]]}}')).not.toBeVisible();
});

test('the tags suggestion dropdown is not clipped by an ancestor', async ({ page }) => {
  // Seed a known tag on its own page first (find-all-known-tags/
  // TaskTagsInput's own knownTags prop needs a real existing tag to
  // suggest against - it's graph-wide, not page-scoped, so this doesn't
  // need to be the same page the repro happens on). Two separate pages
  // (not two tasks stacked on one page via sibling-creation) - simpler,
  // and avoids task-el's hidden tmp-description-uid placeholder editor
  // (also block-input-textarea-classed) making `last()` ambiguous once a
  // second task exists on the same page.
  await openTaskCreation(page, 'task');
  await page.keyboard.type('seed task', { delay: 10 });
  await page.keyboard.press('Tab'); // title -> assignee
  await page.waitForTimeout(200);
  await page.keyboard.press('Tab'); // assignee -> tags
  await page.waitForTimeout(200);
  await page.keyboard.type('google,', { delay: 20 });
  await page.waitForTimeout(200);
  await page.keyboard.press('Enter');
  await expect(taskStatusButton(page)).toBeVisible();

  // finish! left the seed task's title refocused (its own deliberate
  // design - see the second-Enter test's comment) - confirmed live this
  // silently broke createPage's own search-input fill below (the field
  // never actually got the typed text while an unrelated textarea still
  // held focus, so it never navigated: the "repro task" typing that
  // follows landed back on THIS page instead). Blur it first, same as
  // deleteCurrentPage's own "dismiss lingering UI state before the next
  // navigation" precedent.
  await page.keyboard.press('Escape');
  await createPage(page, 'tags-clip-repro-' + Date.now());
  await openTaskCreation(page, 'task');
  await page.keyboard.type('repro task', { delay: 10 });
  await page.keyboard.press('Tab');
  await page.waitForTimeout(200);
  await page.keyboard.press('Tab'); // to tags
  await page.waitForTimeout(200);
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
  await page.keyboard.press('Tab'); // title -> assignee
  await page.waitForTimeout(200);
  await page.keyboard.press('Tab'); // assignee -> tags
  await page.waitForTimeout(200);

  const tagsInput = page.locator('[id^="task-creating-tags-"]').locator('input');
  await tagsInput.waitFor();
  const paddingLeft = await tagsInput.evaluate((el) => parseFloat(getComputedStyle(el).paddingLeft));
  // Chakra's own "flushed" Input variant recipe sets px: "0" explicitly -
  // confirmed by reading @chakra-ui/react's input.js recipe directly - so
  // an un-overridden flushed Input has exactly 0px here, which is what
  // put the first typed character right against the field's own edge.
  expect(paddingLeft).toBeGreaterThan(4);
});
