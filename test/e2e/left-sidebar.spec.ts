import { expect } from '@playwright/test';
import { test } from './electron-test';
import { waitForBoot, menuButtonLocator } from './utils';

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
  await waitForBoot(page);

  const initiallyOpen = await page.locator(sidebarSearchButton).isVisible();

  await page.locator(menuButtonLocator).click();
  if (initiallyOpen) {
    await expect(page.locator(sidebarSearchButton)).toBeHidden();
  } else {
    await expect(page.locator(sidebarSearchButton)).toBeVisible();
  }

  await page.locator(menuButtonLocator).click();
  if (initiallyOpen) {
    await expect(page.locator(sidebarSearchButton)).toBeVisible();
  } else {
    await expect(page.locator(sidebarSearchButton)).toBeHidden();
  }
});
