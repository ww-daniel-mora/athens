import { expect, Page } from '@playwright/test';

declare global {
    interface Window {
        // athens.behavior-harness, in builds for tests.
        __ATHENS_BEHAVIOR__?: any;
    }
}

export const isMac = process.platform === "darwin";

/** Is the window narrower than Chakra's `md`, where a phone's layout begins? */
export const isNarrow = (page: Page) => page.viewportSize()!.width < 768;

export const lastBlockSelector = '.block-input-textarea >> nth=-1';

export const waitForRemoteIdle = async (page: Page) => {
    await page.waitForFunction(() =>
        typeof window.__ATHENS_BEHAVIOR__?.synced !== 'function'
        || window.__ATHENS_BEHAVIOR__.synced(), undefined, { timeout: 15_000 });
};

const waitForPersistedBlock = async (page: Page, text: string) => {
    await page.waitForFunction(expected => {
        const snapshot = window.__ATHENS_BEHAVIOR__?.snapshot;
        if (typeof snapshot !== 'function') {
            return true;
        }
        const contains = (node: { string?: string, children?: unknown[] }): boolean =>
            node.string === expected
            || (node.children ?? []).some(child => contains(child as typeof node));
        return snapshot('').some((pageNode: unknown) => contains(pageNode as Parameters<typeof contains>[0]));
    }, text, { timeout: 15_000 });
};

export const exactBlock = (page: Page, text: string) =>
    page.locator('span.block')
        .filter({ hasText: new RegExp(`^${text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`) })
        .first();

export const focusBlockEditor = async (page: Page, text: string) => {
    const editors = page.locator('textarea.block-input-textarea');
    const existingIndex = await editors.evaluateAll((elements: HTMLTextAreaElement[], expected) =>
        elements.findIndex((element) => element.value === expected), text);
    if (existingIndex >= 0) {
        await editors.nth(existingIndex).click();
    } else {
        // Pointing at a block can mount its editor on top of the rendered
        // text, so aim at the box holding both.
        await page.locator('.block-content').filter({ has: exactBlock(page, text) }).click();
    }
    const focused = page.locator('.block-input-textarea:focus');
    await focused.waitFor();
    if (await focused.inputValue() !== text) {
        throw new Error(`expected to focus block ${JSON.stringify(text)}, got ${JSON.stringify(await focused.inputValue())}`);
    }
    return focused;
};

export const inputInLastBlock = async (page: Page, text: string) => {
    await page.click(lastBlockSelector);
    await page.fill(lastBlockSelector, text);
};

export const saveLastBlock = async (page: Page, text: string) => {
    await inputInLastBlock(page, text);
    // Move away from the block to force a save.
    await page.press(lastBlockSelector, 'ArrowUp');
    await waitForPersistedBlock(page, text);
    await waitForRemoteIdle(page);
};

