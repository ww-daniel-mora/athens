import { expect, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { bootWithFeatures, createPage, openCurrentPageInSidebar, waitForRemoteIdle } from './utils';
import { openLeftSidebar } from './state-utils';

// Automatic accessibility sweep over the app's shared chrome and every
// top-level surface, in both themes. axe-core can only see a subset of real
// problems, so this is a floor, not a substitute for the keyboard and
// screen-reader pass in the design-loop checklist.
//
// Only serious/critical violations fail the run. axe's moderate "region" /
// "landmark-one-main" / "page-has-heading-one" findings are page-structure
// advice that Athens's outliner shell doesn't satisfy yet; they are tracked
// in docs/UX_AUDIT_2026-10.md rather than gating every change.

const blockingViolations = async (page: Page) => {
    // Colours mid-fade (theme change, dialog entrance) are not what anyone
    // reads; measure once every finite animation and transition is over.
    await page.waitForFunction(() => document.getAnimations().every(a =>
        a.playState !== 'running' || a.effect?.getComputedTiming().iterations === Infinity));
    const results = await new AxeBuilder({ page })
        .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'])
        .analyze();
    return results.violations
        .filter(v => v.impact === 'serious' || v.impact === 'critical')
        .map(v => ({
            rule: v.id,
            impact: v.impact,
            targets: v.nodes.slice(0, 3).map(n => n.target.join(' ')),
        }));
};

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
    'settings': async page => {
        await page.goto('/#/pages');
        await page.locator('[data-athens-ready="true"]').waitFor();
        // The button lives in the left sidebar, a closed drawer on a phone.
        await openLeftSidebar(page);
        await page.getByRole('button', { name: 'Settings', exact: true }).click();
        await page.getByRole('dialog').waitFor();
    },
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
                properties: true, 'cover-photo': true, comments: true,
            });
            if (dark) {
                await toggleDarkTheme(page);
            }
        });

        test('right sidebar with two items open has no serious accessibility violations', async ({ page }) => {
            const stamp = `${dark ? 'dark' : 'light'} ${Date.now().toString(36)}`;
            const titles = [`axe one ${stamp}`, `axe two ${stamp}`];
            const sidebar = page.locator('#right-sidebar');
            const phone = page.viewportSize()!.width < 768;
            for (const title of titles) {
                await createPage(page, title);
                await openCurrentPageInSidebar(page, title);
                // Tap beside the phone's drawer to get back to the page.
                if (phone && title !== titles[1]) {
                    await page.touchscreen.tap(10, page.viewportSize()!.height / 2);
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
                await header.getByRole('button', { name: 'Close', exact: true }).last().click();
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
