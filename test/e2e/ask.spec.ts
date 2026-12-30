import { expect, Page, Route } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { athenaInputFieldLocator, csrfHeaders, pretendServices, setFeatures, waitForBoot } from './utils';

// The server of these tests has no language model, so its answers are made here.

const model = { model: 'Small-4B', host: 'models.test' };
const question = 'What did the new boiler cost?';

const box = (page: Page) => page.getByRole('dialog');
const field = (page: Page) => page.locator(athenaInputFieldLocator);
const answerTo = (page: Page) => box(page).getByRole('group', { name: 'Answer' });
const rows = (page: Page) => box(page).locator('[data-results] [data-row]');
const askRow = (page: Page) => box(page).getByRole('button', { name: 'Ask your notes' });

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

test('a question gets an answer after a pause, in a place that is there before, and then a fuller one', async ({ page }) => {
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
  await expect(field(page)).toBeFocused();
  // Half of it is a question as well. Nobody asks for that.
  await page.keyboard.type(question, { delay: 20 });
  await expect(answerTo(page)).toBeVisible();
  const createPage = box(page).getByRole('button', { name: 'Create page' });
  const place = await createPage.boundingBox();
  await expect.poll(() => asked).toEqual([{ question, today: expect.stringMatching(/^\w+ \d\d, \d{4}$/) }]);
  await expect(answerTo(page)).toContainText('Asking Small-4B at models.test');
  expect(await violations(page)).toEqual([]);
  send();
  await expect(answerTo(page)).toContainText('It cost 240 euros 1.');
  await expect(answerTo(page)).toContainText('By Small-4B');
  expect(await createPage.boundingBox()).toEqual(place);
  await expect(field(page)).toBeFocused();
  expect(await violations(page)).toEqual([]);

  // Enter makes no page of a question, and does not ask it again.
  await page.keyboard.press('Enter');
  await expect(answerTo(page)).toBeVisible();
  expect(asked).toHaveLength(1);

  await box(page).getByRole('button', { name: 'Look further' }).click();
  await expect(answerTo(page)).toContainText('It was 300 euros with the work');
  expect(asked[1]).toMatchObject({ question, before: { text: 'It cost 240 euros [1].', blocks: [source.uid] } });

  // A block closes the box, and the answer is one press away after that.
  await answerTo(page).getByRole('button', { name: source.string }).last().click();
  await expect(box(page)).toHaveCount(0);
  await expect(page).toHaveURL(new RegExp(`${source.uid}$`));
  await page.keyboard.press('ControlOrMeta+k');
  await box(page).getByRole('group', { name: 'Recent' }).getByRole('button', { name: question }).click();
  await expect(field(page)).toHaveValue(question);
  await expect(answerTo(page)).toContainText('It was 300 euros with the work');
  expect(asked).toHaveLength(2);
});

test('only a question that is in no title is asked by itself', async ({ page }) => {
  const asked: string[] = [];
  await withAsk(page, async route => {
    asked.push(route.request().postDataJSON().question);
    await route.fulfill({ json: { text: null, blocks: [] } });
  });
  const { page: { title } } = await note(page);

  await page.keyboard.press('ControlOrMeta+k');
  await field(page).fill(title);
  await expect(rows(page).first()).toHaveText(title);
  await expect(askRow(page)).toBeVisible();
  // Longer than the pause.
  await page.waitForTimeout(1_500);
  expect(asked).toEqual([]);

  // A person can ask about any words.
  await askRow(page).click();
  await expect(answerTo(page)).toContainText('Nothing in your notes fits this question.');
  expect(asked).toEqual([title]);

  // Other words, and it is a list again.
  await field(page).fill('boiler');
  await expect(answerTo(page)).toHaveCount(0);
  await expect(askRow(page)).toBeVisible();
});

test('Enter asks at once, and typing on drops the answer that is on its way', async ({ page }) => {
  const asked: string[] = [];
  let send = () => {};
  const read = new Promise<void>(resolve => { send = resolve; });
  await withAsk(page, async route => {
    const { question: text } = route.request().postDataJSON();
    asked.push(text);
    if (text === 'Who came?') await read;
    await route.fulfill({ json: { text: `About ${text}`, blocks: [] } });
  });
  await page.keyboard.press('ControlOrMeta+k');
  await field(page).fill('Who came?');
  await field(page).press('Enter');
  await expect.poll(() => asked, { timeout: 800 }).toEqual(['Who came?']);

  await field(page).fill('Who came on Friday?');
  send();
  await expect(answerTo(page)).toContainText('About Who came on Friday?');
  expect(asked).toEqual(['Who came?', 'Who came on Friday?']);
});

test('a server without an answer says so, and the question can be asked again or stopped', async ({ page }) => {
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
  await page.keyboard.press('ControlOrMeta+k');
  await field(page).fill(question);
  await expect(answerTo(page)).toContainText('The language model did not answer. Try again later.');
  await box(page).getByRole('button', { name: 'Try again' }).click();
  await expect(answerTo(page)).toContainText('Asking Small-4B');
  await box(page).getByRole('button', { name: 'Stop' }).click();
  await expect(answerTo(page)).toHaveCount(0);
  await expect(askRow(page)).toBeVisible();
  await expect(field(page)).toHaveValue(question);
});

const expectNoAsk = async (page: Page) => {
  await page.keyboard.press('ControlOrMeta+k');
  await field(page).fill(question);
  await expect(rows(page).first()).toHaveText('Create page');
  await expect(askRow(page)).toHaveCount(0);
  await expect(answerTo(page)).toHaveCount(0);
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