export const saveLastBlockAndEnter = async (page: Page, text: string) => {
    if (text == "") {
        // This is a side effect of how we're waiting for the new block to appear below.
        // If someone finds a better way to do this you can remove this restriction.
        throw new Error("Cannot use saveLastBlockAndEnter with empty string.");
    }
    const input = page.locator(lastBlockSelector);
    await input.click();
    await input.fill(text);
    await input.evaluate((element: HTMLTextAreaElement) => {
        element.setSelectionRange(element.value.length, element.value.length);
    });
    const previousId = await input.getAttribute('id');
    await page.waitForFunction(expected => {
        const active = document.activeElement as HTMLTextAreaElement | null;
        return active?.classList.contains('block-input-textarea')
            && active.value === expected
            && active.selectionStart === expected.length
            && active.selectionEnd === expected.length;
    }, text);
    await input.press('Enter');
    await page.waitForFunction(oldId => {
        const active = document.activeElement as HTMLTextAreaElement | null;
        return active?.classList.contains('block-input-textarea')
            && active.id !== oldId
            && active.value === '';
    }, previousId);
    await waitForPersistedBlock(page, text);
    await waitForRemoteIdle(page);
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
// the check of athens.features.login.core before it connects, so without this
// the nav never appears and every spec times out on waitForBoot. This is
// test setup, not the thing under test, so it goes through the API
// (POST /api/v1/auth/bootstrap on a fresh backend, or /api/v1/auth/login
// once an earlier spec in the same run has already bootstrapped it - the
// whole suite shares one backend process, see playwright.config.ts's
// webServer) rather than driving the login form's UI.
const e2eCredentials = {
    email: 'e2e@athens.test',
    password: 'e2e-test-password-not-for-real-use',
    displayName: 'E2E Test',
    // Matches the :bootstrap-token in scripts/test-server.sh
    // - without this, /api/v1/auth/bootstrap always 403s
    // (missing/invalid token, see web/api_v1/auth.clj's bootstrap-handler),
    // never reaching the "already bootstrapped" case this file's own
    // comment below describes.
    bootstrapToken: 'e2e-test-bootstrap-token-not-for-real-use',
};

// components/web.clj's wrap-anti-forgery-except-bearer requires this
// header on every session-cookie route (even unauthenticated ones like
// login/bootstrap - see athens.api for what the browser sends),
// exempting only Authorization: Bearer requests. page.request has no
// browser XHR to inherit this from, so it's set explicitly here.
// Exported: notifications.spec.ts needs it too, for its own second-
// account invite flow (see that file's createSecondAccount).
export const csrfHeaders = { 'X-Requested-With': 'XMLHttpRequest' };

const ensureLoggedIn = async (page: Page) => {
    const bootstrapRes = await page.request.post('/api/v1/auth/bootstrap', {
        data: e2eCredentials,
        headers: csrfHeaders,
    });
    if (bootstrapRes.ok()) {
        return;
    }
    // 403 here means an earlier spec already bootstrapped this backend
    // instance - log in with the same credentials instead.
    const loginRes = await page.request.post('/api/v1/auth/login', {
        data: { email: e2eCredentials.email, password: e2eCredentials.password },
        headers: csrfHeaders,
    });
    if (!loginRes.ok()) {
        throw new Error(`e2e login setup failed: bootstrap ${bootstrapRes.status()}, login ${loginRes.status()}`);
    }
}

export const waitForBoot = async (page: Page) => {
    await ensureLoggedIn(page);
    await page.goto('/');
    // This marker is set only after the remote DB dump, reset, initial sync,
    // router initialization, and the rest of the boot async-flow complete.
    await page.waitForSelector('[data-athens-ready="true"]');
    // Saved on the user's page, and every spec signs in as the same user: a
    // test that failed with the sidebar open must not decide how this one starts.
    await page.evaluate(() => window.__ATHENS_BEHAVIOR__?.resetRightSidebar?.());
    await waitForRemoteIdle(page);
}

// Every instance feature, so a spec states the whole world it wants
// rather than patching one flag and inheriting the rest.
//
// Instance features live in SecureStore's SQLite, which outlives the
// test, the run, AND the backend process - so a partial patch leaves a
// spec running against whatever the last spec (or the last run, hours
// ago) happened to leave switched on.
const ALL_FEATURES_OFF = {
    queries: false,
    reactions: false,
    notifications: false,
    properties: false,
    coverPhoto: false,
    comments: false,
};

export const setFeatures = async (page: Page, overrides: Record<string, boolean> = {}) => {
    const response = await page.request.patch('/api/v1/admin/features', {
        headers: csrfHeaders,
        data: { ...ALL_FEATURES_OFF, ...overrides },
    });
    if (!response.ok()) {
        throw new Error(`setting instance features failed: ${response.status()}`);
    }
};

/** Makes the page believe that this server has these AI services. Call it before booting. */
export const pretendServices = (page: Page, services: { transcriptionEnabled?: true, textCleanupEnabled?: true, pageSuggestionsEnabled?: true, ask?: { model: string, host: string } }) =>
    page.route('**/api/v1/auth/session', async route => {
        const response = await route.fetch();
        const json = await response.json();
        await route.fulfill({ response, json: response.ok() ? { ...json, ...services } : json });
    });

/**
 * Boot with an explicitly declared set of instance features.
 *
 * Boots twice on purpose. Instance features reach the client exactly
 * once, on /auth/session at boot
 * (athens.features.login.core/check); an out-of-band admin PATCH does not push to a
 * running client, and createPage is an in-app navigation rather than a
 * reload. Every suite that booted first and patched second was therefore
 * reading a value written strictly after the read, and only worked
 * because the flag it wanted happened to be left on by an earlier run.
 */
export const bootWithFeatures = async (page: Page, overrides: Record<string, boolean> = {}) => {
    await waitForBoot(page);
    await setFeatures(page, overrides);
    await waitForBoot(page);
};

// The button of a menu that stands open at the left.
const openMenuLocator = '[aria-label="Show navigation"]';
export const menuButtonLocator = `${openMenuLocator}, [aria-label="Hide navigation"], .menu-door`;
/** The button that opens the pages kept open. It is there while some are. */
export const pin = (page: Page) => page.getByRole('button', { name: /^Kept open, \d/ });
export const athenaInputFieldLocator = '#athena-input';
// A narrow screen has it in the navigation bar. By its role, as a menu that is
// closing still shows the row but no longer offers it.
export const searchRow = (page: Page) => page.getByRole('button')
    .and(page.locator('[data-way="find"], .navigation-bar [data-item="search"]'));
// NOTE: the `.page-header` ancestor class was removed from the page-title
// component's markup back in 2022 (rfct: new page components, 22ac1e48) -
// this locator was left stale since, silently breaking every e2e test that
// depends on page-title assertions (everything except boot.spec.ts). Verified
// against the current DOM: the title is now rendered as a plain
// `h1.page-title` with no `.page-header` ancestor.
export const pageTitleLocator = "h1.page-title .block";

// On a phone the editing bar stands where the navigation bar and its Menu are:
// as a user does, stop editing to reach them.
export const leaveEditor = async (page: Page) => {
    const editingBar = page.locator('.editing-bar');
    if (!isNarrow(page) || !await editingBar.isVisible()) return;
    await editingBar.getByRole('button', { name: 'Hide keyboard' }).click();
    await expect(editingBar).toHaveCount(0);
};

export const inputInAthena = async (page: Page, query: string) => {
    const searchButton = searchRow(page);
    // The sidebar can be open or closed. While a dialog closes, the button is
    // hidden in a sidebar that is open, so press only what opens it.
    // The caret lands in a new page a moment after the page is shown, and takes
    // the bar of a phone away with it: look again.
    await expect(async () => {
        await leaveEditor(page);
        if (await searchButton.isVisible()) return;
        await page.locator(openMenuLocator).first().click({ timeout: 1_000 });
        await searchButton.waitFor({ timeout: 3_000 });
    }).toPass();
    await searchButton.click();
    await page.fill(athenaInputFieldLocator, query);
}

export const waitForPageNavigation = async (page: Page, title: string) => {
    // Wait for the page to show the title.
    await page.locator(`${pageTitleLocator}:has-text("${title}")`).waitFor();
}

/** The row of the page with this title, or the one that makes it. */
const titlePattern = (title: string) =>
    new RegExp(`^(Create page|${title.trim().replace(/[.*+?^${}()|[\]\\/]/g, '\\$&').replace(/\s+/g, '\\s+')})$`);

export const createPage = async (page: Page, title: string) => {
    await inputInAthena(page, title);
    // Pages that have the title in theirs are above it.
    const row = page.locator('.athena-modal button').filter({ hasText: titlePattern(title) }).first();
    await expect(async () => {
        if (await row.getAttribute('data-active', { timeout: 1_000 }) === null) {
            await page.press(athenaInputFieldLocator, 'ArrowDown');
        }
        await expect(row).toHaveAttribute('data-active', 'true', { timeout: 100 });
    }).toPass({ intervals: [0] });

    await Promise.all([
        page.press(athenaInputFieldLocator, 'Enter'),
        page.waitForNavigation()
    ]);

    await waitForPageNavigation(page, title);
}

export const deleteCurrentPage = async (page: Page) => {
    // A test may arrive here with a block context menu still open. Explicitly
    // dismiss it before opening the page menu; otherwise the first click is
    // consumed by Ark UI's outside-interaction handler and teardown waits for
    // an item in a menu that never opened.
    await page.keyboard.press('Escape');
    const currentTitle = page.locator('h1.page-title').first();
    const previousTitle = (await currentTitle.innerText()).trim();
    // A narrow screen has it in the line at the top, but not in the daily notes.
    await page.locator('.toolbar, main h1.page-title').getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Delete page' }).click();
    // Deletion dispatches a graph transaction and then navigates away. Do
    // not let the next test start writing to the shared e2e backend while
    // that transaction is still in flight.
    await page.waitForFunction((title) =>
        document.querySelector('h1.page-title')?.textContent?.trim() !== title,
    previousTitle);
    await waitForRemoteIdle(page);
}

export const todaysDate = () => {
    return new Intl.DateTimeFormat('en-US', {
        month: 'long',
        day: '2-digit',
        year: 'numeric',
    }).format(new Date());
};

// Waits for the item to be on screen before waiting for the server: the menu
// click is handled asynchronously, so the queue can still look idle.
export const openCurrentPageInSidebar = async (page: Page, title: string) => {
    // Items in the sidebar have page menus too, so wait for the new page to
    // be the first one.
    await expect(page.locator(pageTitleLocator).first()).toHaveText(title);
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Keep open' }).click();
    await expect(page.locator('#right-sidebar').getByText(title).first()).toBeAttached();
    await waitForRemoteIdle(page);
};

/** What the page scrolls in: its own panel on a wide screen, all of the app on a phone. */
export const pageScroller = (page: Page) => page.locator(isNarrow(page) ? '#main-layout' : 'main');
