import * as fs from 'fs';
import * as path from 'path';
import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import {
    athenaInputFieldLocator, bootWithFeatures, createPage,
    saveLastBlockAndEnter, indentLastBlock, waitForRemoteIdle, deleteCurrentPage,
} from './utils';
import { addTypeProperty, makeCurrentPageAType, runTypeCommand } from './types-utils';
import { chooseOption, leftDrawer, openLeftSidebar, visit, visitPage, waitForStableLayout } from './state-utils';

// Ticket M0-1 of MOBILE_EXPERIENCE_PLAN.md. On every route/state below:
//   P4  no sideways scroll: of the document, or of any element that is not
//       meant to scroll sideways
//   P5  every visible control is at least 44x44 CSS px (links inside running
//       block text are exempt)
//   P9  every visible text input and textarea has `enterkeyhint`
//
// Known violations live in test/mobile/invariants-allowlist.json, keyed by
// Playwright project, route/state, invariant, and an element identifier. The
// test fails on a violation that is not listed for its project AND on a listed
// one that no longer happens, so the file only shrinks (principle P13). One identifier can stand for several
// elements of the same kind (e.g. every block bullet on a page), so that the
// keys do not depend on how much data a page holds.
//
// Run:
//   npx playwright test mobile-invariants \
//     --config=playwright.mobile.config.ts --project=mobile-chrome
//
// Each project's baseline was generated once, on a fresh backend, with
// UPDATE_MOBILE_ALLOWLIST=1 in front of that command (that rewrites only the
// section of the project that ran). Do not regenerate it to make a failure go
// away: that would add entries.

const ALLOWLIST = path.join(__dirname, '..', 'mobile', 'invariants-allowlist.json');
const UPDATE = process.env.UPDATE_MOBILE_ALLOWLIST === '1';

type Invariant = 'P4' | 'P5' | 'P9';
type Found = Record<Invariant, string[]>;
type Baseline = Record<string, Found>;            // by route/state
type Allowlist = Record<string, Baseline>;        // by project

const INVARIANTS: Invariant[] = ['P4', 'P5', 'P9'];

// Fixed names, not stamps: they can show up inside element identifiers.
const TYPE = 'MobileBook';
const PROPERTY = 'MobileAuthor';
const NESTED_PAGE = 'mobile-invariants-nested';
const TYPED_PAGE = 'mobile-invariants-typed';
const QUERY_PAGE = 'mobile-invariants-query';
// Created last: its presence says the fixtures are complete.
const SEEDED_PAGE = 'mobile-invariants-seeded';
// Every page the fixtures create, referencing pages before referenced ones.
const FIXTURE_PAGES = [SEEDED_PAGE, QUERY_PAGE, TYPED_PAGE, NESTED_PAGE, TYPE, PROPERTY];

