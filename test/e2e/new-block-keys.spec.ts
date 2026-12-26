import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, focusBlockEditor, waitForRemoteIdle } from './utils';
import { createType, runTypeCommand, stamp } from './types-utils';

// Enter and Backspace move the caret to another block. A phone keyboard or a
// fast typist sends the next key before a frame passes, so each test sends the
// command and that key in one browser task.

const editor = 'main textarea.block-input-textarea:focus';

type Outline = { string: string, children?: Outline[] };

const outline = (page: Page, title: string) => page.evaluate((prefix) => {
  const trim = (node: any): any => node.children.length
    ? { string: node.string, children: node.children.map(trim) }
    : { string: node.string };
  return (window as any).__ATHENS_BEHAVIOR__.snapshot(prefix)[0].children.map(trim);
}, title);

const sendInOneTask = (page: Page, keys: string[]) => page.evaluate((list) => {
  const codes: Record<string, number> = { Enter: 13, Backspace: 8, Delete: 46, Tab: 9, 'Shift+Tab': 9 };
  for (const key of list) {
    if (key in codes) {
      const taken = !document.activeElement!.dispatchEvent(new KeyboardEvent('keydown',
        { key: key.replace('Shift+', ''), shiftKey: key.startsWith('Shift+'), keyCode: codes[key], bubbles: true, cancelable: true } as KeyboardEventInit));
      // A browser acts only on a real key. This does what it would do next.
      if (!taken && key === 'Backspace') document.execCommand('delete');
      if (!taken && key === 'Delete') document.execCommand('forwardDelete');
    } else {
      document.execCommand('insertText', false, key);
    }
  }
}, keys);

const setCaret = (page: Page, index: number) =>
  page.locator(editor).evaluate((el: HTMLTextAreaElement, at) => el.setSelectionRange(at, at), index);

// Makes later timers the test's own, so that it can run the editor's 2s
// autosave at a chosen moment. Call it after the last click: a fake clock can
// hold the events a click queues back past the next key.
const takeClock = async (page: Page) => {
  await waitForRemoteIdle(page);
  await page.clock.install();
};

const newPage = async (page: Page) => {
  const title = `keys-${stamp()}`;
  await bootWithFeatures(page);
  await createPage(page, title);
  await page.locator('main .block-body').first().click();
  await expect(page.locator(editor)).toBeFocused();
  return title;
};

const enterAndWait = async (page: Page) => {
  const previous = await page.locator(editor).getAttribute('id');
  await page.keyboard.press('Enter');
  await expect(page.locator(editor)).not.toHaveAttribute('id', previous!);
};

// Lets every pending autosave run, then compares the graph.
const expectOutline = async (page: Page, title: string, expected: Outline[]) => {
  await page.clock.fastForward(3_000);
  await page.locator(editor).evaluateAll((els: HTMLElement[]) => els.forEach((el) => el.blur()));
  await waitForRemoteIdle(page);
  await expect.poll(() => outline(page, title)).toEqual(expected);
};

test('Enter at the end of a block: the next letter is in the new block', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await sendInOneTask(page, ['Enter', 'x']);
  await expect(page.locator(editor)).toHaveValue('x');
  await expectOutline(page, title, [{ string: 'alpha' }, { string: 'x' }]);
});

test('Enter in the middle of a block: the next letter starts the second half', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alphabeta');
  await setCaret(page, 5);
  await sendInOneTask(page, ['Enter', 'x']);
  await expect(page.locator(editor)).toHaveValue('xbeta');
  await expectOutline(page, title, [{ string: 'alpha' }, { string: 'xbeta' }]);
});

test('Enter at the start of a block: the next letter is in the block above', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await setCaret(page, 0);
  await sendInOneTask(page, ['Enter', 'x']);
  await expectOutline(page, title, [{ string: 'x' }, { string: 'alpha' }]);
});

