import { expect, Page, Route } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { athenaInputFieldLocator, csrfHeaders, menuButtonLocator, pretendServices, setFeatures, waitForBoot } from './utils';

// The server of these tests has no language model, so its answers are made here.

const model = { model: 'Small-4B', host: 'models.test' };
const question = 'What did the new boiler cost?';

const box = (page: Page) => page.getByRole('dialog');
const field = (page: Page) => box(page).getByRole('textbox', { name: 'Your question' });
const lineTo = (page: Page, name: RegExp) => box(page).getByRole('button', { name });

const letAgents = async (page: Page, access: 'none' | 'read') => {
  const { data: [graph] } = await (await page.request.get('/api/v1/graphs')).json();
  const response = await page.request.put(`/api/v1/graphs/${graph.uid}/agents`, { headers: csrfHeaders, data: { access } });
  expect(response.ok()).toBe(true);
};

/** Boots twice, as the client reads the features and the graphs when it starts, and the first boot signs in. */
const bootWithAgents = async (page: Page, access: 'none' | 'read') => {
  await waitForBoot(page);
  await setFeatures(page);
  await letAgents(page, access);
  await waitForBoot(page);
};

/** Boots with Ask, whose answers `answer` gives. */
const withAsk = async (page: Page, answer: (route: Route) => Promise<void>) => {
  await pretendServices(page, { ask: model });
  await page.route('**/api/v1/answers', answer);
  await bootWithAgents(page, 'read');
};

/** Makes a page with a note, and returns its block as an answer has it. */
const note = async (page: Page) => {
  const id = Date.now().toString(36);
  const title = `Boiler ${id}`;
  const string = `The boiler was 240 euros ${id}`;
  const response = await page.request.post('/api/v1/ops', {
    headers: csrfHeaders,
    data: {
      ops: [
        { type: 'page/new', title },
        { type: 'block/new', uid: `n${id}`, position: { title, relation: 'last' } },
        { type: 'block/save', uid: `n${id}`, string },
      ],
    },
  });
  expect(response.status()).toBe(200);
  const { data } = await (await page.request.get(`/api/v1/blocks?text=${id}`)).json();
  return data.find((block: { uid: string }) => block.uid === `n${id}`);
};

const violations = async (page: Page) =>
  (await new AxeBuilder({ page }).include('.athena-modal').analyze()).violations.map(({ id }) => id);

test.afterEach(async ({ page }) => letAgents(page, 'none'));

test('a question goes from search to Ask, gets an answer and then a fuller one', async ({ page }) => {
  const asked: { question: string, before?: object, today: string }[] = [];
  let source: { uid: string, string: string };
  let send = () => {};
  const read = new Promise<void>(resolve => { send = resolve; });
  await withAsk(page, async route => {
    const body = route.request().postDataJSON();
    asked.push(body);
    if (!body.before) await read;
    await route.fulfill({ json: { text: body.before ? 'It was 300 euros with the work [1].' : 'It cost 240 euros [1].', blocks: [source] } });
  });
  source = await note(page);

  await page.keyboard.press('ControlOrMeta+k');
  await page.fill(athenaInputFieldLocator, question);
  await expect(lineTo(page, /^Ask/)).toContainText(question);
  expect(await violations(page)).toEqual([]);
  await page.keyboard.press('ControlOrMeta+Shift+k');

  // The question is on its way at once, without a second Enter.
  await expect(field(page)).toHaveValue(question);
  await expect(box(page).getByRole('status')).toContainText('Reading what fits');
  send();
  await expect(box(page).getByRole('status')).toContainText('It cost 240 euros 1.');
  await expect(box(page).getByRole('status')).toContainText('Written by Small-4B');
  expect(asked).toEqual([{ question, today: expect.stringMatching(/^\w+ \d\d, \d{4}$/) }]);
  expect(await violations(page)).toEqual([]);

  await box(page).getByRole('button', { name: 'Look further' }).click();
  await expect(box(page).getByRole('status')).toContainText('It was 300 euros with the work');
  expect(asked[1]).toMatchObject({ question, before: { text: 'It cost 240 euros [1].', blocks: [source.uid] } });

  // The answer is there again after the box was closed.
  await page.keyboard.press('Escape');
  await expect(box(page)).toHaveCount(0);
  await page.keyboard.press('ControlOrMeta+Shift+k');
  await expect(box(page).getByRole('status')).toContainText('It was 300 euros with the work');

  await box(page).getByRole('region', { name: 'From these blocks' }).getByRole('button').click();
  await expect(box(page)).toHaveCount(0);
  await expect(page).toHaveURL(new RegExp(`${source.uid}$`));
});

