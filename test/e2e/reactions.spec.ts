import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { saveLastBlockAndEnter, waitForBoot, createPage, deleteCurrentPage } from './utils';

const rightClickFirstBullet = async (page: Page) => {
  await page.click('.block-body >> nth=0 >> [aria-label="Block anchor"]', {
    button: 'right',
  });
};

test.beforeEach(async ({ page }) => {
  await waitForBoot(page);
  // Reactions is an instance-wide flag (default off, see instance_features.sql) -
  // the e2e account is always this instance's first account, i.e. its admin
  // (see utils.ts's waitForBoot/ensureLoggedIn), so it can enable the flag
  // directly via the same admin API the Settings UI itself calls.
  const response = await page.request.patch('/api/v1/admin/features', {
    headers: { 'X-Requested-With': 'XMLHttpRequest' },
    data: { reactions: true },
  });
  expect(response.ok()).toBeTruthy();
  await createPage(page, 'reactions-e2e');
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

test('reacting to a block shows a badge; reacting again removes it', async ({ page }) => {
  await saveLastBlockAndEnter(page, 'react to me');
  await rightClickFirstBullet(page);

  await expect(page.getByText('Add reaction')).toBeVisible();
  await page.getByRole('menuitem', { name: '👍', exact: true }).click();

  const badge = page.locator('.block-reactions');
  await expect(badge).toBeVisible();
  await expect(badge).toContainText('👍');
  await expect(badge).toContainText('1');

  // Toggling the same reaction again removes it - the block goes back to
  // having no reactions, which Reactions.tsx renders as nothing at all
  // (see reactions.cljs's toggle-reaction: last-user-reaction? + last-
  // reaction? removes the whole :reactions property, not just this leaf).
  await rightClickFirstBullet(page);
  await page.getByRole('menuitem', { name: '👍', exact: true }).click();
  await expect(badge).not.toBeVisible();
});


test('two different reactions on the same block both show their own badge', async ({ page }) => {
  await saveLastBlockAndEnter(page, 'react to me twice');

  await rightClickFirstBullet(page);
  await page.getByRole('menuitem', { name: '👍', exact: true }).click();

  await rightClickFirstBullet(page);
  await page.getByRole('menuitem', { name: '❤️', exact: true }).click();

  const badge = page.locator('.block-reactions');
  await expect(badge).toContainText('👍');
  await expect(badge).toContainText('❤️');
});