// Collects violations among the controls inside `root` (and `root` itself).
// Runs in the browser.
const measure = (root: Element) => {
    const CONTROLS = [
        'a', 'button', 'summary', 'input:not([type="hidden"])', 'textarea', 'select',
        ...['button', 'link', 'menuitem', 'menuitemcheckbox', 'menuitemradio', 'option', 'tab',
            'checkbox', 'radio', 'switch', 'slider', 'combobox', 'textbox', 'searchbox',
            'spinbutton', 'treeitem'].map(role => `[role="${role}"]`),
    ].join(',');

    // Static class names only: Chakra/Emotion generate `css-xxxx`, and
    // styled-components generate `sc-xxxx` and `Name__Part-sc-xxxx`.
    const stableClasses = (el: Element) => Array.from(el.classList)
        .filter(c => !/^(css|sc)-|__|^chakra-|^[a-zA-Z]{5,6}$|\d{3,}|^(is|has)-/.test(c))
        .sort();

    const normalize = (s: string) => s
        .replace(/\s+/g, ' ')
        .trim()
        .replace(/(January|February|March|April|May|June|July|August|September|October|November|December) \d{1,2}, \d{4}/g, '<date>')
        .replace(/\d+/g, 'N');

    const isShown = (el: Element) => {
        if (el.closest('[inert]')) return false;
        if (!el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true })) return false;
        const style = getComputedStyle(el);
        if (style.pointerEvents === 'none') return false;
        const box = el.getBoundingClientRect();
        // Screen-reader-only elements are 1px boxes.
        if (box.width <= 1 || box.height <= 1) return false;
        // Fully clipped away by a non-scrolling ancestor (collapsed panels).
        for (let a = el.parentElement; a; a = a.parentElement) {
            const s = getComputedStyle(a);
            const clip = a.getBoundingClientRect();
            if (/hidden|clip/.test(s.overflowX) && (box.right <= clip.left || box.left >= clip.right)) return false;
            if (/hidden|clip/.test(s.overflowY) && (box.bottom <= clip.top || box.top >= clip.bottom)) return false;
        }
        return true;
    };

    // Where the element sits, using only markers that survive a rebuild.
    const CONTEXTS: [string, string][] = [
        ['[role="menu"]', 'menu'],
        ['[role="listbox"]', 'listbox'],
        ['[role="dialog"]', 'dialog'],
        ['.typed-rail', 'typed-rail'],
        ['.query-list', 'query-list'],
        ['.query-conditions', 'query-conditions'],
        ['[id^="query-config-"]', 'query-config'],
        ['.board-el', 'query-results'],
        ['.pinned-query', 'pinned-query'],
        ['[role="columnheader"]', 'table-head'],
        ['[role="table"]', 'table'],
        ['#right-sidebar', 'right-sidebar'],
        ['h1.page-title', 'page-title'],
        ['.block-container', 'block'],
        ['footer', 'footer'],
        ['header', 'header'],
    ];
    const context = (el: Element) =>
        CONTEXTS.find(([selector]) => el.parentElement?.closest(selector))?.[1] ?? 'page';

    // Containers whose controls are named after the user's data.
    const DATA_CONTEXTS = ['listbox', 'query-list', 'query-results', 'pinned-query', 'table', 'block'];

    // `byText: false` for containers, whose text is all of their content.
    const identify = (el: Element, byText = true) => {
        const tag = el.tagName.toLowerCase();
        const role = el.getAttribute('role');
        const type = tag === 'input' ? el.getAttribute('type') : null;
        const where = context(el);
        // Autocomplete entries include the user's types; dnd-kit sortables
        // are the sidebar shortcuts, i.e. page titles.
        const generatedId = /^(dropdown-item|inline-search-item)/.exec(el.getAttribute('id') ?? '')?.[1];
        const isData = DATA_CONTEXTS.includes(where)
            || !!generatedId
            || el.getAttribute('aria-roledescription') === 'sortable';
        let name = el.getAttribute('aria-label')
            || el.getAttribute('placeholder')
            || el.getAttribute('title')
            || '';
        // Visible text names a static control. In a link or a data container
        // it is the user's data, so it stays out of the key.
        if (!name && byText && !isData && tag !== 'a' && role !== 'link' && role !== 'option'
            && !['input', 'textarea', 'select'].includes(tag)) {
            name = el.textContent ?? '';
        }
        // Query blanks carry their step in a wrapper id.
        const step = el.closest('[id^="query-config-"]')?.id.match(/^query-config-([a-z-]+?)-[^a-z-]*[\w-]*$/);
        const stepName = step
            ? (['entity-type', 'layout', 'sort-by', 'sort-direction', 'group-by'].find(s => step[0].startsWith(`query-config-${s}-`)) ?? '')
            : '';
        const classes = stableClasses(el);
        return [
            where + (stepName ? `:${stepName}` : ''),
            tag + (type ? `[type=${type}]` : '') + (role ? `[role=${role}]` : ''),
            classes.length ? '.' + classes.join('.') : '',
            generatedId ? `#${generatedId}` : '',
            el.id === 'main-layout' ? '#main-layout' : '',
            name ? `"${normalize(name).slice(0, 60)}"` : '',
        ].filter(Boolean).join(' ');
    };

    const isRunningTextLink = (el: Element) => {
        if (!(el.tagName === 'A' || el.getAttribute('role') === 'link')) return false;
        if (getComputedStyle(el).display !== 'inline') return false;
        if (el.closest('span.block')) return true;
        return Array.from(el.parentElement?.childNodes ?? [])
            .some(n => n.nodeType === Node.TEXT_NODE && n.textContent!.trim() !== '');
    };

    // A styled checkbox/radio hides the native input inside its label, which
    // is what actually gets tapped.
    const target = (el: Element) => {
        const type = el.getAttribute('type');
        if ((type === 'checkbox' || type === 'radio') && !isShown(el)) {
            return el.closest('label') ?? el;
        }
        return el;
    };

    // Elements the user can drag sideways. `overflow-y: auto` alone is
    // enough to make one, since it computes overflow-x to auto as well. A
    // query table's own scroller is meant to (decision D7).
    const P4 = [root, ...Array.from(root.querySelectorAll('*'))]
        .filter(el => /auto|scroll/.test(getComputedStyle(el).overflowX)
            && el.scrollWidth > el.clientWidth
            && el.checkVisibility({ checkVisibilityCSS: true })
            && !el.matches('.query-table-scroller, .query-board-scroller'))
        .map(el => identify(el, false));

    const P5: string[] = [];
    const P9: string[] = [];
    const elements = Array.from(root.querySelectorAll(CONTROLS));
    if (root.matches(CONTROLS)) elements.unshift(root);

    let controls = 0;
    for (const el of elements) {
        const tapped = target(el);
        if (!isShown(tapped)) continue;
        controls++;

        const box = tapped.getBoundingClientRect();
        // The 0.01 only absorbs floating-point error in fractional layouts.
        if ((box.width < 43.99 || box.height < 43.99) && !isRunningTextLink(el)) {
            P5.push(identify(el));
        }

        const isTextInput = el.tagName === 'TEXTAREA'
            || (el.tagName === 'INPUT' && /^(text|search|email|url|tel|password|number)?$/.test(el.getAttribute('type') ?? ''));
        if (isTextInput && !el.hasAttribute('enterkeyhint')) {
            P9.push(identify(el));
        }
    }
    return { controls, P4, P5, P9 };
};

