import { Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';

/**
 * What axe-core finds on the page now, serious and critical only. Its moderate "region",
 * "landmark-one-main" and "page-has-heading-one" findings are advice about the structure of
 * a page that an outliner does not follow.
 */
export const blockingViolations = async (page: Page) => {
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
