import { expect } from '@playwright/test';
import { test } from './web-test';
import {
    saveLastBlockAndEnter, createPage, deleteCurrentPage, exactBlock, bootWithFeatures
} from './utils';

test('undo input test', async ({ page, browserName }) => {
    // athens.util/get-os picks Meta vs Ctrl from the browser's own UA
    // string, not the host OS - and Apple's WebKit UA says "like Mac OS X"
    // on iOS/iPadOS too, not just real macOS (Apple's own external-keyboard
    // convention uses Cmd on both, so this is correct for real Apple-
    // platform users). isMac (test/e2e/utils.ts) is process.platform on the
    // machine running the test, which is a different question - matches a
    // real desktop Safari-on-Mac run, but not a WebKit-engine mobile
    // emulation profile running on a non-Mac CI host. Key off the actual
    // browser engine under test so the shortcut this test sends matches
    // what that engine's UA will make the app expect.
    const modifier = browserName === 'webkit' ? 'Meta' : 'Control';
    const undoShortcut = `${modifier}+Z`;
    const redoShortcut = `${modifier}+Shift+Z`;

    // Setup.
    // Plain blocks only. Declared rather than inherited: instance features
    // live in SecureStore's SQLite and outlive both the test and the backend
    // process, so without this the suite runs against whatever the previously
    // executed spec happened to leave switched on.
    await bootWithFeatures(page);
    // A title of its own: a failed attempt skips the teardown below, and its
    // blocks would break the retry (and every later project's run).
    await createPage(page, `undo input ${Date.now().toString(36)}`);

    // Make three blocks, but don't make a fourth.
    // Wait a bit for transaction and focus events to be resolved between input.
    await saveLastBlockAndEnter(page, "one");
    await saveLastBlockAndEnter(page, "two");
    await saveLastBlockAndEnter(page, "three");

    // All three blocks should be there.
    await expect(exactBlock(page, 'one')).toBeVisible();
    await expect(exactBlock(page, 'two')).toBeVisible();
    await expect(exactBlock(page, 'three')).toBeVisible();

    // Undo once, removing the last block input and split.
    await page.keyboard.press(undoShortcut);

    // Last block should be gone.
    await expect(exactBlock(page, 'one')).toBeVisible();
    await expect(exactBlock(page, 'two')).toBeVisible();
    await expect(exactBlock(page, 'three')).not.toBeVisible();

    // Undo two more times to remove the first two blocks.
    await page.keyboard.press(undoShortcut);
    await page.keyboard.press(undoShortcut);

    // All blocks should be gone.
    await expect(exactBlock(page, 'one')).not.toBeVisible();
    await expect(exactBlock(page, 'two')).not.toBeVisible();
    await expect(exactBlock(page, 'three')).not.toBeVisible();

    // Redo three times to restore blocks.
    await page.keyboard.press(redoShortcut);
    await page.keyboard.press(redoShortcut);
    await page.keyboard.press(redoShortcut);

    // All three blocks should be back.
    await expect(exactBlock(page, 'one')).toBeVisible();
    await expect(exactBlock(page, 'two')).toBeVisible();
    await expect(exactBlock(page, 'three')).toBeVisible();

    // Teardown.
    await deleteCurrentPage(page);
});