// `scopes` is what the user can interact with in this state: the whole body for
// a page, only the overlay when a drawer, dialog or menu covers the page.
const inspect = async (page: Page, scopes: Locator[]): Promise<Found> => {
    await waitForStableLayout(page);
    const P4: string[] = [];
    const P5: string[] = [];
    const P9: string[] = [];
    let controls = 0;
    for (const scope of scopes) {
        await expect(scope).toBeVisible();
        const result = await scope.evaluate(measure);
        controls += result.controls;
        P4.push(...result.P4);
        P5.push(...result.P5);
        P9.push(...result.P9);
    }
    // A state that measured nothing was not really reached.
    expect(controls, 'no controls measured').toBeGreaterThan(0);
    // The page scrolls inside #main-layout and .main-content, not in the
    // document, and an overlay's scopes do not include them.
    await expect(page.locator('#main-layout .main-content')).toHaveCount(1);
    P4.push(...(await page.locator('#main-layout').evaluate(measure)).P4);
    if (await page.evaluate(() =>
        document.documentElement.scrollWidth > document.documentElement.clientWidth)) {
        P4.push('document');
    }
    const unique = (keys: string[]) => Array.from(new Set(keys)).sort();
    return { P4: unique(P4), P5: unique(P5), P9: unique(P9) };
};

// Read once, without waiting: waitForBoot returns only after the whole graph
// is loaded.
const pageTitles = (page: Page): Promise<string[]> => page.evaluate(() =>
    (window as any).__ATHENS_BEHAVIOR__.snapshot('').map((p: any) => p.title));

const createFixtures = async (page: Page) => {
    // A backend that is already running (reuseExistingServer) still has them
    // from the last run, or part of them if that run died: start those over.
    const titles = await pageTitles(page);
    if (titles.includes(SEEDED_PAGE)) return;
    for (const title of FIXTURE_PAGES.filter(t => titles.includes(t))) {
        await visitPage(page, title);
        await deleteCurrentPage(page);
    }

    await createPage(page, TYPE);
    await makeCurrentPageAType(page);
    await addTypeProperty(page, PROPERTY);

    await createPage(page, NESTED_PAGE);
    await saveLastBlockAndEnter(page, 'parent block');
    // Indenting re-renders the block and puts the caret back afterwards. Wait
    // until the block has moved before typing into it: the save queue can look
    // idle before the indent has even been sent.
    const indent = async () => {
        const editor = page.locator('main textarea.block-input-textarea:focus');
        const before = (await editor.boundingBox())!.x;
        await indentLastBlock(page);
        await expect.poll(async () => (await editor.boundingBox())?.x).toBeGreaterThan(before);
        await waitForRemoteIdle(page);
    };
    await indent();
    await saveLastBlockAndEnter(page, 'child block');
    await indent();
    await saveLastBlockAndEnter(page, 'grandchild block');

    await createPage(page, TYPED_PAGE);
    // Not types-utils' createTypedBlock: it types the title without waiting
    // for the typed block to exist, and the title was seen to get lost.
    await runTypeCommand(page, TYPE);
    await expect(page.locator('main .typed-rail')).toBeVisible();
    const title = page.locator('main textarea.block-input-textarea:focus');
    await page.keyboard.type('a typed block');
    await expect(title).toHaveValue('a typed block');
    await page.keyboard.press('Tab');
    await expect(page.locator('main .typed-rail input')).toBeFocused();
    await page.keyboard.type('Le Guin');
    await page.keyboard.press('Enter');
    await expect(title).toHaveValue('a typed block');
    await waitForRemoteIdle(page);

    await createPage(page, QUERY_PAGE);
    const editor = page.locator('main textarea.block-input-textarea:visible').last();
    await editor.click();
    await editor.pressSequentially('/query');
    await page.getByRole('button', { name: 'Query', exact: true }).click();
    await chooseOption(page, 'entity-type', `[[${TYPE}]]`);
    await chooseOption(page, 'group-by', PROPERTY);

    await createPage(page, SEEDED_PAGE);
    await waitForRemoteIdle(page);
};