test('Enter on a block with children: the next letter is in the new first child', async ({ page }) => {
  const title = await newPage(page);
  await page.keyboard.type('parent');
  await enterAndWait(page);
  await page.keyboard.type('child');
  await page.keyboard.press('Tab');
  await expect.poll(() => outline(page, title))
    .toEqual([{ string: 'parent', children: [{ string: 'child' }] }]);
  await focusBlockEditor(page, 'parent');
  await takeClock(page);
  await setCaret(page, 6);
  await sendInOneTask(page, ['Enter', 'x']);
  await expect(page.locator(editor)).toHaveValue('x');
  await expectOutline(page, title, [{ string: 'parent', children: [{ string: 'x' }, { string: 'child' }] }]);
});

test('Enter on an empty child outdents it and keeps the next letter', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('parent');
  await enterAndWait(page);
  await page.keyboard.press('Tab');
  await expect.poll(() => outline(page, title))
    .toEqual([{ string: 'parent', children: [{ string: '' }] }]);
  await expect(page.locator(editor)).toHaveValue('');
  await sendInOneTask(page, ['Enter', 'x']);
  await expectOutline(page, title, [{ string: 'parent' }, { string: 'x' }]);
});

test('Enter twice and a letter make two new blocks', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await sendInOneTask(page, ['Enter', 'x', 'Enter', 'y']);
  await expectOutline(page, title, [{ string: 'alpha' }, { string: 'x' }, { string: 'y' }]);
});

test('Enter in an embed: the next letter is in the new block', async ({ page }) => {
  const title = await newPage(page);
  await page.keyboard.type('source');
  const uid = (await page.locator(editor).getAttribute('id'))!.replace('editable-uid-', '');
  await enterAndWait(page);
  const embed = `{{[[embed]]: ((${uid}))}}`;
  await page.keyboard.insertText(embed);
  await enterAndWait(page);
  await page.locator('main .block-embed .block-content').first().click();
  await expect(page.locator(editor)).toHaveValue('source');
  await takeClock(page);
  await setCaret(page, 6);
  await sendInOneTask(page, ['Enter', 'x']);
  await expect(page.locator(editor)).toHaveValue('x');
  // Under the block that the embed shows: one beside it would not be in the embed.
  await expectOutline(page, title, [{ string: 'source', children: [{ string: 'x' }] }, { string: embed }, { string: '' }]);
});

test('Backspace at the start of an embedded block leaves it where it is', async ({ page }) => {
  const title = await newPage(page);
  await page.keyboard.type('before');
  await enterAndWait(page);
  await page.keyboard.type('source');
  const uid = (await page.locator(editor).getAttribute('id'))!.replace('editable-uid-', '');
  await enterAndWait(page);
  const embed = `{{[[embed]]: ((${uid}))}}`;
  await page.keyboard.insertText(embed);
  await enterAndWait(page);
  await page.locator('main .block-embed .block-content').first().click();
  await expect(page.locator(editor)).toHaveValue('source');
  await setCaret(page, 0);
  await page.keyboard.press('Backspace');
  await page.keyboard.type('x');
  await expect(page.locator(editor)).toHaveValue('xsource');
  await page.keyboard.press('Escape');
  await expectOutline(page, title, [{ string: 'before' }, { string: 'xsource' }, { string: embed }, { string: '' }]);
});

test('Enter in a linked reference: the next letter is under the block that it shows', async ({ page }) => {
  const title = await newPage(page);
  const target = `${title}-target`;
  await page.keyboard.insertText(`see [[${target}]]`);
  await page.keyboard.press('Escape');
  await waitForRemoteIdle(page);
  await createPage(page, target);
  await page.locator('main .block-embed .block-content').first().click({ position: { x: 5, y: 5 } });
  await expect(page.locator(editor)).toHaveValue(`see [[${target}]]`);
  await setCaret(page, 0);
  await page.keyboard.press('Backspace');
  await takeClock(page);
  await setCaret(page, `see [[${target}]]`.length);
  await sendInOneTask(page, ['Enter', 'x']);
  await expect(page.locator(editor)).toHaveValue('x');
  await expectOutline(page, title, [{ string: `see [[${target}]]`, children: [{ string: 'x' }] }]);
});

