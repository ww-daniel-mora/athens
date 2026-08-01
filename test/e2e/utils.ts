import { Page } from '@playwright/test';

export const isMac = process.platform === "darwin";

export const lastBlockSelector = '.block-input-textarea >> nth=-1';

export const inputInLastBlock = async (page: Page, text: string) => {
    await page.click(lastBlockSelector);
    await page.fill(lastBlockSelector, text);
};

export const saveLastBlock = async (page: Page, text: string) => {
    await inputInLastBlock(page, text);
    // Move away from the block to force a save.
    return page.press(lastBlockSelector, 'ArrowUp');
};

export const saveLastBlockAndEnter = async (page: Page, text: string) => {
    if (text == "") {
        // This is a side effect of how we're waiting for the new block to appear below.
        // If someone finds a better way to do this you can remove this restriction.
        throw new Error("Cannot use saveLastBlockAndEnter with empty string.");
    }
    await inputInLastBlock(page, text);
    await page.press(lastBlockSelector, 'Enter');
    // Wait for the new block to be visible.
    // TODO: we shouldn't need to do this, instead we should have deterministic states from input.
    await page.locator('.block-input-textarea.is-editing:text-is("")').waitFor();
};

export const indentLastBlock = async (page: Page) => {
    await page.click(lastBlockSelector);
    return page.press(lastBlockSelector, 'Tab');
};

export const unindentLastBlock = async (page: Page) => {
    await page.click(lastBlockSelector);
    return page.press(lastBlockSelector, 'Shift+Tab');
};

// The password-login feature (see docs/AUTH_DESIGN.md) means a fresh
// self-hosted instance shows a login/bootstrap page instead of the app
// until a session cookie exists - athens.boot dispatches
// :auth/check-session-then-boot before :remote/connect!, so without this
// the nav never appears and every spec times out on waitForBoot. This is
// test setup, not the thing under test, so it goes through the API
// (POST /auth/bootstrap on a fresh backend, or /auth/login once an
// earlier spec in the same run has already bootstrapped it - the whole
// suite shares one backend process, see playwright.config.ts's webServer)
// rather than driving the login form's UI.
const e2eCredentials = {
    email: 'e2e@athens.test',
    password: 'e2e-test-password-not-for-real-use',
    'display-name': 'E2E Test',
};

const ensureLoggedIn = async (page: Page) => {
    const bootstrapRes = await page.request.post('/auth/bootstrap', { data: e2eCredentials });
    if (bootstrapRes.ok()) {
        return;
    }
    // 403 here means an earlier spec already bootstrapped this backend
    // instance - log in with the same credentials instead.
    const loginRes = await page.request.post('/auth/login', {
        data: { email: e2eCredentials.email, password: e2eCredentials.password },
    });
    if (!loginRes.ok()) {
        throw new Error(`e2e login setup failed: bootstrap ${bootstrapRes.status()}, login ${loginRes.status()}`);
    }
}

export const waitForBoot = async (page: Page) => {
    await ensureLoggedIn(page);
    await page.goto('/');
    // Wait for an element that signals the app has finished loading.
    // TODO: This isn't necessary on production builds, but is necessary for dev
    // builds, not sure why. Maybe because the app runs slower?
    await page.waitForSelector("[aria-label='Show navigation']");
}

export const menuButtonLocator = '[aria-label="Show navigation"]';
export const athenaInputFieldLocator = '[placeholder="Find or Create Page"]';
// NOTE: the `.page-header` ancestor class was removed from the page-title
// component's markup back in 2022 (rfct: new page components, 22ac1e48) -
// this locator was left stale since, silently breaking every e2e test that
// depends on page-title assertions (everything except boot.spec.ts). Verified
// against the current DOM: the title is now rendered as a plain
// `h1.page-title` with no `.page-header` ancestor.
export const pageTitleLocator = "h1.page-title .block";

export const inputInAthena = async (page: Page, query: string) => {
    await page.locator(menuButtonLocator).click();
    await page.click('button:has-text("Find or Create a Page")');
    await page.fill(athenaInputFieldLocator, query);
}

export const waitForPageNavigation = async (page: Page, title: string) => {
    // Wait for the page to show the title.
    await page.locator(`${pageTitleLocator}:has-text("${title}")`).waitFor();
}

export const createPage = async (page: Page, title: string) => {
    await inputInAthena(page, title);

    // Press Enter
    await Promise.all([
        page.press(athenaInputFieldLocator, 'Enter'),
        page.waitForNavigation()
    ]);

    await waitForPageNavigation(page, title);
}

export const deleteCurrentPage = async (page: Page) => {
    // Open page elipsis menu
    await page.click("h1.page-title button");
    await page.click('button:has-text("Delete Page")');
}

export const todaysDate = async (page: Page) => {
    // This gets today's date as formatted by athens itself.
    // TODO: this doesn't work in the prod build, disabled usage for now.
    // Need to match the date formatting logic to use again.
    const todaysDate = await page.evaluate(`athens.dates.get_day()`);
    const dateTitle = todaysDate.arr[3];
    return dateTitle;
};
