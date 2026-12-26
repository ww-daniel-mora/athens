import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, isNarrow, menuButtonLocator } from './utils';

// :left-sidebar/toggle and :left-sidebar/open (src/cljs/athens/views/left_sidebar/)
// had zero test coverage before this - confirmed via grep across test/ for any
// reg-event/reg-sub reference to either. "Find or Create a Page" is the sidebar's
// own search-entry button (distinct from the athenaInputFieldLocator input, which
// only appears after clicking this button to open the full Athena modal) - its
// visibility is a reliable open/closed signal for the sidebar itself.
//
// The sidebar starts OPEN on a fresh boot (see boot.cljs's async-flow: first-time
// boot dispatches :left-sidebar/toggle to open it as part of onboarding) - this
// test verifies the toggle flips state symmetrically rather than assuming either
// starting state, so it doesn't depend on that onboarding behavior specifically.
const sidebarSearchButton = 'button:has-text("Find or Create a Page")';

test('left sidebar toggles open and closed', async ({ page }) => {
  // Plain blocks only. Declared rather than inherited: instance features
  // live in SecureStore's SQLite and outlive both the test and the backend
  // process, so without this the suite runs against whatever the previously
  // executed spec happened to leave switched on.
  await bootWithFeatures(page);

  const initiallyOpen = await page.locator(sidebarSearchButton).isVisible();
  const { width, height } = page.viewportSize()!;
  // Below md the sidebar is a drawer over the page: it covers the menu
  // button, and tapping the dimmed page beside it closes it.
  const isDrawer = isNarrow(page);
  const toggle = async (isOpen: boolean) => {
    if (isDrawer && isOpen) {
      await page.touchscreen.tap(width - 10, height / 2);
    } else {
      await page.locator(menuButtonLocator).click();
    }
    await expect(page.locator(sidebarSearchButton)).toBeVisible({ visible: !isOpen });
  };

  await toggle(initiallyOpen);
  await toggle(!initiallyOpen);
});
