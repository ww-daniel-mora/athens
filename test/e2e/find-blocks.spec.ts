import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import {
  athenaInputFieldLocator, bootWithFeatures, createPage, csrfHeaders, inputInAthena, waitForPageNavigation, waitForRemoteIdle,
} from './utils';

const change = async (page: Page, ops: object[]) => {
  const response = await page.request.post('/api/v1/ops', { headers: csrfHeaders, data: { ops } });
  expect(response.status()).toBe(200);
};

const text = async (page: Page, uid: string) =>
  (await (await page.request.get(`/api/v1/blocks/${uid}`)).json()).string;

test('search finds a block by its text, and a comment at the block that it is about', async ({ page }) => {
  const id = `${Date.now()}`;
  await bootWithFeatures(page, { comments: true });
  await change(page, [
    { type: 'page/new', title: `Found ${id}` },
    { type: 'page/new', title: ':comment/threads' },
    { type: 'block/new', uid: `a${id}`, position: { title: `Found ${id}`, relation: 'last' } },
    { type: 'block/save', uid: `a${id}`, string: `Go north ${id}` },
    { type: 'block/new', uid: `t${id}`, position: { uid: `a${id}`, property: ':comment/threads' } },
    { type: 'block/new', uid: `c${id}`, position: { uid: `t${id}`, relation: 'last' } },
    { type: 'block/save', uid: `c${id}`, string: `I agree ${id}` },
  ]);
  for (const words of [`NORTH ${id}`, `agree ${id}`]) {
    await inputInAthena(page, words);
    const result = page.locator('.athena-modal').getByRole('button', { name: `Found ${id}` });
    await expect(result).toHaveCount(1);
    await result.click();
    await expect(page).toHaveURL(new RegExp(`a${id}$`));
  }
});

test('Enter right after typing opens the page, whatever blocks are found later', async ({ page }) => {
  const title = `Quick ${Date.now()}`;
  await bootWithFeatures(page);
  await createPage(page, title);
  await inputInAthena(page, title);
  await page.press(athenaInputFieldLocator, 'Enter');
  await waitForPageNavigation(page, title);
});

test('unlinked references become links, one by one and all at once', async ({ page }) => {
  const id = `${Date.now()}`;
  const title = `C++ (${id})`;
  await bootWithFeatures(page);
  await createPage(page, title);
  await waitForRemoteIdle(page);
  await change(page, [
    { type: 'page/new', title: `Notes ${id}` },
    ...[`read c++ (${id})`, `again c++ (${id})`, `[[${title}]] and c++ (${id})`].flatMap((string, n) => [
      { type: 'block/new', uid: `u${n}${id}`, position: { title: `Notes ${id}`, relation: 'last' } },
      { type: 'block/save', uid: `u${n}${id}`, string },
    ]),
  ]);
  const list = page.locator('main').getByRole('button', { name: /Unlinked References/ });
  await list.click();
  const link = page.getByRole('button', { name: 'Link', exact: true });
  await expect(link).toHaveCount(3);
  await link.first().click();
  await expect(link).toHaveCount(2);
  await page.getByRole('button', { name: 'Link all' }).click();
  await expect(link).toHaveCount(0);
  await expect.poll(() => text(page, `u0${id}`)).toBe(`read [[${title}]]`);
  await expect.poll(() => text(page, `u1${id}`)).toBe(`again [[${title}]]`);
  await expect.poll(() => text(page, `u2${id}`)).toBe(`[[${title}]] and [[${title}]]`);
});
