import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, exactBlock, indentLastBlock, saveLastBlockAndEnter, waitForRemoteIdle } from './utils';

// The touch projects run this with the mouse too, which covers the drag source
// and drop targets in the touch layout but not the long press that starts a drag
// by finger: emulated touch starts no native drag, so that is a device check.

const row = (page: Page, text: string) =>
    page.locator('.block-container').filter({ has: exactBlock(page, text) }).last();

// Drops a block, by its bullet, at a point of another block's row.
const dragBullet = async (page: Page, from: string, to: string, half: 'upper' | 'lower') => {
    const bullet = (await row(page, from).locator('.anchor').first().boundingBox())!;
    const text = (await exactBlock(page, to).boundingBox())!;
    const target = (await row(page, to).boundingBox())!;
    const y = text.y + text.height * (half === 'upper' ? 0.1 : 0.9);
    await page.mouse.move(bullet.x + bullet.width / 2, bullet.y + bullet.height / 2);
    await page.mouse.down();
    await page.mouse.move(target.x + 30, y, { steps: 10 });
    await page.mouse.move(target.x + 31, y);
    await page.mouse.up();
    await waitForRemoteIdle(page);
};

// Every block with text, indented by its depth. Leaves out the empty block that Enter opens.
const outline = (page: Page) => page.locator('main .block-container').evaluateAll(els => els.map(el => {
    let depth = 0;
    for (let p = el.parentElement; p; p = p.parentElement) if (p.matches('.block-container')) depth++;
    return '-'.repeat(depth) + (el.querySelector('span.block')?.textContent ?? '');
}).filter(line => !/^-*$/.test(line)));

test('dragging a block moves it, but never into itself', async ({ page }) => {
    await bootWithFeatures(page);
    await createPage(page, `drag ${Date.now()}`);
    await page.locator('.block-container').first().click();
    await saveLastBlockAndEnter(page, 'first');
    await saveLastBlockAndEnter(page, 'parent');
    await indentLastBlock(page);
    await saveLastBlockAndEnter(page, 'child');
    await page.keyboard.press('Escape');
    const before = await outline(page);
    expect(before).toEqual(['first', 'parent', '-child']);

    for (const half of ['upper', 'lower'] as const) {
        await dragBullet(page, 'parent', 'child', half);
        expect(await outline(page)).toEqual(before);
    }

    await dragBullet(page, 'parent', 'first', 'upper');
    await expect.poll(() => outline(page)).toEqual(['parent', '-child', 'first']);
});