test('Enter in an embed of a block with children: the next letter is in its new first child', async ({ page }) => {
  const title = await newPage(page);
  await page.keyboard.type('source');
  const uid = (await page.locator(editor).getAttribute('id'))!.replace('editable-uid-', '');
  await enterAndWait(page);
  await page.keyboard.type('child');
  await page.keyboard.press('Tab');
  await expect.poll(() => outline(page, title))
    .toEqual([{ string: 'source', children: [{ string: 'child' }] }]);
  await enterAndWait(page);
  await page.keyboard.press('Shift+Tab');
  await expect.poll(() => outline(page, title))
    .toEqual([{ string: 'source', children: [{ string: 'child' }] }, { string: '' }]);
  const embed = `{{[[embed]]: ((${uid}))}}`;
  await page.keyboard.insertText(embed);
  await enterAndWait(page);
  await page.locator('main .block-embed .block-content').first().click();
  await expect(page.locator(editor)).toHaveValue('source');
  await takeClock(page);
  await setCaret(page, 6);
  await sendInOneTask(page, ['Enter', 'x']);
  await expect(page.locator(editor)).toHaveValue('x');
  await expectOutline(page, title, [
    { string: 'source', children: [{ string: 'x' }, { string: 'child' }] },
    { string: embed },
    { string: '' },
  ]);
});

test('Backspace that merges two blocks keeps the next letter at the join', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await enterAndWait(page);
  await page.keyboard.type('beta');
  await setCaret(page, 0);
  await sendInOneTask(page, ['Backspace', 'x']);
  await expect(page.locator(editor)).toHaveValue('alphaxbeta');
  await expectOutline(page, title, [{ string: 'alphaxbeta' }]);
});

test('Backspace on an empty block puts the next letter in the block above', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await enterAndWait(page);
  await sendInOneTask(page, ['Backspace', 'x']);
  await expectOutline(page, title, [{ string: 'alphax' }]);
});

test('Delete at the end of a block keeps the next letter at the join', async ({ page }) => {
  const title = await newPage(page);
  await page.keyboard.type('alpha');
  await enterAndWait(page);
  await page.keyboard.type('beta');
  await focusBlockEditor(page, 'alpha');
  // Leaving the second block saves it; Delete reads what is saved.
  await expect.poll(() => outline(page, title)).toEqual([{ string: 'alpha' }, { string: 'beta' }]);
  await takeClock(page);
  await setCaret(page, 5);
  await sendInOneTask(page, ['Delete', 'x']);
  await expect(page.locator(editor)).toHaveValue('alphaxbeta');
  await expectOutline(page, title, [{ string: 'alphaxbeta' }]);
});

test('a real Backspace and Delete join two blocks and take no letter', async ({ page }) => {
  const title = await newPage(page);
  await page.keyboard.type('alpha');
  await enterAndWait(page);
  await page.keyboard.press('Backspace');
  await expect(page.locator(editor)).toHaveValue('alpha');
  await enterAndWait(page);
  await page.keyboard.type('beta');
  await setCaret(page, 0);
  await page.keyboard.press('Backspace');
  await expect(page.locator(editor)).toHaveValue('alphabeta');
  await setCaret(page, 5);
  await enterAndWait(page);
  await focusBlockEditor(page, 'alpha');
  await expect.poll(() => outline(page, title)).toEqual([{ string: 'alpha' }, { string: 'beta' }]);
  await setCaret(page, 5);
  await page.keyboard.press('Delete');
  await expect(page.locator(editor)).toHaveValue('alphabeta');
  await takeClock(page);
  await expectOutline(page, title, [{ string: 'alphabeta' }]);
});