// `close` puts back anything the state saved that later tests would see.
type State = {
    name: string,
    open: (page: Page) => Promise<Locator[]>,
    close?: (page: Page) => Promise<void>,
};

const body = (page: Page) => [page.locator('body')];

const queryState = (layout: string, rendered: (page: Page) => Locator): State => ({
    name: `query, ${layout} layout`,
    open: async page => {
        await visitPage(page, QUERY_PAGE);
        await chooseOption(page, 'layout', layout);
        await expect(rendered(page)).toBeVisible();
        // Reload so the picker's focus and option list are not part of the state.
        await visitPage(page, QUERY_PAGE);
        await expect(rendered(page)).toBeVisible();
        return body(page);
    },
});

const states: State[] = [
    {
        name: 'daily notes',
        open: async page => {
            await visit(page, '/');
            await expect(page.locator('h1.page-title').first()).toBeVisible();
            await expect(page.locator('main .block-container').first()).toBeVisible();
            return body(page);
        },
    },
    {
        name: 'page with nested blocks',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            await expect(page.locator('main span.block').filter({ hasText: 'grandchild block' })).toBeVisible();
            return body(page);
        },
    },
    {
        name: 'typed block',
        open: async page => {
            await visitPage(page, TYPED_PAGE);
            await expect(page.locator('main .typed-rail').getByText('Le Guin', { exact: true })).toBeVisible();
            return body(page);
        },
    },
    queryState('table', page => page.locator('main .board-el').getByRole('heading', { name: 'Title', exact: true })),
    queryState('list', page => page.locator('main .query-list .query-list-row').filter({ hasText: 'a typed block' })),
    queryState('board', page => page.locator('main .board-el').getByRole('heading', { name: 'Le Guin', exact: true })),
    {
        name: 'all pages',
        open: async page => {
            await visit(page, '/pages');
            await expect(page.getByRole('row').filter({ hasText: TYPE }).first()).toBeVisible();
            return body(page);
        },
    },
    {
        name: 'graph',
        open: async page => {
            await visit(page, '/graph');
            await expect(page.getByText('Forces', { exact: true })).toBeVisible();
            await expect(page.locator('canvas').first()).toBeVisible();
            return body(page);
        },
    },
    {
        name: 'settings',
        open: async page => {
            await visit(page, '/pages');
            await openLeftSidebar(page);
            await page.getByRole('button', { name: 'Settings', exact: true }).click();
            const dialog = page.getByRole('dialog').filter({ hasText: 'Settings' });
            await expect(dialog.getByRole('tab').first()).toBeVisible();
            return [dialog];
        },
    },
    {
        name: 'left drawer open',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            await openLeftSidebar(page);
            await expect(page.getByRole('button', { name: 'Find or Create a Page' })).toBeVisible();
            await expect(page.locator('.pinned-query').first()).toBeVisible();
            return [leftDrawer(page)];
        },
    },
    {
        name: 'right drawer open',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            // Opening a page in the sidebar also opens the drawer, and gives
            // it content.
            await page.getByRole('button', { name: 'Page menu' }).first().click();
            await page.getByRole('menuitem', { name: 'Open in Sidebar' }).click();
            const drawer = page.locator('#right-sidebar');
            await expect(drawer.getByText('grandchild block').first()).toBeVisible();
            return [drawer];
        },
        // The open sidebar is saved on the user's page. Two buttons in an
        // item's header are labelled "Close"; the last one removes it.
        close: async page => {
            const drawer = page.locator('#right-sidebar');
            await drawer.getByRole('button', { name: 'Close', exact: true }).last().click();
            await expect(drawer.getByText('grandchild block')).toHaveCount(0);
            await waitForRemoteIdle(page);
        },
    },
    {
        name: 'search open',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            await openLeftSidebar(page);
            await page.getByRole('button', { name: 'Find or Create a Page' }).click();
            await page.locator(athenaInputFieldLocator).fill('mobile-invariants');
            const dialog = page.getByRole('dialog', { name: 'Find or create a page' });
            await expect(dialog.getByText(NESTED_PAGE).first()).toBeVisible();
            return [dialog];
        },
    },
    {
        name: 'notifications open',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            await page.getByRole('button', { name: /^Notifications/ }).click();
            // Full screen below md, a popover from there up.
            const dialog = page.getByRole('dialog').filter({ hasText: 'Notifications' });
            await expect(dialog).toBeVisible();
            return [dialog];
        },
    },
    {
        name: 'help open',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            const direct = page.locator('.toolbar').getByRole('button', { name: 'Help', exact: true });
            if (await direct.isVisible()) {
                await direct.click();
            } else {
                await page.locator('.toolbar').getByRole('button', { name: /^(Menu|More)$/ }).click();
                await page.getByRole('menuitem', { name: 'Help' }).click();
            }
            const dialog = page.getByRole('dialog').filter({ hasText: 'Help' });
            await expect(dialog).toBeVisible();
            return [dialog];
        },
    },
    {
        name: 'block menu open',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            await page.locator('main').getByRole('button', { name: 'Block anchor' }).first().tap();
            const menu = page.locator('.app-context-menu');
            await expect(menu.getByRole('menuitem').first()).toBeVisible();
            return [menu];
        },
    },
    {
        name: 'slash menu open',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            await page.locator('main span.block').filter({ hasText: 'grandchild block' }).tap();
            const editor = page.locator('main textarea.block-input-textarea:focus');
            await expect(editor).toHaveValue('grandchild block');
            await editor.press('End');
            await editor.pressSequentially(' /');
            const option = page.locator('[id^="dropdown-item-"]').first();
            await expect(option).toBeVisible();
            const menu = page.locator('div').filter({ has: page.locator('[id^="dropdown-item-"]') })
                .filter({ hasNot: page.locator('textarea') }).first();
            // The block being typed in is part of this state too.
            return [editor, menu];
        },
    },
];

