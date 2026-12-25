import { expect } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures } from './utils';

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
