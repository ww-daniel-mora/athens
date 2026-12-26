import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage, saveLastBlockAndEnter, inputInAthena, waitForPageNavigation, waitForRemoteIdle, bootWithFeatures } from './utils';
import { visitPage, waitForStableLayout } from './state-utils';

// A block can hold several independent
// threads, stacked as independently-expandable disclosures, reusing the
// exact same compose-box flow for both the very-first-thread case and
// the explicit "+ Start new thread" action. The trickier on-demand
// legacy-single-thread-block reshape is unit-tested directly
// (test/athens/views/comments/core_test.cljs) against a real fixture
// graph - this suite covers the real, UI-driven flows only.

test.beforeEach(async ({ page }) => {
  // Boot once to establish the session the admin API needs, set the
  // flag, then boot AGAIN so the client actually picks it up.
  //
  // The second boot is not belt-and-braces. Instance features reach the
  // client exactly once, on /auth/session at boot
  // (athens.events.auth/:auth/session-checked); an out-of-band PATCH
  // does not push to a running client, and createPage below is an
  // in-app navigation, not a reload. So the original single-boot version
  // of this hook enabled the flag strictly after the app had already
  // read it, and only worked because :comments happened to be left
  // enabled in SecureStore by an earlier run - it silently depended on
  // exactly the leak the afterEach below now cleans up.
  await bootWithFeatures(page, { comments: true });
  await createPage(page, 'comments-e2e-' + Date.now());
  await saveLastBlockAndEnter(page, 'a block worth commenting on');
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

const firstBullet = (page: Page) => page.locator('.block-body >> nth=0 >> [aria-label="Block anchor"]');

// The comment surface renders in two places depending on viewport width -
// inline beneath its block when narrow, in the margin rail when there is
// room for one - so everything below targets the panel's own stable
// class rather than whichever ancestor it currently sits under.
const commentsPanel = (page: Page) => page.locator('.comments-panel');

const openAddComment = async (page: Page) => {
  await firstBullet(page).click({ button: 'right' });
  const addComment = page.getByText('Add comment', { exact: true });
  // The context menu is Portal-rendered (ContextMenuContext.tsx) - wait
  // for it to actually be present/interactive before clicking, rather
  // than racing its mount/animation.
  await addComment.waitFor();
  await addComment.click();
};

// A collapsed thread's disclosure previews the last comment's text,
// so a short comment's exact text
// can appear twice: once as that preview, once as the real rendered
// comment. Scope to the actual parsed-comment markup (span.block) so
// assertions target the real comment, not its disclosure preview.
const commentContent = (page: Page, text: string) =>
  commentsPanel(page).locator('span.block:visible').filter({ hasText: text });

const writeComment = async (page: Page, text: string) => {
  const composeBox = commentsPanel(page).locator('textarea.block-input-textarea:focus');
  await composeBox.waitFor();
  // Without a delay, typing can outrun a block editor's updates and drop
  // characters.
  await composeBox.pressSequentially(text, { delay: 10 });
  await page.keyboard.press('Enter');
};

test('"Add comment" starts a real first thread', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'first thread, first comment');

  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toBeVisible();
  await expect(commentContent(page, 'first thread, first comment')).toBeVisible();
  // Only one thread exists yet - the "+ Start new thread" affordance
  // only appears once a real thread already does.
  await expect(commentsPanel(page).getByText('+ Start new thread', { exact: true })).toBeVisible();
});

test('"+ Start new thread" creates a real, independent second thread', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'thread one, comment one');

  await commentsPanel(page).getByText('+ Start new thread', { exact: true }).click();
  await writeComment(page, 'thread two, comment one');

  // Two separate "1 comment" disclosures - not one thread with two
  // comments merged together.
  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toHaveCount(2);
  await expect(commentContent(page, 'thread one, comment one')).toBeVisible();
  await expect(commentContent(page, 'thread two, comment one')).toBeVisible();

  // Collapsing thread one leaves thread two's own comment still visible -
  // proves they're independently expandable, not one shared panel.
  await commentsPanel(page).getByText('1 comment', { exact: true }).first().click();
  await expect(commentContent(page, 'thread one, comment one')).not.toBeVisible();
  await expect(commentContent(page, 'thread two, comment one')).toBeVisible();
});

