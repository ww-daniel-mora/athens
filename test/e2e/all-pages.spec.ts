import { expect, type Locator } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage } from './utils';
import { visit, waitForStableLayout } from './state-utils';

// The table shows the dates when it has room for them, whatever the window's
// width: a sidebar takes room from the table, not from the window.
test('the pages table shows its date columns only when they fit', async ({ page }) => {
  await bootWithFeatures(page);
  await createPage(page, `all pages ${Date.now().toString(36)}`);
  await visit(page, '/pages');
  const created = page.getByRole('columnheader', { name: 'Created' });
  const fits = () => page.locator('[role=table] [role=presentation]').evaluate(el => el.scrollWidth <= el.clientWidth);

  for (const [width, shown] of [[1280, true], [900, false], [412, false]] as const) {
    await page.setViewportSize({ width, height: 900 });
    await waitForStableLayout(page);
    await expect(created, `${width}px wide`).toBeVisible({ visible: shown });
    expect(await fits(), `${width}px wide`).toBe(true);
  }
});

// Where the text of a cell is. A heading is a button, and its box must not
// push its text away from the column under it.
const textBox = (cell: Locator) => cell.evaluate(el => {
  const text = document.createTreeWalker(el, NodeFilter.SHOW_TEXT).nextNode();
  const range = document.createRange();
  range.selectNodeContents(text);
  return range.getBoundingClientRect().toJSON();
});

test('the pages table lines up its headings, columns and rows', async ({ page }) => {
  await bootWithFeatures(page);
  await createPage(page, `all pages ${Date.now().toString(36)}`);
  await visit(page, '/pages');

  for (const [width, columns] of [[1280, 4], [412, 2]] as const) {
    await page.setViewportSize({ width, height: 900 });
    await waitForStableLayout(page);
    const headings = page.getByRole('columnheader');
    const cells = page.locator('[role=row]').nth(1).getByRole('cell');
    await expect(headings).toHaveCount(columns);
    const middle = (box: DOMRect) => box.top + box.height / 2;
    const title = await textBox(cells.first());
    for (let column = 0; column < columns; column++) {
      const where = `column ${column + 1}, ${width}px wide`;
      const heading = await textBox(headings.nth(column));
      const cell = await textBox(cells.nth(column));
      expect(Math.abs(heading.left - cell.left), `${where}, under its heading`).toBeLessThan(1);
      expect(Math.abs(middle(title) - middle(cell)), `${where}, on the line of the title`).toBeLessThan(2);
    }
  }
});