test('Tab and Shift+Tab keep what is selected', async ({ page }) => {
  await newPage(page);
  await page.keyboard.type('alpha');
  await enterAndWait(page);
  await page.keyboard.type('one word here');
  await page.locator(editor).evaluate((el: HTMLTextAreaElement) => el.setSelectionRange(4, 8));
  const selected = () => page.locator(editor).evaluate((el: HTMLTextAreaElement) => el.value.slice(el.selectionStart, el.selectionEnd));
  await page.keyboard.press('Tab');
  expect(await selected()).toBe('word');
  await page.keyboard.press('Shift+Tab');
  expect(await selected()).toBe('word');
  await page.keyboard.type('X');
  await expect(page.locator(editor)).toHaveValue('one X here');
});

test('Enter right after Tab splits the block, and the text is there once', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await enterAndWait(page);
  await page.keyboard.type('chld');
  await setCaret(page, 2);
  await sendInOneTask(page, ['Tab', 'Enter']);
  await expectOutline(page, title, [{ string: 'alpha', children: [{ string: 'ch' }, { string: 'ld' }] }]);
});

test('Enter on an empty block under an embedded one makes another in the embed', async ({ page }) => {
  // On a page of its own, so that the embed is the only place that shows it.
  const source = await newPage(page);
  await page.keyboard.type('source');
  const uid = (await page.locator(editor).getAttribute('id'))!.replace('editable-uid-', '');
  await waitForRemoteIdle(page);
  await createPage(page, `keys-${stamp()}`);
  await page.locator('main .block-body').first().click();
  await page.keyboard.insertText(`{{[[embed]]: ((${uid}))}}`);
  await enterAndWait(page);
  await page.locator('main .block-embed .block-content').first().click();
  await expect(page.locator(editor)).toHaveValue('source');
  await takeClock(page);
  await setCaret(page, 6);
  await sendInOneTask(page, ['Enter', 'x', 'Enter', 'Enter', 'y']);
  await expect(page.locator('main .block-embed').locator('textarea:focus')).toHaveValue('y');
  await expectOutline(page, source, [
    { string: 'source', children: [{ string: 'x' }, { string: '' }, { string: 'y' }] }]);
});

test('Undo takes back text that was just typed, and only that', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await enterAndWait(page);
  await page.keyboard.type('beta');
  await page.keyboard.press('Control+z');
  await expect(page.locator(editor)).toHaveValue('');
  await expectOutline(page, title, [{ string: 'alpha' }, { string: '' }]);
});

test('Undo after a Backspace that joins two blocks parts them, and keeps what was typed', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await enterAndWait(page);
  await page.keyboard.type('beta');
  await setCaret(page, 0);
  await page.keyboard.press('Backspace');
  await expect(page.locator(editor)).toHaveValue('alphabeta');
  await page.keyboard.press('ControlOrMeta+z');
  await expectOutline(page, title, [{ string: 'alpha' }, { string: 'beta' }]);
});

test('one Undo takes back the Enter and the text it saved', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('alpha');
  await sendInOneTask(page, ['Enter']);
  await waitForRemoteIdle(page);
  await page.keyboard.press('ControlOrMeta+z');
  await waitForRemoteIdle(page);
  await expect.poll(() => outline(page, title)).toEqual([{ string: '' }]);
  await page.keyboard.press('ControlOrMeta+Shift+z');
  await expect.poll(() => outline(page, title)).toEqual([{ string: 'alpha' }, { string: '' }]);
});

test('Tab and Shift+Tab keep the caret, and one Undo takes back the move and the text it saved', async ({ page }) => {
  const title = await newPage(page);
  await takeClock(page);
  await page.keyboard.type('parent');
  await enterAndWait(page);
  await page.keyboard.type('chld');
  await setCaret(page, 2);
  await sendInOneTask(page, ['Tab', 'i']);
  await expect(page.locator(editor)).toHaveValue('child');
  await expectOutline(page, title, [{ string: 'parent', children: [{ string: 'child' }] }]);

  await focusBlockEditor(page, 'child');
  await setCaret(page, 5);
  await page.keyboard.type('en');
  await sendInOneTask(page, ['Shift+Tab']);
  await waitForRemoteIdle(page);
  await expect.poll(() => outline(page, title)).toEqual([{ string: 'parent' }, { string: 'childen' }]);
  await page.keyboard.press('ControlOrMeta+z');
  await expect.poll(() => outline(page, title)).toEqual([{ string: 'parent', children: [{ string: 'child' }] }]);
});