test('a second thread survives a page reload as a real, persisted, independent thread', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'persisted thread one');
  await commentsPanel(page).getByText('+ Start new thread', { exact: true }).click();
  await writeComment(page, 'persisted thread two');

  const pageTitle = await page.locator('h1.page-title').first().innerText();
  // A bare page.reload() races the app's WS handshake + DataScript
  // rehydration against router resolution and can transiently 404.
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

  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toHaveCount(2);
});

// The block-level marker that discussion exists, and the display
// preference that governs whether the conversation itself is shown.
// These are deliberately separate concerns: turning comments off used to
// make a block with an active thread completely indistinguishable from
// one without - no count, no dot, no trace - and the preference silently
// reset to on with every reload because it lived outside :athens/persist.

const commentChip = (page: Page) => page.locator('main .comment-chip');
// Below 900px the toolbar folds its secondary actions, this one included,
// into an overflow menu (AppToolbar.tsx).
const toggleComments = async (page: Page) => {
  if (page.viewportSize()!.width >= 900) {
    await page.getByRole('button', { name: /comments$/i }).first().click();
    return;
  }
  await page.locator('.toolbar').getByRole('button', { name: /^(Menu|More)$/ }).click();
  await page.getByRole('menuitem', { name: /comments$/i }).click();
};

// Titles of the person pages in the graph. Other specs on the same backend
// create some (a second account, say), so tests compare before and after.
const userPageTitles = (page: Page) => page.evaluate(() =>
  (window as unknown as { __ATHENS_BEHAVIOR__: { snapshot: (p: string) => { title?: string }[] } })
    .__ATHENS_BEHAVIOR__.snapshot('@').map((p) => p.title));

test('a block with discussion is marked, and stays marked when comments are hidden', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'the chip should survive hiding');

  // The marker states the count and the unresolved state in its
  // accessible name, so the gold dot is never the only carrier of it.
  await expect(commentChip(page)).toHaveAttribute('aria-label', '1 comment, unresolved');

  await toggleComments(page);

  // The conversation goes away...
  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toHaveCount(0);
  // ...but the fact that there IS one must not.
  await expect(commentChip(page)).toBeVisible();

  // And the marker is the way back to it.
  await commentChip(page).click();
  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toBeVisible();
});

test('the hide-comments preference survives a reload', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'preference persistence');
  await toggleComments(page);
  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toHaveCount(0);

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
  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toHaveCount(0);
  await expect(commentChip(page)).toBeVisible();

  // Put it back, so this test doesn't leak a hidden-comments preference
  // into whatever runs next against the same browser profile.
  await toggleComments(page);
});

test('a comment is attributed to the real account, not the legacy browser name', async ({ page }) => {
  const before = await userPageTitles(page);
  await openAddComment(page);
  await writeComment(page, 'attribution check');
  await expect(commentContent(page, 'attribution check')).toBeVisible();
  await waitForRemoteIdle(page);

  // A thread records its members/subscribers by display name, and
  // notifying a name creates that user's page. Authorship used to be
  // taken from :username - the legacy per-browser localStorage name,
  // randomly assigned from the greek pantheon and never synced to the
  // real account - so commenting recorded, notified, and thereby created
  // pages for people who do not exist. Asserting on the set of @pages in
  // the graph catches that directly: the signed-in account's page must be
  // there, and commenting must not have added any other.
  const after = await userPageTitles(page);
  expect(after).toContain('@E2E Test');
  expect(after.filter(title => !before.includes(title) && title !== '@E2E Test')).toEqual([]);
});

