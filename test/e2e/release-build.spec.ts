import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, saveLastBlockAndEnter, exactBlock } from './utils';

// CI runs this over the release build (`yarn prod`); the other specs run over
// the development build, which needs eval.
// This test replaces the page's response, after which Chrome no longer counts
// the page as local and refuses its connection to the local server.
test.use({ launchOptions: { args: ['--disable-features=LocalNetworkAccessChecks'] } });

test('the release build works under the policy a real server sends', async ({ page, request }) => {
    const app = await (await request.get('/js/compiled/app.js')).text();
    test.skip(app.includes('SHADOW_ENV'), 'this is the development build');

    const blocked: string[] = [];
    await page.exposeFunction('reportBlocked', (what: string) => { blocked.push(what); });
    await page.addInitScript(() => document.addEventListener('securitypolicyviolation', e =>
        (window as any).reportBlocked(`${e.violatedDirective}: ${e.blockedURI} ${e.sourceFile}:${e.lineNumber}`)));
    // The test server runs with ATHENS_DEBUG, which allows eval.
    let strict = 0;
    await page.route('**/*', async route => {
        if (route.request().resourceType() !== 'document') return route.fallback();
        const response = await route.fetch();
        const policy = response.headers()['content-security-policy'].replace(" 'unsafe-eval'", '');
        strict++;
        return route.fulfill({ response, headers: { ...response.headers(), 'content-security-policy': policy } });
    });

    await bootWithFeatures(page);
    await createPage(page, 'release build');
    await page.locator('.block-container').first().click();
    await saveLastBlockAndEnter(page, 'still **works**');
    await expect(exactBlock(page, 'still works')).toBeVisible();
    expect(strict).toBeGreaterThan(0);
    expect(blocked).toEqual([]);
});
