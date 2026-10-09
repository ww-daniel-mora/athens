import { expect } from '@playwright/test';
import { test } from '../e2e/web-test';
import { createPage, deleteCurrentPage, waitForBoot, saveLastBlockAndEnter, waitForRemoteIdle } from '../e2e/utils';

// Pixel-level baseline regression tests, complementary to
// behavior/run-differential.mjs's geometrySanity() checks. Geometry checks
// are semantic/targeted (icon size, viewport overflow, row-fill) and only
// catch a bug class someone thought to write a rule for; these baseline
// snapshots catch anything that changes pixels versus the last-known-good
// committed image (color, contrast, typography, spacing) with no bespoke
// rule needed per bug class - see MODERNIZATION_LEARNINGS.md's "Panda CSS
// silently drops unsupported css prop selectors" entry for the bug this
// suite exists to have caught (a table column silently losing its width
// rule, with nothing overflowing and no icon involved, so geometrySanity's
// original two checks couldn't see it - the row-content-underflow check
// added alongside this suite now covers that specific shape too, but this
// suite exists for the shapes no one has thought to name yet).
//
// Runs against its own dedicated in-memory backend (playwright.visual.config.ts)
// rather than the shared one test/e2e's specs use, so accumulated pages from
// other tests can't make a full-page screenshot non-deterministic between
// runs. Regenerate baselines after an intentional visual change with:
//   yarn playwright test --config=playwright.visual.config.ts --update-snapshots
// and review the resulting diffs like any other code change before committing.

const toggleTheme = async page => {
  const sidebarFooter = page.locator('footer').filter({ hasText: 'Athens' }).first();
  await sidebarFooter.getByRole('button').nth(0).click();
  await page.waitForTimeout(300);
};

// Test page titles are lowercase-prefixed "zzz-" so a case-sensitive
// alphabetical sort (see sortByTitleAscending below) always places them
// after every seed-fixture title ("Welcome", "TODO", "youtube", "August
// N, 2026") regardless of case, with zero dependency on timing. An earlier
// version of this suite sorted by Created instead and masked rows by title
// text - both Created *and* Modified turned out to be reset to "now" on
// every fresh backend boot for the seed fixture data (not fixed historical
// values), so sorting by either produced a different, effectively random
// row order each run - observed directly as the whole table's row order
// changing between otherwise-identical runs, not just this suite's own two
// pages. Title text has no such instability.
const testPageTitles = ['zzz-visual-test-alpha', 'zzz-visual-test-beta'];

// Timestamps ("Modified"/"Created" columns, block-level "edited N ago"
// text) change every run and would otherwise make every screenshot a
// guaranteed diff - masked out rather than compared. This suite's own two
// pages are masked by whole row, not just their timestamp cells: beyond
// Created/Modified being inherently "now", their Links count is also
// mutable across the full suite (the Graph describe block below adds a
// link to testPageTitles[0], and this file's tests all share one backend
// process within a run) - masking the whole row covers every mutable field
// in it at once without needing to enumerate them, while still rendering
// the row for real so the layout-fill regression this suite exists to
// catch is still exercised.
// Presence avatars (top right) are assigned a per-session/per-connection
// color (PresenceDetails.tsx's `bg={member.color}`), not a fixed one per
// user - genuinely random between runs, not just "dynamic content" in the
// timestamp sense, so masked unconditionally rather than relying on text
// matching.
const dynamicContentMask = page => [
  page.locator('[role="cell"]').filter({ hasText: /\d{1,2}:\d{2}(am|pm)/i }),
  page.locator('[role="row"]').filter({ hasText: /^zzz-visual-test/ }),
  page.getByTestId('presence-avatars'),
];

// The All Pages list is a reactive query over synced state, populated
// incrementally as the initial event-log replay completes - screenshotting
// on a fixed short timeout can catch it mid-load (observed directly: a
// baseline captured this way was silently missing a row - the seed fixture
// actually ships multiple daily notes, e.g. "August 03, 2026" alongside
// "August 04, 2026", not just "today" - and every later, more-patient run
// correctly showed the extra row and was flagged as a false diff against
// the incomplete baseline). Poll until the row count stops changing across
// consecutive checks instead of trusting a fixed wait.
const waitForAllPagesRowCountStable = async page => {
  let previousCount = -1;
  for (let attempt = 0; attempt < 20; attempt += 1) {
    const currentCount = await page.locator('[role="row"]').count();
    if (currentCount === previousCount && currentCount > 1) return;
    previousCount = currentCount;
    await page.waitForTimeout(250);
  }
};

