import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage, saveLastBlockAndEnter, inputInAthena, waitForPageNavigation } from './utils';

// BETA_COMPLETION_ROADMAP.md's Comments entry named one real remaining
// gap: only one thread per block was ever possible
// (athens.views.comments.core's old get-comment-thread-uid, a
// single-value property lookup). A thread was already a real, nested,
// entity-typed block underneath that one property slot - this suite
// covers the redesign that lets a block hold several independent
// threads, stacked as independently-expandable disclosures, reusing the
// exact same compose-box flow for both the very-first-thread case and
// the explicit "+ Start new thread" action. The trickier on-demand
// legacy-single-thread-block reshape is unit-tested directly
// (test/athens/views/comments/core_test.cljs) against a real fixture
// graph - this suite covers the real, UI-driven flows only.

test.beforeEach(async ({ page }) => {
  await waitForBoot(page);
  // Comments is an instance-wide flag (default off) - same admin API
  // pattern the other beta-feature suites already use.
  const response = await page.request.patch('/api/v1/admin/features', {
    headers: { 'X-Requested-With': 'XMLHttpRequest' },
    data: { comments: true },
  });
  expect(response.ok()).toBeTruthy();
  await createPage(page, 'comments-e2e-' + Date.now());
  await saveLastBlockAndEnter(page, 'a block worth commenting on');
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

const firstBullet = (page: Page) => page.locator('.block-body >> nth=0 >> [aria-label="Block anchor"]');

const openAddComment = async (page: Page) => {
  await firstBullet(page).click({ button: 'right' });
  const addComment = page.getByText('Add comment', { exact: true });
  // The context menu is Portal-rendered (ContextMenuContext.tsx) - wait
  // for it to actually be present/interactive before clicking, rather
  // than racing its mount/animation.
  await addComment.waitFor();
  await addComment.click();
};

// A collapsed thread's disclosure now previews the last comment's text
// (finding #1 of the design review - collapsed threads used to be
// indistinguishable from each other), so a short comment's exact text
// can appear twice: once as that preview, once as the real rendered
// comment. Scope to the actual parsed-comment markup (span.block, the
// same convention tasks.spec.ts already uses for note content) so
// assertions target the real comment, not its disclosure preview.
const commentContent = (page: Page, text: string) =>
  page.locator('main span.block:visible').filter({ hasText: text });

const writeComment = async (page: Page, text: string) => {
  const composeBox = page.locator('main textarea.block-input-textarea:focus');
  await composeBox.waitFor();
  // A small per-keystroke delay is this codebase's established e2e
  // convention for typing into a real block-editor textarea (see
  // tasks.spec.ts's own page.keyboard.type(..., { delay: 10 }) calls) -
  // confirmed live that 0-delay pressSequentially can outrun the
  // controlled-input update cycle shared by every block editor
  // (comments' compose box included) and drop characters.
  await composeBox.pressSequentially(text, { delay: 10 });
  await page.keyboard.press('Enter');
};

test('"Add comment" starts a real first thread', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'first thread, first comment');

  await expect(page.locator('main').getByText('1 comment', { exact: true })).toBeVisible();
  await expect(commentContent(page, 'first thread, first comment')).toBeVisible();
  // Only one thread exists yet - the "+ Start new thread" affordance
  // only appears once a real thread already does.
  await expect(page.locator('main').getByText('+ Start new thread', { exact: true })).toBeVisible();
});

test('"+ Start new thread" creates a real, independent second thread', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'thread one, comment one');

  await page.locator('main').getByText('+ Start new thread', { exact: true }).click();
  await writeComment(page, 'thread two, comment one');

  // Two separate "1 comment" disclosures - not one thread with two
  // comments merged together.
  await expect(page.locator('main').getByText('1 comment', { exact: true })).toHaveCount(2);
  await expect(commentContent(page, 'thread one, comment one')).toBeVisible();
  await expect(commentContent(page, 'thread two, comment one')).toBeVisible();

  // Collapsing thread one leaves thread two's own comment still visible -
  // proves they're independently expandable, not one shared panel.
  await page.locator('main').getByText('1 comment', { exact: true }).first().click();
  await expect(commentContent(page, 'thread one, comment one')).not.toBeVisible();
  await expect(commentContent(page, 'thread two, comment one')).toBeVisible();
});