test.describe('mobile invariants', () => {
    // By design, not a gap: these invariants are about touch layouts (ticket
    // M0-1 of MOBILE_EXPERIENCE_PLAN.md), and desktop runs this file too.
    test.skip(({ hasTouch }) => !hasTouch, 'touch projects only (playwright.mobile.config.ts)');
    // Fail on the step that is stuck, not on the test's overall timeout.
    test.use({ actionTimeout: 15_000 });

    test('P4, P5 and P9 hold on every route, apart from the recorded baseline', async ({ page }) => {
        test.setTimeout(300_000);
        const project = test.info().project.name;
        const allowlist: Allowlist = JSON.parse(fs.readFileSync(ALLOWLIST, 'utf8'));
        const baseline: Baseline = allowlist[project] ?? {};
        const measured: Baseline = {};

        await bootWithFeatures(page, {
            queries: true, reactions: true, notifications: true,
            properties: true, 'cover-photo': true, comments: true,
        });
        await createFixtures(page);

        for (const state of states) {
            await test.step(state.name, async () => {
                const found = await inspect(page, await state.open(page));
                // The slash menu leaves typed text behind; remove it.
                if (state.name === 'slash menu open') {
                    await page.keyboard.press('Escape');
                    const editor = page.locator('main textarea.block-input-textarea:focus');
                    await editor.fill('grandchild block');
                    await editor.press('Escape');
                    await waitForRemoteIdle(page);
                }
                await state.close?.(page);
                measured[state.name] = found;
                if (UPDATE) return;

                for (const invariant of INVARIANTS) {
                    const allowed = baseline[state.name]?.[invariant] ?? [];
                    expect.soft(found[invariant].filter(key => !allowed.includes(key)),
                        `${state.name}: ${invariant} violations not in the allowlist`).toEqual([]);
                    expect.soft(allowed.filter(key => !found[invariant].includes(key)),
                        `${state.name}: ${invariant} allowlist entries that no longer violate - delete them`).toEqual([]);
                }
            });
        }

        if (UPDATE) {
            fs.mkdirSync(path.dirname(ALLOWLIST), { recursive: true });
            fs.writeFileSync(ALLOWLIST, JSON.stringify({ ...allowlist, [project]: measured }, null, 2) + '\n');
            return;
        }
        expect.soft(Object.keys(baseline).filter(name => !(name in measured)),
            'allowlist routes that the spec does not visit - delete them').toEqual([]);
        const projects = test.info().config.projects.map(p => p.name);
        expect.soft(Object.keys(allowlist).filter(name => !projects.includes(name)),
            'allowlist sections for projects that do not exist - delete them').toEqual([]);
    });
});
