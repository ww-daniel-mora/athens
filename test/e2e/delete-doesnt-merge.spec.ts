import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import {
    indentLastBlock, saveLastBlock, saveLastBlockAndEnter, unindentLastBlock, createPage, deleteCurrentPage, exactBlock, focusBlockEditor, bootWithFeatures
} from './utils';

const testSetup = async (page:Page) => {
    await saveLastBlockAndEnter(page, "test block 1");
    await saveLastBlockAndEnter(page, "test block 2");
    await indentLastBlock(page);
    await saveLastBlockAndEnter(page, "test block 3");
    await unindentLastBlock(page);
    await saveLastBlock(page, "test block 4");
};

test('delete-merge-looses-children', async ({ page }) => {
    // Plain blocks only. Declared rather than inherited: instance features
    // live in SecureStore's SQLite and outlive both the test and the backend
    // process, so without this the suite runs against whatever the previously
    // executed spec happened to leave switched on.
    await bootWithFeatures(page);
    await createPage(page, 'test delete doesn\'t merge');

    await testSetup(page);

    // Address the real editor. A rendered span may be covered by an already
    // mounted textarea and is not a reliable keyboard-input target.
    const block1Editor = await focusBlockEditor(page, 'test block 1');
    await block1Editor.press('End');
    await block1Editor.press('Delete');
    await expect(exactBlock(page, 'test block 3')).toBeVisible();

    await deleteCurrentPage(page);
});
