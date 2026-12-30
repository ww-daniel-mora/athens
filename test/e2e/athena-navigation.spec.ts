import { expect } from '@playwright/test';
import { test } from './web-test';
import {
    createPage, deleteCurrentPage, inputInAthena, pageTitleLocator, athenaInputFieldLocator, waitForPageNavigation, waitForBoot, bootWithFeatures, waitForRemoteIdle
} from './utils';


test('athena create new page then enter', async ({ page }) => {
  const title = 'create-enter';
  // Plain blocks only. Declared rather than inherited: instance features
  // live in SecureStore's SQLite and outlive both the test and the backend
  // process, so without this the suite runs against whatever the previously
  // executed spec happened to leave switched on.
  await bootWithFeatures(page);
  await inputInAthena(page, title);

  // Press Enter
  await page.press(athenaInputFieldLocator, 'Enter');
  await waitForPageNavigation(page, title);

  await deleteCurrentPage(page);
});

test('clearing the search box clears the results and leaves the caret in it', async ({ page }) => {
  await waitForBoot(page);
  await inputInAthena(page, 'welcome');
  await expect(page.locator('[data-results] [data-row]').first()).toBeVisible();

  await page.getByRole('button', { name: 'Clear search' }).click();
  await expect(page.locator(athenaInputFieldLocator)).toHaveValue('');
  await expect(page.locator(athenaInputFieldLocator)).toBeFocused();
  await expect(page.locator('[data-results] [data-row]')).toHaveCount(0);
});

test('Enter on half a name opens the page that has it, and the new page is the row below', async ({ page }) => {
  const id = Date.now();
  await waitForBoot(page);
  await createPage(page, `Greenhouse${id}`);
  await inputInAthena(page, `house${id}`);
  const rows = page.locator('[data-results] [data-row]');
  await expect(rows).toHaveText([`Greenhouse${id}`, 'Create page']);
  await page.press(athenaInputFieldLocator, 'Enter');
  await waitForPageNavigation(page, `Greenhouse${id}`);

  await inputInAthena(page, `house${id}`);
  await expect(rows).toHaveCount(2);
  await page.press(athenaInputFieldLocator, 'ArrowDown');
  await page.press(athenaInputFieldLocator, 'Enter');
  await expect(page.locator(pageTitleLocator).first()).toHaveText(`house${id}`);
});

test('athena create new page then click create page', async ({ page }) => {
  const title = 'create-click';
  await waitForBoot(page);
  await inputInAthena(page, title);

  await page.getByRole('dialog').getByRole('button', { name: 'Create page' }).click();
  await waitForPageNavigation(page, title);

  await deleteCurrentPage(page);
});

test('athena search block then enter on result', async ({ page }) => {
  const title = 'Welcome to Athens, Open-Source Networked Thought!';
  await waitForBoot(page);
  await inputInAthena(page, title);

  await page.locator('.athena-modal').getByRole('button', { name: title }).waitFor();
  // Press Enter
  await page.press(athenaInputFieldLocator, 'Enter');

  await waitForPageNavigation(page, title);
});

test('athena search block then click on result', async ({ page }) => {
  const title = 'Welcome to Athens, Open-Source Networked Thought!';
  await waitForBoot(page);
  await inputInAthena(page, 'welcome');
  // Click text=WelcomeWelcome to Athens, Open-Source Networked Thought!
  await page.click('text=' + title);
  await waitForPageNavigation(page, title);
});

test('a newly created page is still there after a reload', async ({ page }) => {
  const title = `create-reload-${Date.now()}`;
  await waitForBoot(page);
  await inputInAthena(page, title);
  await page.press(athenaInputFieldLocator, 'Enter');
  await waitForPageNavigation(page, title);
  await waitForRemoteIdle(page);

  await page.reload();
  await waitForPageNavigation(page, title);

  await deleteCurrentPage(page);
});

test('"Create page" with the title of a day makes the day and opens it', async ({ page }) => {
  await bootWithFeatures(page);
  // A day of its own for each run: the backend keeps its pages between tests.
  const title = `April 14, ${2100 + (Date.now() % 7000)}`;
  await inputInAthena(page, title);
  await page.getByRole('dialog').getByRole('button', { name: 'Create page' }).click();

  await expect(page).toHaveURL(new RegExp(`/page/04-14-`));
  await expect(page.locator(pageTitleLocator).first()).toHaveText(title);
});