test('the keys and the last line lead from one view to the other, with the words', async ({ page }) => {
  await withAsk(page, route => route.fulfill({ json: { text: null, blocks: [] } }));

  await page.keyboard.press('ControlOrMeta+Shift+k');
  await expect(field(page)).toBeFocused();
  await expect(box(page)).toContainText('models.test');
  await page.keyboard.type('boiler');
  await page.keyboard.press('ControlOrMeta+k');
  await expect(page.locator(athenaInputFieldLocator)).toHaveValue('boiler');
  await expect(page.locator(athenaInputFieldLocator)).toBeFocused();
  await expect(box(page)).toContainText(/Create page\s*boiler/);

  await lineTo(page, /^Ask/).click();
  await expect(box(page).getByRole('status')).toContainText('Nothing in your notes fits this question.');
  await lineTo(page, /^Search for/).click();
  await expect(page.locator(athenaInputFieldLocator)).toHaveValue('boiler');

  // Enter belongs to search here.
  await page.keyboard.press('Enter');
  await expect(box(page)).toHaveCount(0);

  await page.keyboard.press('ControlOrMeta+k');
  await expect(page.locator(athenaInputFieldLocator)).toHaveValue('');
  await page.keyboard.press('ControlOrMeta+k');
  await expect(box(page)).toHaveCount(0);
});

test('a server without an answer says so, and the question can be asked again or dropped', async ({ page }) => {
  let answers = 0;
  await withAsk(page, async route => {
    answers += 1;
    if (answers === 1) {
      await route.fulfill({
        status: 503,
        json: { type: 'about:blank', status: 503, title: 'Unavailable', detail: 'The language model did not answer. Try again later.' },
      });
    }
    // The second question gets no answer.
  });
  await page.keyboard.press('ControlOrMeta+Shift+k');
  await expect(field(page)).toBeFocused();
  await page.keyboard.type(question);
  await page.keyboard.press('Enter');
  await expect(box(page).getByRole('status')).toContainText('The language model did not answer. Try again later.');
  await box(page).getByRole('button', { name: 'Try again' }).click();
  await expect(box(page).getByRole('status')).toContainText('Reading what fits');
  await box(page).getByRole('button', { name: 'Stop' }).click();
  await expect(box(page).getByRole('status')).toContainText('models.test');
  await expect(field(page)).toHaveValue(question);
});

const expectNoAsk = async (page: Page) => {
  await page.keyboard.press('ControlOrMeta+Shift+k');
  await page.waitForTimeout(300);
  await expect(box(page)).toHaveCount(0);
  await page.keyboard.press('ControlOrMeta+k');
  await page.fill(athenaInputFieldLocator, 'boiler');
  await expect(box(page)).toContainText(/Create page\s*boiler/);
  await expect(lineTo(page, /^Ask/)).toHaveCount(0);
  await page.keyboard.press('Escape');
};

test('there is no Ask in a graph that is closed to agents, or without a language model', async ({ page }) => {
  await bootWithAgents(page, 'read');
  await expectNoAsk(page);

  await pretendServices(page, { ask: model });
  await letAgents(page, 'none');
  await waitForBoot(page);
  await expectNoAsk(page);
});

test('the menu leads to Ask', async ({ page }) => {
  await withAsk(page, route => route.fulfill({ json: { text: null, blocks: [] } }));
  const ask = page.getByRole('button', { name: 'Ask', exact: true });
  if (!await ask.isVisible()) await page.locator(menuButtonLocator).first().click();
  await ask.click();
  await expect(field(page)).toBeVisible();
});
