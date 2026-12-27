import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, menuButtonLocator } from './utils';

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

    const settings = page.getByRole('button', { name: 'Settings', exact: true });
    if (!await settings.isVisible()) {
        await page.locator(menuButtonLocator).first().click();
    }
    await settings.click();
    await page.getByRole('button', { name: 'Connect single sign-on' }).click();
    await page.getByLabel('Your password').fill('a wrong one');
    await page.getByRole('button', { name: 'Continue' }).click();
    await expect(page.getByRole('alert').getByText('This is not your password.')).toBeVisible();

    await page.getByLabel('Your password').fill('the right one');
    await page.getByLabel('Your password').press('Enter');
    await expect(page.getByText('the provider')).toBeVisible();
});