// Ascending alphabetical Title sort - see testPageTitles above for why this
// (not Created/Modified) is the only fully deterministic sort available.
const sortByTitleAscending = async page => {
  const titleHeader = page.getByRole('button', { name: 'Title', exact: true });
  await titleHeader.click();
  // Two sort states toggle on repeated clicks - the last testPageTitles
  // entry ("zzz-visual-test-beta") sorting to the very last row is
  // ascending's signature, since "z" is after every seed title's first
  // character.
  const rows = page.locator('[role="row"]');
  const lastRowIsZzz = await rows.last().getByText(testPageTitles[1], { exact: true }).isVisible().catch(() => false);
  if (!lastRowIsZzz) {
    await titleHeader.click();
  }
};

test.describe('All Pages', () => {
  test.beforeEach(async ({ page }) => {
    await waitForBoot(page);
    // "Find or Create" is idempotent on title, so re-running this suite
    // against a reused local dev server (webServer.reuseExistingServer)
    // navigates to the same existing pages rather than creating duplicates.
    for (const title of testPageTitles) {
      await createPage(page, title);
      await saveLastBlockAndEnter(page, `content for ${title}`);
      // The All Pages list is a reactive query over synced state - without
      // this, the list can be screenshotted before a just-created page has
      // propagated into it, intermittently rendering fewer rows than
      // expected (observed directly: not a hypothetical race).
      await waitForRemoteIdle(page);
    }
  });

  test('renders full-width, edge-to-edge striped rows (light)', async ({ page }) => {
    await page.getByRole('button', { name: 'All Pages' }).click();
    await page.waitForFunction(() => window.location.hash === '#/pages');
    await page.locator('[role="table"]').waitFor();
    await page.getByRole('button', { name: testPageTitles[1], exact: true }).waitFor();
    await waitForAllPagesRowCountStable(page);
    await sortByTitleAscending(page);
    await page.waitForTimeout(500);
    await expect(page).toHaveScreenshot('all-pages-light.png', {
      fullPage: true,
      mask: dynamicContentMask(page),
    });
  });

  test('renders full-width, edge-to-edge striped rows (dark)', async ({ page }) => {
    await toggleTheme(page);
    await page.getByRole('button', { name: 'All Pages' }).click();
    await page.waitForFunction(() => window.location.hash === '#/pages');
    await page.locator('[role="table"]').waitFor();
    await page.getByRole('button', { name: testPageTitles[1], exact: true }).waitFor();
    await waitForAllPagesRowCountStable(page);
    await sortByTitleAscending(page);
    await page.waitForTimeout(500);
    await expect(page).toHaveScreenshot('all-pages-dark.png', {
      fullPage: true,
      mask: dynamicContentMask(page),
    });
  });
});

test.describe('Graph', () => {
  test.beforeEach(async ({ page }) => {
    await waitForBoot(page);
    await createPage(page, 'Visual Test Graph Node');
    await saveLastBlockAndEnter(page, `links to [[${testPageTitles[0]}]]`);
  });

  test('control panel renders within viewport, correctly sized icons (light)', async ({ page }) => {
    await page.getByRole('button', { name: 'Graph' }).click();
    await page.waitForFunction(() => window.location.hash === '#/graph');
    await page.waitForTimeout(1000);
    const nodesSection = page.getByText('Nodes', { exact: true });
    if (await nodesSection.isVisible().catch(() => false)) {
      await nodesSection.click();
      await page.waitForTimeout(500);
    }
    // The force-directed canvas itself is nondeterministic (physics
    // simulation, node positions) - only the chrome around it (the control
    // panel) is a meaningful regression target here.
    await expect(page.getByTestId('graph-controls')).toHaveScreenshot('graph-panel-light.png');
  });
});

test.describe('Daily Notes', () => {
  test('renders correctly sized calendar icon and non-stuck infinite scroll (light)', async ({ page }) => {
    await waitForBoot(page);
    await page.waitForTimeout(500);
    await expect(page).toHaveScreenshot('daily-notes-light.png', {
      fullPage: true,
      mask: dynamicContentMask(page),
    });
  });
});

