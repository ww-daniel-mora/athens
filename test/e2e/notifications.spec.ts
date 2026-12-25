import { expect, Page, BrowserContext } from '@playwright/test';
import { test } from './web-test';
import {
  waitForBoot, waitForRemoteIdle, createPage, deleteCurrentPage, saveLastBlock, csrfHeaders, bootWithFeatures, setFeatures,
} from './utils';
import { createType, runTypeCommand, setPropertyKind, stamp } from './types-utils';

// Phase 1 (athens.features.notifications, notification-ops,
// notification->record/set-flag!) and Phase 2 (toast/title-badge/OS
// delivery, athens.features.notifications.impl.delivery; preferences,
// settings.cljs's notifications-comp) of the notification feature - see
// BETA_COMPLETION_ROADMAP.md. Mentions/comments/assignments are genuinely
// cross-user: the actor (this suite's own e2e admin account) and the
// recipient (a second account created below) must be different real
// accounts for the never-notify-yourself rule to even be exercised, so
// this suite needs its own second, fully independent logged-in session -
// no other spec file needs that, hence its own helper here rather than
// something added to utils.ts.

test.beforeEach(async ({ page }) => {
  // Declared in full rather than patched: instance features outlive the
  // test and the backend process, so a partial patch runs this suite
  // against whatever the previous spec left switched on.
  await bootWithFeatures(page, { notifications: true });
});

test.afterEach(async ({ page }) => {
  await deleteCurrentPage(page);
});

// Creates a real second account via the same admin-invite flow the real
// product uses (POST /admin/invites -> a link invite's raw token embedded
// in a returned url -> POST /auth/complete-invite, which logs the new
// session in as part of the same response) - not a UI click-through,
// same "test setup, not the thing under test" reasoning waitForBoot's own
// comment gives for going through the API. Runs in a brand new
// BrowserContext (its own cookie jar), since the admin session (`page`)
// and the new account's session must never share cookies.
// Date.now() + an in-process counter, not just the counter alone -
// playwright.config.ts's webServer reuses an already-running backend
// across separate `npx playwright test` invocations (reuseExistingServer),
// so accounts created by an earlier run are still there; a counter that
// restarts at 1 every invocation collided with a real, already-existing
// e2e-second-1@athens.test from a prior run (confirmed live: complete-
// invite failed there, not on the invite step - a duplicate-email
// rejection, not a directory-staleness one).
let secondAccountCounter = 0;
const createSecondAccount = async (adminPage: Page, browser: { newContext: () => Promise<BrowserContext> }) => {
  secondAccountCounter += 1;
  const unique = `${Date.now()}-${secondAccountCounter}`;
  const displayName = `E2E Second ${unique}`;
  const inviteRes = await adminPage.request.post('/api/v1/admin/invites', {
    headers: csrfHeaders,
    data: { kind: 'link', role: 'member' },
  });
  expect(inviteRes.ok()).toBeTruthy();
  const { url } = await inviteRes.json();
  const inviteToken = decodeURIComponent(url.split('/#/invite/')[1]);

  const context = await browser.newContext();
  const page = await context.newPage();
  const completeRes = await page.request.post('/api/v1/auth/complete-invite', {
    headers: csrfHeaders,
    data: {
      'invite-token': inviteToken,
      email: `e2e-second-${unique}@athens.test`,
      'display-name': displayName,
      password: 'e2e-second-account-password-not-for-real-use',
    },
  });
  expect(completeRes.ok()).toBeTruthy();

  await page.goto('/');
  await page.waitForSelector('[data-athens-ready="true"]');

  // The admin's own in-memory user directory (athens.events.users) used
  // to be fetched only at that session's own login/profile-update, never
  // when a DIFFERENT account joined mid-session - without this,
  // get-all-mentions would silently find no match for a brand new
  // account's real display name. Fixed at the source: complete-invite
  // now broadcasts :users/directory-updated over the already-open WS
  // connection (see web/api-v1/auth.clj's broadcast-directory-update!),
  // so this just waits for that live update to land instead of forcing
  // a reload.
  await adminPage.waitForFunction((expected) => {
    // Optional chaining, not a direct read - under full-suite load there's
    // a real (if narrow) window where data-athens-ready is already true
    // but window.__ATHENS_BEHAVIOR__ itself hasn't been set yet;
    // waitForFunction treats a thrown error as fatal, not something it
    // retries past, so a direct .users() call here intermittently failed
    // the whole test instead of just polling again a tick later (same
    // defensive shape as utils.ts's own waitForRemoteIdle).
    const w = window as unknown as { __ATHENS_BEHAVIOR__?: { users?: () => { 'display-name': string }[] } };
    return w.__ATHENS_BEHAVIOR__?.users?.()?.some((u) => u['display-name'] === expected) ?? false;
  }, displayName, { timeout: 20000 });

  return { context, page, displayName };
};

