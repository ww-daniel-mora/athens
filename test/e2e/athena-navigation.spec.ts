import { expect } from '@playwright/test';
import { test } from './web-test';
import {
    deleteCurrentPage, inputInAthena, pageTitleLocator, athenaInputFieldLocator, waitForPageNavigation, waitForBoot, bootWithFeatures, waitForRemoteIdle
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

test('athena create new page then click create page', async ({ page }) => {
  const title = 'create-click';
  await waitForBoot(page);
  await inputInAthena(page, title);

  await page.click('text=Create page' + title);
  await waitForPageNavigation(page, title);

  await deleteCurrentPage(page);
});

test('athena search block then enter on result', async ({ page }) => {
  const title = 'Welcome to Athens, Open-Source Networked Thought!';
  await waitForBoot(page);
  await inputInAthena(page, 'welcome');

  // Press ArrowDown
  await page.press(athenaInputFieldLocator, 'ArrowDown');
  // Press ArrowDown
  await page.press(athenaInputFieldLocator, 'ArrowDown');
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
