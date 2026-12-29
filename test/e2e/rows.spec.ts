import { expect, type Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, csrfHeaders, isNarrow } from './utils';

// What stands beside a line of text is level with it.

const pageWithProperty = async (page: Page) => {
  const id = `${Date.now()}`;
  await bootWithFeatures(page, { properties: true });
  await createPage(page, `Rows ${id}`);
  const response = await page.request.post('/api/v1/ops', {
    headers: csrfHeaders,
    data: {
      ops: [
        { type: 'page/new', title: `Colour${id}` },
        { type: 'block/new', uid: `a${id}`, position: { title: `Rows ${id}`, relation: 'last' } },
        { type: 'block/new', uid: `v${id}`, position: { uid: `a${id}`, property: `Colour${id}` } },
        { type: 'block/save', uid: `v${id}`, string: 'red' },
      ],
    },
  });
  expect(response.status()).toBe(200);
  const body = page.locator('main .block-body:has(> .prop-name)').last();
  await expect(body).toContainText('red');
  return body;
};

test('the value of a property has room to be read on a phone', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const body = await pageWithProperty(page);
  const value = (await body.locator('> div:has(span.block)').boundingBox())!;
  expect(value.width).toBeGreaterThanOrEqual(64);
  expect(value.x + value.width).toBeLessThanOrEqual(390);
});

test('the name of a property is level with its value', async ({ page }) => {
  test.skip(isNarrow(page), 'The name has a line of its own there.');
  const body = await pageWithProperty(page);
  const apart = () => body.evaluate(el => {
    const top = (within: string, words: string) => {
      const texts = document.createTreeWalker(el.querySelector(within)!, NodeFilter.SHOW_TEXT);
      while (texts.nextNode()) {
        if (!texts.currentNode.textContent!.includes(words)) continue;
        const range = document.createRange();
        range.selectNodeContents(texts.currentNode);
        return range.getBoundingClientRect().top;
      }
      return NaN;
    };
    return Math.abs(top('.prop-name', 'Colour') - top('.block-content span', 'red'));
  });
  await expect.poll(apart).toBeLessThan(1);
});