test('cmd+enter commits a comment instead of injecting TODO markup', async ({ page }) => {
  await openAddComment(page);
  const composeBox = commentsPanel(page).locator('textarea.block-input-textarea:focus');
  await composeBox.waitFor();
  await composeBox.pressSequentially('committed with the keyboard', { delay: 10 });
  await page.keyboard.press('ControlOrMeta+Enter');
  await waitForRemoteIdle(page);

  // Without a :cmd-enter-handler the composer fell through to
  // textarea_keydown's generic cmd-enter behaviour, which cycles
  // {{[[TODO]]}}/{{[[DONE]]}} text prefixes - so cmd+enter wrote literal
  // markup into the comment body instead of sending it. Confirmed live
  // before the fix: the box read "{{[[TODO]]}} committed with the
  // keyboard". Same markup-leak already fixed for task titles.
  await expect(commentContent(page, 'committed with the keyboard')).toBeVisible();

  const graph = await page.evaluate(() =>
    JSON.stringify(window.__ATHENS_BEHAVIOR__.snapshot('')));
  expect(graph).not.toContain('{{[[TODO]]}} committed with the keyboard');
});

test('shift+enter writes a second line and the newline survives the send', async ({ page }) => {
  // Regression guard, not a new feature: this already worked (the block
  // editor's own shift branch inserts "\n" via execCommand, which fires
  // a real input event so the uncontrolled textarea's value atom stays
  // in sync). Locking it down because a comment spanning two lines is
  // easy to break from either side - the editor's key handling or the
  // composer's own value plumbing.
  await openAddComment(page);
  const composeBox = commentsPanel(page).locator('textarea.block-input-textarea:focus');
  await composeBox.waitFor();
  await composeBox.pressSequentially('first line', { delay: 10 });
  await page.keyboard.press('Shift+Enter');
  await page.keyboard.type('second line', { delay: 10 });
  await expect(composeBox).toHaveValue('first line\nsecond line');

  await page.keyboard.press('Enter');
  await waitForRemoteIdle(page);

  // The comment must actually exist afterwards - a two-line comment is
  // worthless if the send that follows the newline silently drops it.
  await expect(commentContent(page, 'second line')).toBeVisible();
});

test('the composer clears after sending', async ({ page }) => {
  await openAddComment(page);
  const composeBox = commentsPanel(page).locator('textarea.block-input-textarea:focus');
  await composeBox.waitFor();
  await composeBox.pressSequentially('this should not linger', { delay: 10 });
  await page.keyboard.press('Enter');
  await expect(commentContent(page, 'this should not linger')).toBeVisible();

  // The compose textarea is uncontrolled, so React only ever applies its
  // defaultValue on mount - clearing the backing atom left the DOM still
  // showing the sent text, which reads as the send having failed
  // (confirmed live). The editor is now keyed on a send counter so it
  // genuinely remounts empty.
  const composer = commentsPanel(page).locator('textarea[placeholder="Write your comment here"]');
  await expect(composer.first()).toHaveValue('');
});

test('an expanded thread does not also show its last comment as a preview', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'the one and only comment');

  // The collapsed disclosure previews the last comment so stacked threads
  // are distinguishable. That preview was rendered unconditionally, so an
  // expanded single-comment thread printed the same sentence twice, one
  // directly above the other.
  await expect(commentsPanel(page).getByText('the one and only comment', { exact: true }))
    .toHaveCount(1);

  // Collapsed, the preview is what stands in for the conversation.
  await commentsPanel(page).getByText('1 comment', { exact: true }).click();
  await expect(commentsPanel(page).getByText('the one and only comment', { exact: true }))
    .toHaveCount(1);
});

test('a comment renders as speech, not as an outline block', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'no bullet in front of me');

  // Comments used to borrow the outliner's own bullet (@/Block/Anchor)
  // for their actions control, which made a comment read as a stray
  // block that had wandered into the thread - and announced itself as
  // "Block anchor" to a screen reader.
  await expect(page.locator('.comment-row [aria-label="Block anchor"]')).toHaveCount(0);
  await expect(page.locator('.comment-row .comment-actions').first()).toHaveAttribute(
    'aria-label', 'Comment actions');
});

// Resolve is the lifecycle verb the audit found entirely missing:
// deleting a thread was the only way to signal a discussion was over,
// and it destroyed the record of it having happened.

const threadActions = (page: Page) => commentsPanel(page).locator('.thread-header').first();

