import { expect, Locator, Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { test } from './web-test';
import { athenaInputFieldLocator, bootWithFeatures, createPage, exactBlock, isNarrow, pageTitleLocator, pin, saveLastBlock, saveLastBlockAndEnter, todaysDate, waitForBoot, waitForRemoteIdle } from './utils';
import { openMenu, touchSwipe, visitPage, waitForStableLayout } from './state-utils';

const nav = (page: Page) => page.locator('.navigation-bar');
const item = (page: Page, name: RegExp) => nav(page).getByRole('button', { name });
const editingBar = (page: Page) => page.locator('.editing-bar');
const title = (page: Page) => page.locator(pageTitleLocator).first();
const door = (page: Page) => nav(page).locator('.menu-door');
const menu = (page: Page) => page.getByRole('dialog', { name: 'Menu' });
const search = (page: Page) => page.getByRole('dialog', { name: 'Find or create a page' });
const notifications = (page: Page) => page.getByRole('dialog', { name: 'Notifications' });
const settings = (page: Page) => page.getByRole('dialog', { name: 'Settings' });

const fillsTheScreen = async (page: Page, target: Locator) => {
    const { width, height } = page.viewportSize()!;
    await expect.poll(async () => {
        const box = await target.boundingBox();
        return box && [box.x, box.y, box.width, box.height].map(Math.round);
    }).toEqual([0, 0, width, height]);
};

const open = async (page: Page, name: string) => {
    await bootWithFeatures(page, { notifications: true });
    const pageName = `${name} ${Date.now().toString(36)}`;
    await createPage(page, pageName);
    // The caret lands in a new page a moment after it is on screen.
    await waitForRemoteIdle(page);
    await waitForStableLayout(page);
    return pageName;
};

const stopEditing = async (page: Page) => {
    await page.keyboard.press('Escape');
    await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(0);
    await expect(editingBar(page)).toHaveCount(0);
};

test('the navigation bar is there below md only', async ({ page }) => {
    await open(page, 'nav presence');
    await stopEditing(page);
    const narrow = isNarrow(page);
    // Not merely hidden: from md up it is not in the DOM.
    await expect(nav(page)).toHaveCount(narrow ? 1 : 0);
});

test('Daily Notes puts the caret in today, also when the feed is open', async ({ page }) => {
    test.skip(await page.evaluate(() => window.matchMedia('(pointer: coarse)').matches), 'fine pointer only');
    await open(page, 'nav caret');
    await stopEditing(page);
    for (const time of ['first', 'again']) {
        await page.keyboard.press('Alt+d');
        await expect(title(page), time).toHaveText(todaysDate());
        await expect(page.locator('textarea.block-input-textarea:focus'), time).toHaveCount(1);
        await stopEditing(page);
    }
});

test.describe('on a narrow screen', () => {
    test.use({ viewport: { width: 412, height: 840 } });

    test('a mouse keeps it while typing', async ({ page }) => {
        test.skip(await page.evaluate(() => window.matchMedia('(pointer: coarse)').matches), 'fine pointer only');
        await open(page, 'nav mouse');
        await page.locator('.block-container').first().click();
        await expect(page.locator('textarea.block-input-textarea:focus')).toBeVisible();
        await expect(nav(page)).toBeVisible();
        await expect(editingBar(page)).toHaveCount(0);
    });

    test.describe('by touch', () => {
        test.use({ hasTouch: true });

        test('today, search, notifications and menu do their jobs', async ({ page }) => {
            const pageName = await open(page, 'nav items');
            await stopEditing(page);
            // The toolbar no longer has what the bar has.
            await expect(page.locator('.toolbar').getByRole('button', { name: /Show navigation|Notifications/ })).toHaveCount(0);
            await expect(item(page, /^Today$/)).not.toHaveAttribute('aria-current', 'page');

            await item(page, /^Today$/).tap();
            await expect(title(page)).toHaveText(todaysDate());
            await stopEditing(page);
            await expect(item(page, /^Today$/)).toHaveAttribute('aria-current', 'page');

            await item(page, /^Search$/).tap();
            const input = search(page).getByRole('textbox', { name: 'Search' });
            await expect(input).toBeFocused();
            await expect(input).toHaveAttribute('enterkeyhint', 'search');
            await fillsTheScreen(page, search(page));
            await input.fill(pageName);
            await search(page).getByRole('button', { name: new RegExp(pageName) }).first().tap();
            await expect(search(page)).toBeHidden();
            await expect(title(page)).toHaveText(pageName);
            await stopEditing(page);
            await item(page, /^Search$/).tap();
            await search(page).getByRole('button', { name: 'Close search' }).tap();
            await expect(search(page)).toBeHidden();

            await item(page, /^Notifications/).tap();
            await expect(notifications(page)).toBeVisible();
            // One sheet at a time, on the bar, which stays in use.
            await door(page).tap();
            await expect(notifications(page)).toBeHidden();
            await expect(menu(page)).toBeVisible();
            await waitForStableLayout(page);
            const sheet = (await menu(page).boundingBox())!;
            const bar = (await nav(page).boundingBox())!;
            expect(Math.abs(sheet.y + sheet.height - bar.y)).toBeLessThanOrEqual(1);
            await door(page).tap();
            await expect(menu(page)).toBeHidden();
        });

        test('the menu has everything once, and settings are one press in it', async ({ page }) => {
            await open(page, 'nav menu');
            await stopEditing(page);
            await door(page).tap();
            const sheet = menu(page);
            for (const name of ['Graph view', 'All Pages', 'New graph', 'Settings', 'Dark mode', 'Help']) {
                await expect(sheet.getByRole('button', { name, exact: true })).toHaveCount(1);
            }
            // The bar has these.
            for (const name of ['Search', 'Daily Notes', /^Notifications/]) {
                await expect(sheet.getByRole('button', { name })).toHaveCount(0);
            }
            // A press on the page closes it, and does nothing else.
            const url = page.url();
            await page.touchscreen.tap(200, 10);
            await expect(sheet).toBeHidden();
            expect(page.url()).toBe(url);

            // Back from the settings is the page, and not the menu again.
            await door(page).tap();
            await sheet.getByRole('button', { name: 'Settings' }).tap();
            await expect(settings(page).getByRole('searchbox')).toBeVisible();
            await expect(sheet).toBeHidden();
            await settings(page).getByRole('button', { name: 'Close', exact: true }).tap();
            await expect(settings(page)).toBeHidden();
            await expect(sheet).toBeHidden();
        });

        test('pulling a sheet down closes it', async ({ page, browserName }) => {
            test.skip(browserName !== 'chromium', 'only Chromium can be sent a moving finger');
            await open(page, 'nav pull');
            await stopEditing(page);
            await door(page).tap();
            await waitForStableLayout(page);
            const { x, y, width } = (await menu(page).boundingBox())!;
            await touchSwipe(page, { x: x + width / 2, y: y + 10 }, { x: x + width / 2, y: y + 120 });
            await expect(menu(page)).toBeHidden();
        });

        test('the bar shows icons, and their words while a finger is held or a sheet is open', async ({ page }) => {
            await open(page, 'nav words');
            await stopEditing(page);
            const word = nav(page).getByText('Search', { exact: true });
            const height = () => nav(page).evaluate(bar => bar.getBoundingClientRect().height);
            await expect(word).toHaveCount(0);
            expect(await height()).toBe(48);
            await expect(item(page, /^Search$/)).toBeVisible();

            const send = (type: string) => item(page, /^Search$/).dispatchEvent(type, { bubbles: true, pointerType: 'touch' });
            const before = await title(page).boundingBox();
            await send('pointerdown');
            await expect(word).toBeVisible();
            // The page does not move when they show.
            expect(await title(page).boundingBox()).toEqual(before);
            await send('pointerup');
            await send('click');
            await expect(word).toHaveCount(0);
            // Letting go after reading the word is not a press.
            await expect(search(page)).toBeHidden();

            await door(page).tap();
            await expect(word).toBeVisible();
            await item(page, /^Search$/).tap();
            await expect(menu(page)).toBeHidden();
            await expect(search(page)).toBeVisible();
            await search(page).getByRole('button', { name: 'Close search' }).tap();
            await expect(word).toHaveCount(0);
        });

        test('a page opens to be read, not edited', async ({ page }) => {
            const pageName = await open(page, 'nav reading');
            await page.locator('.block-container').first().tap();
            await saveLastBlockAndEnter(page, 'first row');
            await waitForRemoteIdle(page);
            for (const address of [`/#/page-t/${encodeURIComponent(pageName)}`, '/#/']) {
                await page.goto(address);
                await page.reload();
                await page.locator('[data-athens-ready="true"]').waitFor();
                await expect(title(page)).toBeVisible();
                await waitForStableLayout(page);
                await expect(nav(page)).toBeVisible();
                await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(0);
            }
            // Search opens a page that exists to be read as well.
            await item(page, /^Today$/).tap();
            await item(page, /^Search$/).tap();
            await page.locator(athenaInputFieldLocator).fill(pageName);
            await page.locator(athenaInputFieldLocator).press('Enter');
            await expect(title(page)).toHaveText(pageName);
            await expect(search(page)).toBeHidden();
            await waitForStableLayout(page);
            await expect(page.locator('textarea:focus')).toHaveCount(0);
        });

        test('going up or back to the page around a block ends editing it', async ({ page }) => {
            const pageName = await open(page, 'nav up');
            const editor = page.locator('textarea.block-input-textarea:focus');
            await editor.fill('outer');
            await page.keyboard.press('Enter');
            await expect(editor).toHaveValue('');
            await page.keyboard.press('Tab');
            await editor.fill('inner');
            await stopEditing(page);
            await waitForRemoteIdle(page);
            const outer = await page.locator('main .block-container').first().getAttribute('data-uid');
            for (const way of ['breadcrumb', 'back']) {
                await page.evaluate(address => { location.hash = address; }, `#/page/${outer}`);
                await expect(page.locator('.page-header span.block', { hasText: 'outer' }), way).toBeVisible();
                await waitForStableLayout(page);
                await page.locator('main .block-container').filter({ hasText: 'inner' }).last().locator('.block-content').tap();
                await expect(editor, way).toHaveValue('inner');
                if (way === 'back') await page.goBack();
                else await page.locator('.page-header a').filter({ hasText: pageName }).first().tap();
                await expect(title(page), way).toHaveText(pageName);
                await expect(nav(page), way).toBeVisible();
                await expect(page.locator('textarea.is-editing'), way).toHaveCount(0);
            }
        });

        test('leaving a page ends editing, and coming back shows what it says by then', async ({ page, context }) => {
            const other = await open(page, 'nav other');
            const pageName = `nav left ${Date.now().toString(36)}`;
            await createPage(page, pageName);
            await page.locator('textarea.block-input-textarea:focus').fill('mine');
            await stopEditing(page);
            await waitForRemoteIdle(page);
            await page.locator('main .block-container').first().tap();
            await expect(page.locator('textarea.block-input-textarea:focus')).toHaveValue('mine');
            // By the address, so that nothing takes the focus first.
            await page.evaluate(address => { location.hash = address; }, `#/page-t/${encodeURIComponent(other)}`);
            await expect(title(page)).toHaveText(other);
            await expect(nav(page)).toBeVisible();

            const someoneElse = await context.newPage();
            await waitForBoot(someoneElse);
            await visitPage(someoneElse, pageName);
            await someoneElse.locator('main .block-container').first().tap();
            await someoneElse.locator('textarea.block-input-textarea:focus').fill('theirs');
            await stopEditing(someoneElse);
            await expect(exactBlock(someoneElse, 'theirs')).toBeVisible();
            await waitForRemoteIdle(someoneElse);

            await page.goBack();
            await expect(title(page)).toHaveText(pageName);
            await expect(exactBlock(page, 'theirs')).toBeVisible();
            await expect(nav(page)).toBeVisible();
            await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(0);
            // Longer than an editor waits before it saves.
            await page.waitForTimeout(2500);
            await expect(exactBlock(page, 'theirs')).toBeVisible();
        });

        test('Today adds nothing to the history while today is open', async ({ page }) => {
            await open(page, 'nav again');
            await stopEditing(page);
            await item(page, /^Today$/).tap();
            await expect.poll(() => page.evaluate(() => location.hash)).toBe('#/');
            const entries = await page.evaluate(() => history.length);
            for (let i = 0; i < 3; i++) await item(page, /^Today$/).tap();
            await waitForRemoteIdle(page);
            expect(await page.evaluate(() => history.length)).toBe(entries);
        });

        test('a link to the open page adds nothing to the history, by either address', async ({ page }) => {
            const pageName = await open(page, 'nav self');
            await stopEditing(page);
            expect(await page.evaluate(() => location.hash)).toMatch(/^#\/page\//);
            const entries = await page.evaluate(() => history.length);
            await page.evaluate((title) => (window as any).athens.router.navigate_page(title), pageName);
            await waitForRemoteIdle(page);
            await waitForStableLayout(page);
            expect(await page.evaluate(() => history.length)).toBe(entries);
            await expect(title(page)).toHaveText(pageName);
        });

        test('Today adds nothing to the history right after launch', async ({ page }) => {
            await bootWithFeatures(page, { notifications: true });
            await expect(title(page)).toHaveText(todaysDate());
            await stopEditing(page);
            expect(await page.evaluate(() => location.hash)).toBe('');
            const entries = await page.evaluate(() => history.length);
            await item(page, /^Today$/).tap();
            await waitForRemoteIdle(page);
            await waitForStableLayout(page);
            expect(await page.evaluate(() => history.length)).toBe(entries);
        });

        test('a page made from search has the address of its own', async ({ page }) => {
            // Search takes its history entry back as it closes. A browser does
            // that in its own time, here later than the new page opens.
            await page.addInitScript(() => {
                const go = history.go.bind(history);
                const w = window as any;
                w.__goingBack = 0;
                history.go = (by) => { w.__goingBack++; setTimeout(() => go(by), 300); };
                addEventListener('popstate', () => { w.__goingBack = 0; }, true);
            });
            const pageName = await open(page, 'nav address');
            await stopEditing(page);
            for (const make of ['Enter', 'tap']) {
                const made = `${pageName} ${make}`;
                await item(page, /^Search$/).tap();
                await page.locator(athenaInputFieldLocator).fill(made);
                if (make === 'Enter') await page.locator(athenaInputFieldLocator).press('Enter');
                else await search(page).getByRole('button', { name: /create page/i }).tap();
                await expect(title(page)).toHaveText(made);
                await expect(search(page)).toBeHidden();
                await waitForRemoteIdle(page);
                await page.waitForFunction(() => (window as any).__goingBack === 0);
                await page.reload();
                await page.locator('[data-athens-ready="true"]').waitFor();
                await expect(title(page)).toHaveText(made);
                await stopEditing(page);
            }
        });

        test('the editing bar replaces it while a block is edited', async ({ page }) => {
            await open(page, 'nav swap');
            await page.locator('.block-container').first().tap();
            await saveLastBlockAndEnter(page, 'first row');
            await expect(editingBar(page)).toBeVisible();
            await expect(nav(page)).toHaveCount(0);
            await editingBar(page).getByRole('button', { name: 'Hide keyboard' }).tap();
            await expect(nav(page)).toBeVisible();
            await expect(editingBar(page)).toHaveCount(0);
            await page.locator('.block-content').filter({ has: exactBlock(page, 'first row') }).tap();
            await expect(editingBar(page)).toBeVisible();
            await expect(nav(page)).toHaveCount(0);
        });

        test('the end of a page scrolls clear of it', async ({ page }) => {
            await open(page, 'nav end');
            await page.locator('.block-container').first().tap();
            for (let i = 1; i <= 25; i++) await saveLastBlockAndEnter(page, `row ${i}`);
            await editingBar(page).getByRole('button', { name: 'Hide keyboard' }).tap();
            await expect(nav(page)).toBeVisible();
            await page.locator('#main-layout').evaluate(el => {
                for (const e of [el, ...Array.from(el.querySelectorAll('*'))]) e.scrollTop = e.scrollHeight;
            });
            await waitForStableLayout(page);
            const top = (await nav(page).boundingBox())!.y;
            // The box the page scrolls in ends where the bar starts.
            const layout = (await page.locator('#main-layout').boundingBox())!;
            expect(layout.y + layout.height).toBeLessThanOrEqual(top + 0.5);
            const last = (await page.locator('.main-content .block-container:visible').last().boundingBox())!;
            expect(last.y + last.height).toBeLessThanOrEqual(top + 0.5);
        });

        test('back closes what is open before it leaves the page', async ({ page }) => {
            const first = await open(page, 'nav back one');
            await stopEditing(page);
            const second = `nav back two ${Date.now().toString(36)}`;
            await createPage(page, second);
            await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(1);
            await stopEditing(page);
            const url = page.url();
            const stillHere = async () => {
                await expect(title(page)).toHaveText(second);
                expect(page.url()).toBe(url);
            };

            await door(page).tap();
            await expect(menu(page)).toBeVisible();
            await page.goBack();
            await expect(menu(page)).toBeHidden();
            await stillHere();

            await item(page, /^Search$/).tap();
            await expect(search(page)).toBeVisible();
            await page.goBack();
            await expect(search(page)).toBeHidden();
            await stillHere();

            await item(page, /^Notifications/).tap();
            await expect(notifications(page)).toBeVisible();
            await page.goBack();
            await expect(notifications(page)).toBeHidden();
            await stillHere();

            // Two deep: the last opened closes first.
            await door(page).tap();
            await menu(page).getByRole('button', { name: 'Settings' }).tap();
            await settings(page).getByRole('button', { name: 'Look', exact: true }).tap();
            await expect(settings(page).getByRole('radiogroup', { name: 'Theme' })).toBeVisible();
            await page.goBack();
            await expect(settings(page).getByRole('searchbox')).toBeVisible();
            await page.goBack();
            await expect(settings(page)).toBeHidden();
            await expect(menu(page)).toBeHidden();
            await stillHere();

            // Closed by its own button, it leaves no entry behind: one back
            // goes to the page before.
            await item(page, /^Search$/).tap();
            await search(page).getByRole('button', { name: 'Close search' }).tap();
            await expect(search(page)).toBeHidden();
            await expect.poll(() => page.evaluate(() => !!history.state?.athensOverlay)).toBe(false);
            await page.goBack();
            await expect(title(page)).toHaveText(first);
        });

        test('leaving a page from something open leaves one entry per page', async ({ page }) => {
            const pageName = await open(page, 'nav entries');
            await stopEditing(page);
            const url = page.url();
            await openMenu(page);
            await page.getByRole('button', { name: 'All Pages' }).tap();
            await expect(page.getByRole('table')).toBeVisible();
            await expect(menu(page)).toBeHidden();
            await page.goBack();
            await expect(title(page)).toHaveText(pageName);
            expect(page.url()).toBe(url);
            // Not on a second entry for this page, left over from the menu.
            expect(await page.evaluate(() => !!history.state?.athensOverlay)).toBe(false);
        });

        test('a recent page in search opens, and back returns', async ({ page }) => {
            const first = await open(page, 'nav recent');
            const second = `nav other ${Date.now().toString(36)}`;
            await createPage(page, second);
            await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(1);
            await stopEditing(page);
            const find = async () => {
                await item(page, /^Search$/).tap();
                await expect(search(page)).toBeVisible();
            };
            // Picking a result makes the page a recent one.
            await find();
            await page.locator(athenaInputFieldLocator).fill(first);
            await search(page).getByRole('button', { name: first }).last().tap();
            await expect(title(page)).toHaveText(first);
            await page.goBack();
            await expect(title(page)).toHaveText(second);
            await find();
            await search(page).getByRole('button', { name: first }).first().tap();
            await expect(search(page)).toBeHidden();
            await expect(title(page)).toHaveText(first);
            await page.goBack();
            await expect(title(page)).toHaveText(second);
        });

        test('going to a page closes what covers it, whoever asked', async ({ page }) => {
            const other = await open(page, 'nav cover');
            const pageName = `nav covered ${Date.now().toString(36)}`;
            await createPage(page, pageName);
            await expect(page.locator('textarea.block-input-textarea:focus')).toHaveCount(1);
            await stopEditing(page);
            const go = (to: string) => page.evaluate((target) => {
                const w: any = window;
                w.athens.router.navigate_page(target);
            }, to);
            await item(page, /^Notifications/).tap();
            await expect(notifications(page)).toBeVisible();
            // A link in a notification can lead to the page that is open.
            await go(pageName);
            await expect(notifications(page)).toBeHidden();
            await item(page, /^Notifications/).tap();
            await expect(notifications(page)).toBeVisible();
            await go(other);
            await expect(notifications(page)).toBeHidden();
            await expect(title(page)).toHaveText(other);
            await page.goBack();
            await expect(title(page)).toHaveText(pageName);
        });

        test('Today closes the menu when the feed is already open', async ({ page }) => {
            const pageName = await open(page, 'nav feed');
            await stopEditing(page);
            await item(page, /^Today$/).tap();
            await expect.poll(() => page.evaluate(() => location.hash)).toBe('#/');
            await openMenu(page);
            await item(page, /^Today$/).tap();
            await expect(menu(page)).toBeHidden();
            await expect.poll(() => page.evaluate(() => !!history.state?.athensOverlay)).toBe(false);
            await page.goBack();
            await expect(title(page)).toHaveText(pageName);
        });

        test('a page kept open hangs from its pin, leaves the page in use, and back closes it', async ({ page }) => {
            const pageName = await open(page, 'nav kept');
            await stopEditing(page);
            await expect(pin(page)).toHaveCount(0);
            await page.getByRole('button', { name: 'Page menu' }).first().tap();
            await page.getByRole('menuitem', { name: 'Keep open' }).tap();
            const card = page.locator('#right-sidebar');
            await expect(card.getByRole('button', { name: pageName, exact: true })).toBeVisible();
            await waitForStableLayout(page);
            const box = (await card.boundingBox())!;
            expect(box.y + box.height).toBeLessThan(page.viewportSize()!.height * 0.65);
            await page.goBack();
            await expect(card).toHaveCount(0);
            await expect(title(page)).toHaveText(pageName);

            // Opening it takes nothing from the block that is written in, on another page.
            await createPage(page, `${pageName} other`);
            await saveLastBlock(page, 'some text');
            await stopEditing(page);
            await page.locator('main .block-content').first().tap();
            const editor = page.locator('main textarea.block-input-textarea:focus');
            await expect(editor).toHaveCount(1);
            await pin(page).tap();
            await expect(card).toBeVisible();
            await expect(editor).toHaveCount(1);
            await expect(editingBar(page)).toBeVisible();
            // Saved on the user's page: take the item out again. The pin goes with the last one.
            await card.getByRole('button', { name: 'Remove', exact: true }).tap();
            await expect(card).toHaveCount(0);
            await expect(pin(page)).toHaveCount(0);
            await waitForRemoteIdle(page);
        });

        test('the line at the top names the graph and the page once the title is away', async ({ page }) => {
            const pageName = await open(page, 'nav line');
            await page.locator('.block-container').first().tap();
            for (let i = 1; i <= 25; i++) await saveLastBlockAndEnter(page, `row ${i}`);
            await stopEditing(page);
            const line = page.locator('.toolbar');
            const name = line.getByRole('button', { name: new RegExp(pageName) });
            await page.locator('#main-layout').evaluate(el => el.scrollTo(0, 0));
            await expect(name).toHaveCount(0);
            await expect(line.getByRole('button', { name: 'Page menu' })).toBeVisible();
            await page.locator('#main-layout').evaluate(el => el.scrollTo(0, el.scrollHeight));
            await expect(name).toBeVisible();
            await expect(name).toContainText('Athens');
            await name.tap();
            await expect.poll(() => page.locator('#main-layout').evaluate(el => el.scrollTop)).toBe(0);
        });

        test('in the daily notes the line and its menu are of the day at the top edge', async ({ page }) => {
            await open(page, 'nav day');
            await stopEditing(page);
            await item(page, /^Today$/).tap();
            await expect(title(page)).toHaveText(todaysDate());
            await stopEditing(page);
            const line = page.locator('.toolbar');
            await expect(line.getByRole('button', { name: 'Page menu' })).toHaveCount(0);
            const second = page.locator('main [data-day]').nth(1);
            await expect(second).toBeAttached();
            const day = (await second.locator('h1.page-title .block').innerText()).trim();
            await second.evaluate(el => el.scrollIntoView());
            await page.locator('#main-layout').evaluate(el => el.scrollBy(0, 80));
            await expect(line.getByRole('button', { name: new RegExp(day) })).toBeVisible();
            await line.getByRole('button', { name: 'Page menu' }).tap();
            await page.getByRole('menuitem', { name: 'Open page' }).tap();
            await expect(title(page)).toHaveText(day);
        });

        test('the bar passes axe in both themes', async ({ page }) => {
            await open(page, 'nav axe');
            await stopEditing(page);
            for (const theme of ['light', 'dark']) {
                if (theme === 'dark') {
                    await page.keyboard.press('Alt+t');
                    await expect(page.locator('body')).toHaveClass(/\bis-theme-dark\b/);
                }
                await expect(nav(page)).toBeVisible();
                await page.waitForFunction(() => document.getAnimations().every(a =>
                    a.playState !== 'running' || a.effect?.getComputedTiming().iterations === Infinity));
                const { violations } = await new AxeBuilder({ page }).include('.navigation-bar').analyze();
                expect(violations.map(v => v.id), `${theme} theme`).toEqual([]);
            }
        });
    });
});