const bellButton = (page: Page) => page.getByRole('button', { name: 'Notifications' });
const bellBadge = (page: Page) => bellButton(page).locator('..').getByText(/^\d+$/);
// Scoped to the toast region specifically ([data-scope="toast"], Ark's
// own toast group container) - PopoverContent's children stay mounted in
// the DOM (just visually hidden) even while closed, so an unscoped
// getByText for a notification's own verb text ("mentioned you in")
// matches the hidden popover row too, not just a real toast (confirmed
// live: a strict-mode violation resolving to both elements at once).
const toastText = (page: Page, pattern: RegExp) => page.locator('[data-scope="toast"]').getByText(pattern);

// Settings has no direct toolbar button (confirmed reading AppToolbar.tsx -
// onPressSettings is accepted as a prop and never actually wired to
// anything visible there) - the real, only path is PresenceDetails.tsx's
// own "Edit appearance" menu item, opened from the presence-avatars
// button (data-testid, PresenceDetails.tsx's ConnectionButton).
const openSettings = async (page: Page) => {
  await page.getByTestId('presence-avatars').click();
  await page.getByText('Edit appearance').click();
  await page.getByRole('heading', { name: 'Notifications', exact: true }).waitFor();
};

// settings-card renders each card as its own <section> (Chakra's
// Grid {:as "section"}); scoping to the one whose own heading is
// "Notifications" - not just any label with matching text on the page -
// is required, not optional: the e2e account is always admin, so the
// admin-only "Experimental features" card (instance-features-comp) is on
// the same page and has its own, unrelated "Comments" switch (confirmed
// live: an unscoped locator for "Comments" resolved to both).
const notificationsCard = (page: Page) =>
  page.locator('section', { has: page.getByRole('heading', { name: 'Notifications', exact: true }) });

// SimpleSwitch.tsx's SwitchRoot renders as the <label> itself (wrapping
// the visually-hidden real checkbox input plus a styled visual control
// span) - clicking straight on the checkbox is flaky, since that visual
// control span sits on top of it and intercepts the pointer event
// (confirmed live). Clicking the label - standard, native
// label-toggles-its-control behavior - lands reliably; state assertions
// still read the real checkbox input, the actual source of truth.
const notificationTypeLabel = (page: Page, label: string) =>
  notificationsCard(page).locator('label', { hasText: label });
const notificationTypeSwitch = (page: Page, label: string) =>
  notificationTypeLabel(page, label).getByRole('checkbox');

test('mentioning a real second account notifies them - badge, popover, toast, and mark-as-read', async ({ page, browser }) => {
  test.setTimeout(60000);
  const { context: secondContext, page: secondPage, displayName } = await createSecondAccount(page, browser);

  try {
    // The recipient's session is already mounted (via createSecondAccount)
    // before this mention ever exists - this is deliberate: it's what
    // exercises real-time delivery (the toast + live badge update) rather
    // than just "does a freshly-loaded popover show what's already there."
    await createPage(page, 'notifications-e2e-' + Date.now());
    await saveLastBlock(page, `hey [[@${displayName}]] check this out`);
    await waitForRemoteIdle(page);

    // Toast first: delivery.cljs's watcher reacts to the arrival before
    // the badge count settles, so asserting the toast confirms real-time
    // delivery actually fired, not just that the data eventually landed.
    await expect(toastText(secondPage, /mentioned you in/)).toBeVisible({ timeout: 15000 });
    await expect(bellBadge(secondPage)).toHaveText('1');

    await bellButton(secondPage).click();
    const notificationRow = secondPage.locator('.notification', { hasText: 'mentioned you in' });
    await expect(notificationRow).toBeVisible();
    await expect(notificationRow).toContainText('hey');

    // Mark as read via the item's own context menu, then confirm the
    // badge clears - proves actions/set-flag! actually round-trips
    // through the real graph, not just local component state.
    await notificationRow.click({ button: 'right' });
    await secondPage.getByRole('menuitem', { name: 'Mark as read' }).click();
    await expect(bellBadge(secondPage)).toHaveCount(0);
  } finally {
    await secondContext.close();
  }
});

