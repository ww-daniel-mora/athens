import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, createPage, deleteCurrentPage } from './utils';

// BETA_COMPLETION_ROADMAP.md flagged Queries' one real blocker: no UI
// entry point at all - a [[athens/query]] block could only be made by
// hand-editing a block property. This suite covers the new /query slash
// command (athens.types.query.handlers/convert-block-to-query!) and the
// bugs that were latent (unreachable) until this entry point existed.

test.beforeEach(async ({ page }) => {
  await waitForBoot(page);
  // Queries is an instance-wide flag (default off) - same admin API
  // pattern tasks.spec.ts/reactions.spec.ts already use.
  const response = await page.request.patch('/api/v1/admin/features', {
    headers: { 'X-Requested-With': 'XMLHttpRequest' },
    data: { queries: true },
  });
  expect(response.ok()).toBeTruthy();
  await createPage(page, 'queries-e2e-' + Date.now());
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

// Opens the /query slash command on the page's one empty block, matching
// tasks.spec.ts's own openTaskCreation pattern for the identical menu.
const openQueryCreation = async (page: Page) => {
  const focusedMainEditor = page.locator('main textarea.block-input-textarea:focus');
  if (await focusedMainEditor.count() === 0) {
    await page.locator('main textarea.block-input-textarea:visible').last().click();
  }
  await focusedMainEditor.pressSequentially('/query');
  await page.getByText('Query', { exact: true }).last().waitFor();
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
};

const layoutMenuButton = (page: Page) => page.locator('main').getByRole('button').filter({ hasText: 'Layout' });
const authorMenuButton = (page: Page) => page.locator('main').getByRole('button').filter({ hasText: 'Filter By Author' });

test('/query creates a real query block, not a blank/broken one', async ({ page }) => {
  await openQueryCreation(page);

  // options-el (the Layout/Filter/Sort button row) is the reliable "a
  // real query block exists here" signal - it only ever renders for a
  // successfully-parsed, non-"invalid query" block (view.cljs's
  // query-block).
  await expect(layoutMenuButton(page)).toBeVisible();
  await expect(page.locator('main').getByText('invalid query', { exact: true })).toHaveCount(0);
});

// DEFAULT-PROPS used to default "select" to "[[athens/comment-thread]]" -
// a value with no SCHEMA entry at all. Table layout happened to hardcode
// :entity/type "[[athens/task]]" regardless, masking the bug; board
// layout genuinely reads "select" and rendered silently empty. This is
// the direct regression check for that fix.
test('switching to board layout still renders, not an empty board', async ({ page }) => {
  await openQueryCreation(page);
  await layoutMenuButton(page).click();
  await page.getByRole('menuitemradio', { name: 'board', exact: true }).click();
  await page.keyboard.press('Escape');

  // A real board shows real column/swimlane chrome - the fixed "Grouped
  // by ..." heading (kanban.cljs) is the simplest unambiguous signal that
  // something genuinely rendered instead of an empty board.
  await expect(page.locator('main').getByText(/^Grouped by /)).toBeVisible();
  await expect(page.locator('main').getByText('TODO: Create title handler for queries')).toHaveCount(0);
});

// AUTHORS used to be a hardcoded five-name list from the original dev
// team, unrelated to any real account. Confirms the real user directory
// (the same fix already applied once to Comments' own mention list) is
// wired in - the e2e account's own display name ("E2E Test",
// e2eCredentials in utils.ts) should be a real, selectable option.
test('Filter By Author lists real accounts, not the old hardcoded names', async ({ page }) => {
  await openQueryCreation(page);
  await authorMenuButton(page).click();

  await expect(page.getByRole('menuitemradio', { name: 'E2E Test', exact: true })).toBeVisible();
  await expect(page.getByRole('menuitemradio', { name: 'Sid', exact: true })).toHaveCount(0);
  await expect(page.getByRole('menuitemradio', { name: 'Jeff', exact: true })).toHaveCount(0);
});
