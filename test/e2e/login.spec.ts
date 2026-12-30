import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures } from './utils';
import { openSettings } from './state-utils';

test('Enter in the password field logs in, and a wrong password says so', async ({ page }) => {
    await bootWithFeatures(page);
    await page.context().clearCookies();
    await page.goto('/#/login');
    await page.reload();
    await page.getByLabel('Email').fill('e2e@athens.test');
    await page.getByLabel('Password').fill('a wrong password');
    await page.getByLabel('Password').press('Enter');
    await expect(page.locator('form').getByText(/incorrect|invalid|wrong/i)).toBeVisible();

    await page.getByLabel('Password').fill('e2e-test-password-not-for-real-use');
    await page.getByLabel('Password').press('Enter');
    await expect(page.locator('[data-athens-ready="true"]')).toBeVisible();
});

test('The login page says why single sign-on did not work, once', async ({ page }) => {
    await bootWithFeatures(page);
    await page.context().clearCookies();
    await page.goto('/?oidc=not-invited');
    await expect(page.locator('form').getByText(/No account here uses that sign-in/)).toBeVisible();
    await expect(page).toHaveURL(url => !url.searchParams.has('oidc'));
});

test('Connecting single sign-on asks for the password and leaves only when it is right', async ({ page }) => {
    // The test server has no provider. The server's side is in oidc_test.clj and api_v1_test.clj.
    await page.route('**/api/v1/auth/session', async route => {
        const response = await route.fetch();
        await route.fulfill({ response, json: { ...await response.json(), oidcEnabled: true } });
    });
    await page.route('**/api/v1/auth/connect', async route => {
        const right = route.request().postDataJSON().password === 'the right one';
        await route.fulfill(right
            ? { status: 204 }
            : { status: 403, contentType: 'application/json', json: { detail: 'This is not your password.' } });
    });
    await page.route('**/oidc/login', route => route.fulfill({ contentType: 'text/html', body: 'the provider' }));
    await bootWithFeatures(page);

    await openSettings(page, 'Profile');
    await page.getByRole('button', { name: 'Connect single sign-on' }).click();
    await page.getByLabel('Your password').fill('a wrong one');
    await page.getByRole('button', { name: 'Continue' }).click();
    await expect(page.getByRole('alert').getByText('This is not your password.')).toBeVisible();

    await page.getByLabel('Your password').fill('the right one');
    await page.getByLabel('Your password').press('Enter');
    await expect(page.getByText('the provider')).toBeVisible();
});

test('A login that ended goes by single sign-on and comes back to the same place', async ({ page }) => {
    // The app loads four times, which takes Firefox some seconds each.
    test.setTimeout(90_000);
    let over = false;
    await page.route('**/api/v1/auth/session', async route => {
        if (over) return route.fulfill({ status: 401, contentType: 'application/json', json: { oidcEnabled: true } });
        const response = await route.fetch();
        const json = await response.json();
        return route.fulfill({ response, json: { ...json, oidcEnabled: true, user: { ...json.user, authMethod: 'oidc' } } });
    });
    // Who is still logged in at the provider is sent back at once, to the start page.
    let visits = 0;
    await page.route('**/oidc/login', route => {
        visits += 1;
        over = false;
        return route.fulfill({ contentType: 'text/html', body: '<script>location.replace("/")</script>' });
    });
    await bootWithFeatures(page);
    await page.goto('/#/pages');
    await expect(page.locator('[data-athens-ready="true"]')).toBeVisible();

    over = true;
    await page.reload();
    await expect(page.getByRole('columnheader', { name: /Title/ })).toBeVisible({ timeout: 30_000 });
    await expect(page).toHaveURL('/#/pages');
    expect(visits).toBe(1);
});