test('picking someone in a person property notifies them, and re-picking the same person does not', async ({ page, browser }) => {
  test.setTimeout(90000);
  const { context: secondContext, page: secondPage, displayName } = await createSecondAccount(page, browser);

  try {
    // Person-kind properties notify whoever is picked (ADR-0008) - here a
    // one-property type whose Owner is a Person.
    await setFeatures(page, { notifications: true, properties: true });
    await page.reload();
    await page.waitForSelector('[data-athens-ready="true"]');

    const id = stamp();
    const owner = `Owner${id}`;
    const typeName = `Chore${id}`;
    await setPropertyKind(page, owner, 'Person');
    await createType(page, typeName, [owner]);

    await createPage(page, 'notifications-person-e2e-' + id);
    await runTypeCommand(page, typeName);
    await page.keyboard.type('a chore for the second account', { delay: 10 });
    await page.keyboard.press('Tab'); // -> Owner slot
    const ownerInput = page.locator('main .typed-rail input');
    await expect(ownerInput).toBeFocused();
    await ownerInput.fill('');
    await ownerInput.pressSequentially(displayName, { delay: 5 });
    await page.getByRole('option', { name: displayName, exact: true }).click();
    await page.keyboard.press('Enter');
    await waitForRemoteIdle(page);

    await expect(bellBadge(secondPage)).toHaveText('1', { timeout: 15000 });

    // Re-picking the same person is not a new assignment.
    const rail = page.locator('main .typed-rail').first();
    await rail.getByText(displayName, { exact: true }).click();
    const again = rail.locator('input');
    await expect(again).toBeFocused();
    await again.fill('');
    await again.pressSequentially(displayName, { delay: 5 });
    await page.getByRole('option', { name: displayName, exact: true }).click();
    await waitForRemoteIdle(page);
    await page.waitForTimeout(1000);
    await expect(bellBadge(secondPage)).toHaveText('1');
  } finally {
    await secondContext.close();
  }
});

test('a muted type makes no toast and no number, and is still in the list', async ({ page, browser }) => {
  test.setTimeout(60000);
  const { context: secondContext, page: secondPage, displayName } = await createSecondAccount(page, browser);

  try {
    // Mute mentions from the recipient's own settings before anything
    // arrives - preferences are browser-local, so this must be set on
    // secondPage, not page.
    await openSettings(secondPage);
    await notificationTypeLabel(secondPage, 'Mentions').click();
    await expect(notificationTypeSwitch(secondPage, 'Mentions')).not.toBeChecked();
    await secondPage.keyboard.press('Escape');

    await createPage(page, 'notifications-mute-e2e-' + Date.now());
    await saveLastBlock(page, `hey [[@${displayName}]] this should be muted`);
    await waitForRemoteIdle(page);

    // It is in the list, with no toast and no number on the bell.
    await secondPage.getByRole('button', { name: 'Notifications' }).click();
    await expect(secondPage.getByText('this should be muted').first()).toBeVisible({ timeout: 15000 });
    await expect(bellBadge(secondPage)).toHaveCount(0);
    await expect(toastText(secondPage, /mentioned you in/)).toHaveCount(0);
  } finally {
    await secondContext.close();
  }
});

test('the settings notifications card renders every stored type and both channel switches, all interactive', async ({ page }) => {
  await openSettings(page);
  // registry/TYPES lists 4 entries but only 3 are :stored? (mentions/
  // comments/assignments) - due is deliberately excluded from this card
  // (see notifications-comp's own docstring), so this also guards against
  // it silently reappearing before its own delivery path exists.
  for (const label of ['Mentions', 'Comments', 'Assignments']) {
    const toggle = notificationTypeSwitch(page, label);
    const before = await toggle.isChecked();
    await notificationTypeLabel(page, label).click();
    await expect(toggle).toBeChecked({ checked: !before });
  }
  await expect(notificationsCard(page).getByText('Due', { exact: true })).toHaveCount(0);

  const toastSwitch = notificationTypeSwitch(page, 'Show a toast');
  await expect(toastSwitch).toBeChecked();
  const osSwitch = notificationTypeSwitch(page, 'Browser notifications when the tab is hidden');
  await expect(osSwitch).not.toBeChecked();
});
