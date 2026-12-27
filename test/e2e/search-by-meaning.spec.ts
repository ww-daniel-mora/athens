import { expect, Page, Route } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { athenaInputFieldLocator, bootWithFeatures, csrfHeaders, inputInAthena } from './utils';

// The server of these tests has no embedding service, so its two answers about it are
// made here.

const withSearchByMeaning = async (page: Page, answer: (route: Route) => Promise<void>) => {
  await page.route('**/api/v1/auth/session', async route => {
    const response = await route.fetch();
    const json = await response.json();
    await route.fulfill({ response, json: response.ok() ? { ...json, searchByMeaningEnabled: true } : json });
  });
  await page.route(url => url.searchParams.has('like'), answer);
  await bootWithFeatures(page);
};

/** Makes a page with these texts, and returns its blocks as the API gives them. */
const notes = async (page: Page, id: string, texts: string[]) => {
  const title = `House ${id}`;
  const response = await page.request.post('/api/v1/ops', {
    headers: csrfHeaders,
    data: {
      ops: [
        { type: 'page/new', title },
        ...texts.flatMap((string, n) => [
          { type: 'block/new', uid: `n${n}${id}`, position: { title, relation: 'last' } },
          { type: 'block/save', uid: `n${n}${id}`, string },
        ]),
      ],
    },
  });
  expect(response.status()).toBe(200);
  const { data } = await (await page.request.get(`/api/v1/blocks?text=${id}`)).json();
  return texts.map((_, n) => data.find((block: { uid: string }) => block.uid === `n${n}${id}`));
};

const answerTo = (page: Page, like: string) =>
  page.waitForResponse(response => new URL(response.url()).searchParams.get('like') === like);
const related = (page: Page) => page.getByRole('dialog').getByRole('group', { name: 'Related' });
const rows = (page: Page) => page.getByRole('dialog').locator('[data-active], button').filter({ hasText: /House|Create page/ });

test('related blocks come under the results, move nothing and repeat nothing', async ({ page }) => {
  const id = Date.now().toString(36);
  let found: object[] = [];
  let send = () => {};
  const asked = new Promise<void>(resolve => { send = resolve; });
  await withSearchByMeaning(page, async route => {
    // Enough for ten that are left when the 20 found by words are all repeats.
    expect(new URL(route.request().url()).searchParams.get('limit')).toBe('30');
    await asked;
    await route.fulfill({ json: { data: found, meta: { nextCursor: null } } });
  });
  const [heating, boiler, fridge] = await notes(page, id, [
    `heating repair ${id}`, `The boiler man comes on Thursday ${id}`, `The fridge makes a loud noise ${id}`,
  ]);
  found = [boiler, heating, fridge].map((block, n) => ({ ...block, score: 0.6 - n / 10 }));

  await inputInAthena(page, `heating repair ${id}`);
  await expect(rows(page)).toHaveCount(2);
  const place = () => rows(page).evaluateAll(all => all.slice(0, 2).map(row => {
    const { top, height } = row.getBoundingClientRect();
    return [Math.round(top), Math.round(height)];
  }));
  const before = await place();
  await expect(related(page)).toHaveCount(0);

  send();
  await expect(related(page).getByRole('button')).toHaveText([/boiler man/, /fridge/]);
  await expect(rows(page)).toHaveCount(4);
  expect(await place()).toEqual(before);
  await expect(rows(page).first()).toHaveAttribute('data-active', 'true');

  const { violations } = await new AxeBuilder({ page }).include('[aria-labelledby="athena-related"]').analyze();
  expect(violations.map(({ id: rule }) => rule)).toEqual([]);

  // One step up from the first row is the last, and Enter opens it.
  await page.press(athenaInputFieldLocator, 'ArrowUp');
  await expect(related(page).getByRole('button').last()).toHaveAttribute('data-active', 'true');
  await page.press(athenaInputFieldLocator, 'ArrowUp');
  await expect(related(page).getByRole('button').first()).toHaveAttribute('data-active', 'true');
  await page.press(athenaInputFieldLocator, 'Enter');
  await expect(page).toHaveURL(new RegExp(`${boiler.uid}$`));

  await inputInAthena(page, `heating repair ${id}`);
  await related(page).getByRole('button', { name: /fridge/ }).click();
  await expect(page).toHaveURL(new RegExp(`${fridge.uid}$`));

  // The box still has the rows of before for a moment.
  const answered = answerTo(page, `heating repair ${id}`);
  await inputInAthena(page, `heating repair ${id}`);
  await answered;
  await expect(related(page)).toBeVisible();
  await page.press(athenaInputFieldLocator, 'ArrowUp');
  await page.press(athenaInputFieldLocator, 'ArrowUp');
  await page.press(athenaInputFieldLocator, 'Shift+Enter');
  await expect(page.locator('#right-sidebar')).toContainText('boiler man');
  await expect(page).toHaveURL(new RegExp(`${fridge.uid}$`));
});

test('the search for words works while the embedding service is away, and nothing complains', async ({ page }) => {
  const id = Date.now().toString(36);
  await withSearchByMeaning(page, async route => {
    await route.fulfill({ status: 503, contentType: 'application/problem+json', json: { status: 503, title: 'Unavailable' } });
  });
  await notes(page, id, [`heating repair ${id}`]);
  const refused = answerTo(page, `heating repair ${id}`);
  await inputInAthena(page, `heating repair ${id}`);
  await refused;
  await expect(rows(page)).toHaveCount(2);
  // Long enough for a message to appear, if one came.
  await page.waitForTimeout(1_000);
  await expect(related(page)).toHaveCount(0);
  await expect(page.getByText("Couldn't search the blocks")).toHaveCount(0);
});
