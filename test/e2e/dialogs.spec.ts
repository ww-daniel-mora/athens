import { expect } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot } from './utils';

// A dialog that fades out can leave its backdrop behind, swallowing clicks:
// when the page is busy the fade ends before anything listens for its end. That
// race is too rare to test directly, so this holds the styles to the rule that
// avoids it, no exit animation.
for (const [name, event] of [['help', 'help/toggle'], ['settings', 'settings/toggle-open'], ['search', 'athena/toggle']]) {
    test(`the ${name} dialog closes without an exit animation`, async ({ page }) => {
        await waitForBoot(page);
        await page.evaluate(([ns, key]) => {
            const w: any = window;
            const c = w.cljs.core;
            w.re_frame.core.dispatch(c.vector(c.keyword(ns, key)));
        }, event.split('/'));
        await expect(page.getByRole('dialog')).toBeVisible();

        const exits = await page.locator('[data-scope="dialog"]:is([data-part="backdrop"], [data-part="content"])')
            .evaluateAll(parts => parts.map(part => {
                part.setAttribute('data-state', 'closed');
                return `${part.getAttribute('data-part')}: ${getComputedStyle(part).animationName}`;
            }));
        expect(exits.sort()).toEqual(['backdrop: none', 'content: none']);
    });
}

test('opening settings leaves the page behind it mounted', async ({ page }) => {
    await waitForBoot(page);
    const layout = page.locator('#main-layout');
    await layout.evaluate((el: any) => { el.__before = true; });
    await page.evaluate(() => {
        const w: any = window;
        const c = w.cljs.core;
        w.re_frame.core.dispatch(c.vector(c.keyword('settings', 'toggle-open')));
    });
    await expect(page.getByRole('dialog')).toBeVisible();
    expect(await layout.evaluate((el: any) => el.__before)).toBe(true);
});

test('the help lists every keyboard shortcut', async ({ page }) => {
    await waitForBoot(page);
    // Not with the button: on a phone it is in a menu.
    await page.evaluate(() => {
        const w: any = window;
        const c = w.cljs.core;
        w.re_frame.core.dispatch(c.vector(c.keyword('help', 'toggle')));
    });
    const help = page.getByRole('dialog').filter({ hasText: 'Keyboard Shortcuts' });
    for (const name of ['Comment on block', 'Open Settings', 'Open Daily Notes', 'Open Graph', 'Open All Pages', 'Toggle Theme']) {
        await expect(help.getByText(name, { exact: true })).toBeVisible();
    }
});
