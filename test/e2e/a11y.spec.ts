import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, isNarrow, openCurrentPageInSidebar, waitForRemoteIdle } from './utils';
import { openSettings } from './state-utils';
import { blockingViolations } from './accessibility';

// Automatic accessibility sweep over the app's shared chrome and every
// top-level surface, in both themes. axe-core can only see a subset of real
// problems, so this is a floor, not a substitute for the keyboard and
// screen-reader pass in the design-loop checklist.

const toggleDarkTheme = async (page: Page) => {
    await page.keyboard.press('Alt+t');
    await expect(page.locator('html, body').first()).toBeVisible();
};

const surfaces: Record<string, (page: Page) => Promise<void>> = {
    'daily notes': async page => {
        await page.goto('/#/');
        await page.locator('[data-athens-ready="true"]').waitFor();
    },
    'a page with references': async page => {
        await page.goto('/#/page-t/Welcome');
        await page.getByRole('heading', { name: 'Welcome' }).waitFor();
    },
    'all pages': async page => {
        await page.goto('/#/pages');
        await page.getByRole('row').filter({ hasText: 'Welcome' }).first().waitFor();
    },
    ...Object.fromEntries(['Profile', 'AI agents', 'Look', 'Notifications', 'Reset', 'Name and color', 'People', 'Accounts', 'Graphs', 'Features', 'AI models', 'Sign-in', 'Storage and email', 'Status']
        .map(section => [`settings, ${section}`, async (page: Page) => {
            await page.goto('/#/pages');
            await page.locator('[data-athens-ready="true"]').waitFor();
            await openSettings(page, section);
        }])),
    'search': async page => {
        await page.goto('/#/pages');
        await page.keyboard.press('Control+k');
        await page.getByRole('dialog').waitFor();
    },
};

for (const dark of [false, true]) {
    test.describe(dark ? 'dark theme' : 'light theme', () => {
        test.beforeEach(async ({ page }) => {
            await bootWithFeatures(page, {
                queries: true, reactions: true, notifications: true,
                properties: true, coverPhoto: true, comments: true,
            });
            if (dark) {
                await toggleDarkTheme(page);
            }
        });

        test('right sidebar with two items open has no serious accessibility violations', async ({ page }) => {
            const stamp = `${dark ? 'dark' : 'light'} ${Date.now().toString(36)}`;
            const titles = [`axe one ${stamp}`, `axe two ${stamp}`];
            const sidebar = page.locator('#right-sidebar');
            const phone = isNarrow(page);
            for (const title of titles) {
                await createPage(page, title);
                await openCurrentPageInSidebar(page, title);
                // The phone's drawer covers the page.
                if (phone && title !== titles[1]) {
                    await sidebar.getByRole('button', { name: 'Close right sidebar' }).tap();
                    await expect(sidebar).toHaveCount(0);
                }
            }
            for (const title of titles) {
                await expect(sidebar.getByRole('button', { name: title, exact: true })).toBeVisible();
            }
            const violations = await blockingViolations(page);

            // The items are saved on the user's page, which other specs share.
            for (const title of titles) {
                const header = sidebar.getByRole('button', { name: title, exact: true }).locator('..');
                await header.getByRole('button', { name: 'Remove from sidebar' }).click();
                await expect(sidebar.getByRole('button', { name: title, exact: true })).toHaveCount(0);
                await waitForRemoteIdle(page);
            }
            expect(violations).toEqual([]);
        });

        for (const [name, open] of Object.entries(surfaces)) {
            test(`${name} has no serious accessibility violations`, async ({ page }) => {
                await open(page);
                expect(await blockingViolations(page)).toEqual([]);
            });
        }
    });
}