test('a second thread survives a page reload as a real, persisted, independent thread', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'persisted thread one');
  await page.locator('main').getByText('+ Start new thread', { exact: true }).click();
  await writeComment(page, 'persisted thread two');

  const pageTitle = await page.locator('h1.page-title').first().innerText();
  // A bare page.reload() races the app's WS handshake + DataScript
  // rehydration against router resolution and can transiently 404 -
  // confirmed live earlier this session (tasks.spec.ts's own
  // "turning the tasks flag off..." test hit the identical race).
  // waitForBoot + a real search re-navigation (the same path createPage
  // itself uses) sidesteps it - by the time the search result is
  // clickable, the graph is genuinely ready.
  await waitForBoot(page);
  await inputInAthena(page, pageTitle);
  await Promise.all([
    page.press('[placeholder="Find or Create Page"]', 'Enter'),
    page.waitForNavigation(),
  ]);
  await waitForPageNavigation(page, pageTitle);

  await expect(page.locator('main').getByText('1 comment', { exact: true })).toHaveCount(2);
});

// The block-level marker that discussion exists, and the display
// preference that governs whether the conversation itself is shown.
// These are deliberately separate concerns: turning comments off used to
// make a block with an active thread completely indistinguishable from
// one without - no count, no dot, no trace - and the preference silently
// reset to on with every reload because it lived outside :athens/persist.

const commentChip = (page: Page) => page.locator('main .comment-chip');
const commentsToggle = (page: Page) => page.getByRole('button', { name: /comments$/i }).first();

test('a block with discussion is marked, and stays marked when comments are hidden', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'the chip should survive hiding');

  // The marker states the count and the unresolved state in its
  // accessible name, so the gold dot is never the only carrier of it.
  await expect(commentChip(page)).toHaveAttribute('aria-label', '1 comment, unresolved');

  await commentsToggle(page).click();

  // The conversation goes away...
  await expect(page.locator('main').getByText('1 comment', { exact: true })).toHaveCount(0);
  // ...but the fact that there IS one must not.
  await expect(commentChip(page)).toBeVisible();

  // And the marker is the way back to it.
  await commentChip(page).click();
  await expect(page.locator('main').getByText('1 comment', { exact: true })).toBeVisible();
});

test('the hide-comments preference survives a reload', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'preference persistence');
  await commentsToggle(page).click();
  await expect(page.locator('main').getByText('1 comment', { exact: true })).toHaveCount(0);

  const pageTitle = await page.locator('h1.page-title').first().innerText();
  await waitForBoot(page);
  await inputInAthena(page, pageTitle);
  await Promise.all([
    page.press('[placeholder="Find or Create Page"]', 'Enter'),
    page.waitForNavigation(),
  ]);
  await waitForPageNavigation(page, pageTitle);

  // Still hidden. This lived at the root of app-db before, so it reset
  // to "shown" on every single reload with no indication why.
  await expect(page.locator('main').getByText('1 comment', { exact: true })).toHaveCount(0);
  await expect(commentChip(page)).toBeVisible();

  // Put it back, so this test doesn't leak a hidden-comments preference
  // into whatever runs next against the same browser profile.
  await commentsToggle(page).click();
});

test('a comment is attributed to the real account, not the legacy browser name', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'attribution check');

  // A thread records its members/subscribers by display name, and
  // notifying a name creates that user's page. Authorship used to be
  // taken from :username - the legacy per-browser localStorage name,
  // randomly assigned from the greek pantheon and never synced to the
  // real account - so commenting recorded, notified, and thereby created
  // pages for people who do not exist. Asserting on the set of @pages in
  // the graph catches that directly: there must be exactly one, and it
  // must be the signed-in account.
  const userPages = await page.evaluate(() =>
    (window as unknown as { __ATHENS_BEHAVIOR__: { snapshot: (p: string) => { title?: string }[] } })
      .__ATHENS_BEHAVIOR__.snapshot('@').map((p) => p.title));

  expect(userPages).toEqual(['@E2E Test']);
});
