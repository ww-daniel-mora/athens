import * as path from 'path';
import { expect, Page } from '@playwright/test';
import { test } from '../e2e/web-test';
import { waitForBoot } from '../e2e/utils';
import { waitForStableLayout } from '../e2e/state-utils';

// Pixel-level baseline regression tests, complementary to
// behavior/run-differential.mjs's geometrySanity() checks. Geometry checks
// are semantic/targeted (icon size, viewport overflow, row-fill) and only
// catch a bug class someone thought to write a rule for; these baseline
// snapshots catch anything that changes pixels versus the last-known-good
// committed image (color, contrast, typography, spacing) with no bespoke
// rule needed per bug class - see MODERNIZATION_LEARNINGS.md's "Panda CSS
// silently drops unsupported css prop selectors" entry.
//
// Only what surfaces.spec.ts does not capture is here: the welcome page
// (seed data with nested blocks, tags and Linked References) and the opened
// graph control panel. All Pages, Daily Notes and Settings are surfaces.
//
// Runs against its own dedicated in-memory backend (playwright.visual.config.ts)
// rather than the shared one test/e2e's specs use, so accumulated pages from
// other tests can't make a screenshot non-deterministic between runs.
// Regenerate baselines after an intentional visual change with:
//   yarn playwright test --config=playwright.visual.config.ts --update-snapshots
// and review the resulting diffs like any other code change before committing.

// Hides what is random or decided by the release: presence colours and the
// version number in the sidebar footer.
const stylePath = path.join(__dirname, 'surfaces.css');

// Only Date is frozen; timers still run.
test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-08-04T12:00:00Z'));
});

const toggleTheme = async (page: Page) => {
  await page.getByRole('button', { name: 'Toggle dark theme' }).click();
  await expect(page.locator('body')).toHaveClass(/\bis-theme-dark\b/);
};

const openWelcomePage = async (page: Page) => {
  await page.click('text=Welcome');
  await expect(page.locator('h1.page-title .block').first()).toHaveText('Welcome');
  // The references are queried after the page renders. Anchored: "Unlinked
  // References" contains "Linked References".
  await expect(page.getByText(/^Linked References/)).toBeVisible();
  await expect(page.getByText('Markup Features', { exact: true })).toBeVisible();
  // The seeded pinned query in the sidebar runs on its own schedule.
  await expect(page.getByText('All caught up', { exact: true })).toBeVisible();
  await waitForStableLayout(page);
};

test.describe('Graph', () => {
  test('control panel renders within viewport, correctly sized icons (light)', async ({ page }) => {
    await waitForBoot(page);
    await page.getByRole('button', { name: 'Graph', exact: true }).click();
    await page.waitForFunction(() => window.location.hash === '#/graph');
    const panel = page.getByTestId('graph-controls');
    await panel.getByText('Nodes', { exact: true }).click();
    await expect(panel.getByText('Daily notes', { exact: true })).toBeVisible();
    await waitForStableLayout(page);
    // The force-directed canvas itself is nondeterministic (physics
    // simulation, node positions) - only the chrome around it (the control
    // panel) is a meaningful regression target here.
    await expect(panel).toHaveScreenshot('graph-panel-light.png', { stylePath });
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
  // with nested blocks, tags, and Linked References.
  test('renders breadcrumbs, hashtags, and nested-block bullets correctly (light)', async ({ page }) => {
    await waitForBoot(page);
    await openWelcomePage(page);
    await expect(page).toHaveScreenshot('welcome-page-light.png', { fullPage: true, stylePath });
  });

  // The dark twin exists because the left sidebar's search button and the
  // footer "Athens" link rendered near-black on near-black here (1.06:1) while
  // every light-mode check passed: a theme recipe left a color to Chakra's
  // default, which only resolves badly in dark. Compile, lint, and the light
  // snapshot all stayed green.
  test('renders sidebar, breadcrumbs, and references legibly (dark)', async ({ page }) => {
    await waitForBoot(page);
    await toggleTheme(page);
    await openWelcomePage(page);
    await expect(page).toHaveScreenshot('welcome-page-dark.png', { fullPage: true, stylePath });
  });
});