test.describe('Welcome page', () => {
  // Added after a direct user request ("did you diff the welcome page?")
  // surfaced three real regressions the rest of this suite's pages
  // couldn't have caught: BreadcrumbSeparator missing between Linked
  // References breadcrumb segments (node_page.cljs), a hashtag Button's
  // default icon+label gap leaking into "#" + title spacing
  // (parse_renderer.cljs), and the collapsed-block-with-children hollow
  // bullet ring rendering as a plain filled dot (Anchor.tsx) - all three
  // the same root cause (a css prop selector missing `&`, see
  // AllPagesTable.tsx's columnWidthCss), all three only visible on a page
  // with nested blocks, tags, and Linked References, none of which the
  // other pages in this suite exercise.
  test('renders breadcrumbs, hashtags, and nested-block bullets correctly (light)', async ({ page }) => {
    await waitForBoot(page);
    await page.click('text=Welcome');
    await page.waitForTimeout(500);
    // getByText('Linked References') would ambiguously match both this
    // and "Unlinked References" below it (the latter contains the former
    // as a substring) - anchor with a regex instead.
    await page.getByText(/^Linked References/).waitFor();
    await page.waitForTimeout(500);
    await expect(page).toHaveScreenshot('welcome-page-light.png', {
      fullPage: true,
      mask: [
        ...dynamicContentMask(page),
        // inline-presence-el (self_hosted/presence/views.cljs) can render
        // an avatar next to whichever block last had focus - not this
        // suite's concern, and its exact position isn't deterministic
        // across runs.
        page.locator('.inline-presence'),
      ],
    });
  });

  // The dark twin exists because the left sidebar's search button and the
  // footer "Athens" link rendered near-black on near-black here (1.06:1) while
  // every light-mode check passed: a theme recipe left a color to Chakra's
  // default, which only resolves badly in dark. Compile, lint, and the light
  // snapshot all stayed green.
  test('renders sidebar, breadcrumbs, and references legibly (dark)', async ({ page }) => {
    await waitForBoot(page);
    await toggleTheme(page);
    await page.click('text=Welcome');
    await page.getByText(/^Linked References/).waitFor();
    await page.waitForTimeout(500);
    await expect(page).toHaveScreenshot('welcome-page-dark.png', {
      fullPage: true,
      mask: [
        ...dynamicContentMask(page),
        page.locator('.inline-presence'),
      ],
    });
  });
});

test.describe('Settings', () => {
  test('dialog renders correctly (light)', async ({ page }) => {
    await waitForBoot(page);
    const sidebarFooter = page.locator('footer').filter({ hasText: 'Athens' }).first();
    await sidebarFooter.getByRole('button').nth(1).click();
    const settingsDialog = page.getByRole('dialog');
    await settingsDialog.waitFor();
    await page.waitForTimeout(500);
    await expect(settingsDialog).toHaveScreenshot('settings-dialog-light.png');
  });

  test('dialog renders correctly (dark)', async ({ page }) => {
    await waitForBoot(page);
    await toggleTheme(page);
    const sidebarFooter = page.locator('footer').filter({ hasText: 'Athens' }).first();
    await sidebarFooter.getByRole('button').nth(1).click();
    const settingsDialog = page.getByRole('dialog');
    await settingsDialog.waitFor();
    await page.waitForTimeout(500);
    await expect(settingsDialog).toHaveScreenshot('settings-dialog-dark.png');
  });
});

test.describe('Native task row', () => {
  test.beforeEach(async ({ page }) => {
    await waitForBoot(page);
    const response = await page.request.patch('/api/v1/admin/features', {
      headers: { 'X-Requested-With': 'XMLHttpRequest' },
      data: { tasks: true },
    });
    expect(response.ok()).toBeTruthy();
    await createPage(page, 'zzz-visual-task-creation');
  });

  test.afterEach(async ({ page }) => {
    await deleteCurrentPage(page);
  });

  test('reads as one coherent Athens block in page context', async ({ page }) => {
    const editor = page.locator('main textarea.block-input-textarea:focus');
    await editor.pressSequentially('/task');
    await page.getByText('Task', { exact: true }).last().waitFor();
    const sourceId = await editor.getAttribute('id');
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('Enter');
    await page.waitForFunction((oldId) => {
      const active = document.activeElement as HTMLTextAreaElement | null;
      return active?.classList.contains('block-input-textarea')
        && active.id !== oldId
        && active.closest('[data-task-state="creating"]') !== null;
    }, sourceId);
    await page.keyboard.type('Review the Q3 roadmap with Sarah');

    await page.keyboard.press('Enter');
    await expect(page.locator('main [data-task-state="saved"]')).toBeVisible();
    await expect(page.locator('main')).toHaveScreenshot('task-row-in-context-light.png');
  });
});