test('Enter on a new typed block: the next letter is in the following block', async ({ page }) => {
  const typeName = `Next${stamp()}`;
  const title = `keys-${stamp()}`;
  await bootWithFeatures(page);
  await createType(page, typeName, ['Where']);
  await createPage(page, title);
  await page.locator('main .block-body').first().click();
  await runTypeCommand(page, typeName);
  await takeClock(page);
  await page.keyboard.type('errand');
  await sendInOneTask(page, ['Enter', 'x']);
  await expect(page.locator(editor)).toHaveValue('x');
  await expectOutline(page, title, [{ string: 'errand' }, { string: 'x' }]);
});

test('Enter right after a click on the block stays in the new block', async ({ page }) => {
  await newPage(page);
  await page.keyboard.type('alpha');
  // Nothing from before the click is left to run.
  await waitForRemoteIdle(page);
  await expect(page.locator(editor)).toHaveValue('alpha');
  // The click and both keys run in one browser task.
  await page.evaluate(() => {
    const el = document.activeElement as HTMLTextAreaElement;
    el.click();
    el.dispatchEvent(new KeyboardEvent('keydown',
      { key: 'Enter', keyCode: 13, bubbles: true, cancelable: true } as KeyboardEventInit));
    document.execCommand('insertText', false, 'x');
  });
  await waitForRemoteIdle(page);
  await expect(page.locator(editor)).toHaveValue('x');
});

test('a tap on a block puts the cursor there before the next key', async ({ page }) => {
  await newPage(page);
  await page.keyboard.type('alpha');
  await page.keyboard.press('Escape');
  await waitForRemoteIdle(page);
  await page.mouse.move(0, 0);
  await expect(page.locator(editor)).toHaveCount(0);

  const focused = await page.locator('main .block-content').first().evaluate((el: HTMLElement) => {
    el.click();
    return document.activeElement!.matches('textarea.block-input-textarea');
  });
  expect(focused).toBe(true);
});

// Held down, the key repeats before a slow page has drawn the first undo.
test('two undos before the page is drawn take back two edits', async ({ page }) => {
  // The app takes hold of this function as it loads.
  await page.addInitScript(() => {
    const w = window as any;
    const draw = window.requestAnimationFrame.bind(window);
    const held: FrameRequestCallback[] = [];
    let hold = false;
    window.requestAnimationFrame = f => (hold ? held.push(f) : draw(f));
    w.__holdDrawing = () => { hold = true; };
    w.__draw = () => { hold = false; held.splice(0).forEach(f => draw(f)); };
  });
  await bootWithFeatures(page);
  const title = `two undos ${stamp()}`;
  await createPage(page, title);
  await page.locator('main .block-body').first().click();
  await expect(page.locator(editor)).toBeFocused();
  for (const text of ['one', ' two', ' three']) {
    await page.keyboard.type(text);
    // Longer than the autosave waits: each is an edit of its own.
    await page.waitForTimeout(2_300);
    await waitForRemoteIdle(page);
  }
  expect(await outline(page, title)).toEqual([{ string: 'one two three' }]);
  await page.evaluate(async () => {
    (window as any).__holdDrawing();
    for (let i = 0; i < 2; i++) {
      document.activeElement!.dispatchEvent(new KeyboardEvent('keydown',
        { key: 'z', code: 'KeyZ', ctrlKey: true, keyCode: 90, bubbles: true, cancelable: true } as KeyboardEventInit));
      await new Promise(done => setTimeout(done, 100));
    }
    (window as any).__draw();
  });
  await waitForRemoteIdle(page);
  await expect(page.locator(editor)).toHaveValue('one');
  await expect.poll(() => outline(page, title)).toEqual([{ string: 'one' }]);
});