test('a thread can be resolved, retrieved, and reopened', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'settled question');

  await threadActions(page).hover();
  await commentsPanel(page).getByRole('button', { name: 'Resolve' }).first().click();

  // Out of the default view, but not destroyed - resolving is the
  // opposite of deleting, so the thread has to remain retrievable.
  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toHaveCount(0);
  await expect(commentsPanel(page).getByText(/1 resolved · Show/)).toBeVisible();

  await commentsPanel(page).getByText(/1 resolved · Show/).click();
  await expect(commentContent(page, 'settled question')).toBeVisible();

  await threadActions(page).hover();
  await commentsPanel(page).getByRole('button', { name: 'Reopen' }).first().click();
  await expect(commentsPanel(page).getByText(/resolved/)).toHaveCount(0);
  await expect(commentsPanel(page).getByText('1 comment', { exact: true })).toBeVisible();
});

test('unfollowing a thread removes you from its subscribers', async ({ page }) => {
  await openAddComment(page);
  await writeComment(page, 'stop telling me about this');

  await threadActions(page).hover();
  const unfollow = commentsPanel(page).getByRole('button', { name: 'Unfollow' });
  await expect(unfollow).toBeVisible();
  await unfollow.click();
  await waitForRemoteIdle(page);

  // The control disappears because the subscription is genuinely gone,
  // not because it was hidden. It read live from db/dsdb at first - a
  // plain atom, so no reactive dependency - and Reagent skips
  // re-rendering a component whose args are all equal, so the button
  // carried on offering to unfollow something already unfollowed.
  await threadActions(page).hover();
  await expect(commentsPanel(page).getByRole('button', { name: 'Unfollow' })).toHaveCount(0);
});

test('cmd+alt+M starts a comment on the block being edited', async ({ page }) => {
  // Commenting had no keyboard path at all - right-click only, last in
  // the menu - in an otherwise keyboard-first product.
  await page.locator('main textarea.block-input-textarea').first().click();
  await page.locator('textarea.block-input-textarea:focus').waitFor();
  await page.keyboard.press('ControlOrMeta+Alt+KeyM');

  const composeBox = commentsPanel(page).locator('textarea.block-input-textarea:focus');
  await composeBox.waitFor();
  await composeBox.pressSequentially('reached without the mouse', { delay: 10 });
  await page.keyboard.press('Enter');

  await expect(commentContent(page, 'reached without the mouse')).toBeVisible();
});

test('block text stays clear of the comments rail, with and without the right sidebar', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  await saveLastBlockAndEnter(page, 'long enough to reach the far edge of the page '.repeat(6));
  const rail = page.getByRole('complementary', { name: 'Comments' });
  const block = page.locator('main .block-content').last();
  const rightOf = async (locator: typeof block) => {
    const box = (await locator.boundingBox())!;
    return box.x + box.width;
  };
  const clear = () => expect(async () =>
    expect(await rightOf(block)).toBeLessThanOrEqual((await rail.boundingBox())!.x)).toPass();

  for (const width of [1100, 1280]) {
    await page.setViewportSize({ width, height: 800 });
    await clear();
  }

  // The sidebar takes its share of the page, and the rail moves in with it.
  await page.getByRole('button', { name: 'Page menu' }).first().click();
  await page.getByRole('menuitem', { name: 'Open in Sidebar' }).click();
  const sidebar = page.locator('#right-sidebar');
  await clear();
  await expect(async () =>
    expect(await rightOf(rail)).toBeLessThanOrEqual((await sidebar.boundingBox())!.x + 1)).toPass();

  // Saved on the user's page, which other specs share.
  await sidebar.getByRole('button', { name: 'Remove from sidebar' }).click();
  await expect(sidebar.getByRole('button', { name: 'Remove from sidebar' })).toHaveCount(0);
  await waitForRemoteIdle(page);
});

// Regression: a comment was drawn again from scratch whenever its text changed,
// which threw away what someone was typing into it. Two tabs are two clients.
test('text typed into a comment survives an edit of it from elsewhere', async ({ page, context }) => {
  await openAddComment(page);
  await writeComment(page, 'first version');
  await expect(commentContent(page, 'first version')).toBeVisible();
  await waitForRemoteIdle(page);
  const title = (await page.locator('h1.page-title .block').first().innerText()).trim();

  const other = await context.newPage();
  await waitForBoot(other);
  await visitPage(other, title);
  if (!await commentContent(other, 'first version').isVisible()) {
    await commentsPanel(other).getByRole('button', { name: /1 comment/ }).click();
  }

  const edit = async (tab: Page) => {
    await commentsPanel(tab).getByRole('button', { name: 'Comment actions' }).first().click();
    await tab.getByRole('menuitem', { name: 'Edit', exact: true }).click();
    const editor = commentsPanel(tab).locator('textarea.block-input-textarea').first();
    await expect(editor).toHaveValue('first version');
    await editor.click();
    await tab.keyboard.press('End');
    return editor;
  };
  const mine = await edit(page);
  await page.keyboard.type(' and my words');
  await edit(other);
  await other.keyboard.type(', changed');
  await other.keyboard.press('Enter');
  await waitForRemoteIdle(other);
  await expect(commentContent(other, 'first version, changed')).toBeVisible();
  // The change has reached this tab when its graph has it.
  await page.waitForFunction(() => JSON.stringify((window as unknown as
    { __ATHENS_BEHAVIOR__: { snapshot: (p: string) => unknown } }).__ATHENS_BEHAVIOR__.snapshot('comments-e2e'))
    .includes('first version, changed'));

  await expect(mine).toHaveValue('first version and my words');
  await other.close();
});

test('undo while a comment is edited does not send what is not submitted', async ({ page }) => {
  const sent: string[] = [];
  page.on('websocket', socket => socket.on('framesent', ({ payload }) => sent.push(String(payload))));
  // The connection that is there already is not heard.
  await waitForBoot(page);
  await openAddComment(page);
  await writeComment(page, 'as submitted');
  await expect(commentContent(page, 'as submitted')).toBeVisible();
  await waitForRemoteIdle(page);
  expect(sent.join()).toContain('as submitted');

  await commentsPanel(page).getByRole('button', { name: 'Comment actions' }).first().click();
  await page.getByRole('menuitem', { name: 'Edit', exact: true }).click();
  const editor = commentsPanel(page).locator('textarea.block-input-textarea').first();
  await expect(editor).toHaveValue('as submitted');
  await editor.click();
  await page.keyboard.press('End');
  await page.keyboard.type(', secret');
  await expect(editor).toHaveValue('as submitted, secret');
  await page.keyboard.press('ControlOrMeta+z');
  await waitForRemoteIdle(page);
  expect(sent.join()).not.toContain('secret');
});

test('a comment from someone else leaves the page where it was scrolled to', async ({ page, context }) => {
  await page.setViewportSize({ width: 900, height: 600 });
  // Scrolls at once, so that a scroll is over when the comment is there.
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await openAddComment(page);
  await writeComment(page, 'mine');
  await expect(commentContent(page, 'mine')).toBeVisible();
  await waitForRemoteIdle(page);
  const title = (await page.locator('h1.page-title .block').first().innerText()).trim();
  const composer = (tab: Page) => commentsPanel(tab).getByPlaceholder('Write your comment here').first();
  await expect(composer(page)).toBeFocused();
  // Something to scroll through, below the thread.
  await page.addStyleTag({ content: '.comments-panel { margin-bottom: 3000px }' });
  await commentsPanel(page).hover();
  const top = () => composer(page).evaluate(el => Math.round(el.getBoundingClientRect().top));
  // How far one turn of the wheel goes differs by browser.
  await expect.poll(async () => {
    await page.mouse.wheel(0, 500);
    return top();
  }).toBeLessThan(-500);
  await waitForStableLayout(page);
  const before = await top();

  const other = await context.newPage();
  await waitForBoot(other);
  await visitPage(other, title);
  if (!await composer(other).isVisible()) {
    await commentsPanel(other).getByRole('button', { name: /1 comment/ }).click();
  }
  await composer(other).click();
  await writeComment(other, 'theirs');
  await expect(commentsPanel(page).getByText('theirs').first()).toBeAttached();
  await waitForRemoteIdle(page);

  // The new comment is above the composer, so it may move down by that much.
  expect(await top()).toBeLessThan(before + 200);
  await expect(composer(page)).toBeFocused();
  await other.close();
});
