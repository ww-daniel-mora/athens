import * as fs from 'fs';
import * as path from 'path';
import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import {
    athenaInputFieldLocator, bootWithFeatures, createPage, menuButtonLocator,
    saveLastBlockAndEnter, indentLastBlock, waitForRemoteIdle,
} from './utils';
import { addTypeProperty, makeCurrentPageAType, runTypeCommand } from './types-utils';

// Ticket M0-1 of MOBILE_EXPERIENCE_PLAN.md. On every route/state below:
//   P4  no sideways page scroll
//   P5  every visible control is at least 44x44 CSS px (links inside running
//       block text are exempt)
//   P9  every visible text input and textarea has `enterkeyhint`
//
// Known violations live in test/mobile/invariants-allowlist.json, keyed by
// route/state, invariant, and an element identifier. The test fails on a
// violation that is not listed AND on a listed one that no longer happens, so
// the file only shrinks (principle P13). One identifier can stand for several
// elements of the same kind (e.g. every block bullet on a page), so that the
// keys do not depend on how much data a page holds.
//
// Run:
//   npx playwright test mobile-invariants \
//     --config=playwright.mobile.config.ts --project=mobile-chrome
//
// The baseline was generated once, on a fresh backend, with
// UPDATE_MOBILE_ALLOWLIST=1 in front of that command. Do not regenerate it to
// make a failure go away: that would add entries.

const ALLOWLIST = path.join(__dirname, '..', 'mobile', 'invariants-allowlist.json');
const UPDATE = process.env.UPDATE_MOBILE_ALLOWLIST === '1';

type Invariant = 'P4' | 'P5' | 'P9';
type Found = Record<Invariant, string[]>;
type Allowlist = Record<string, Found>;

const INVARIANTS: Invariant[] = ['P4', 'P5', 'P9'];

// Fixed names, not stamps: they can show up inside element identifiers.
const TYPE = 'MobileBook';
const PROPERTY = 'MobileAuthor';
const NESTED_PAGE = 'mobile-invariants-nested';
const TYPED_PAGE = 'mobile-invariants-typed';
const QUERY_PAGE = 'mobile-invariants-query';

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

    const identify = (el: Element) => {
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
        if (!name && !isData && tag !== 'a' && role !== 'link' && role !== 'option'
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
    return { controls, P5, P9 };
};

// Drawers, menus and dialogs animate in, and the query and graph views render
// in stages. Wait until the boxes of every control stay put for 20 frames.
const waitForStableLayout = async (page: Page) => {
    await page.evaluate(() => { (window as any).__layout = undefined; });
    await page.waitForFunction(() => {
        const w = window as any;
        const signature = Array.from(document.querySelectorAll('a,button,input,textarea,select,[role]'))
            .map(el => {
                const b = el.getBoundingClientRect();
                return `${Math.round(b.x)},${Math.round(b.y)},${Math.round(b.width)},${Math.round(b.height)}`;
            }).join(';');
        const last = w.__layout;
        w.__layout = { signature, frames: last?.signature === signature ? last.frames + 1 : 0 };
        return w.__layout.frames >= 20;
    }, undefined, { polling: 'raf', timeout: 15_000 });
};

// `scopes` is what the user can interact with in this state: the whole body for
// a page, only the overlay when a drawer, dialog or menu covers the page.
const inspect = async (page: Page, scopes: Locator[]): Promise<Found> => {
    await waitForStableLayout(page);
    const P5: string[] = [];
    const P9: string[] = [];
    let controls = 0;
    for (const scope of scopes) {
        await expect(scope).toBeVisible();
        const result = await scope.evaluate(measure);
        controls += result.controls;
        P5.push(...result.P5);
        P9.push(...result.P9);
    }
    // A state that measured nothing was not really reached.
    expect(controls, 'no controls measured').toBeGreaterThan(0);
    const overflows = await page.evaluate(() =>
        document.documentElement.scrollWidth > document.documentElement.clientWidth);
    const unique = (keys: string[]) => Array.from(new Set(keys)).sort();
    return { P4: overflows ? ['document'] : [], P5: unique(P5), P9: unique(P9) };
};

// A full load of `hash`, so no drawer, menu or focus carries over.
const visit = async (page: Page, hash: string) => {
    await page.goto(`/#${hash}`);
    await page.reload();
    await page.locator('[data-athens-ready="true"]').waitFor();
};

const visitPage = async (page: Page, title: string) => {
    await visit(page, `/page-t/${encodeURIComponent(title)}`);
    await expect(page.locator('h1.page-title .block').first()).toHaveText(title);
};

// The narrowest element that holds both ends of the left drawer.
const leftDrawer = (page: Page) => page.locator('div')
    .filter({ has: page.getByRole('button', { name: 'Find or Create a Page' }) })
    .filter({ has: page.getByRole('button', { name: 'Toggle dark theme' }) })
    .last();

// Opening a combobox does not always register on the first try (see
// queries.spec.ts's selectComboboxOption), so retry the whole open-and-pick.
const chooseOption = async (page: Page, step: string, option: string) => {
    const field = page.locator(`[id^="query-config-${step}-"]`).locator('input');
    await expect(async () => {
        await page.keyboard.press('Escape');
        await field.click();
        await field.fill('');
        await field.pressSequentially(option);
        await page.getByRole('option', { name: option, exact: true }).click({ timeout: 3_000 });
        await expect(field).toHaveValue(option, { timeout: 3_000 });
    }).toPass({ timeout: 30_000 });
    await waitForRemoteIdle(page);
};

const createFixtures = async (page: Page) => {
    // A backend that is already running (reuseExistingServer) still has them
    // from the last run.
    await createPage(page, TYPE);
    if (await page.locator('main .type-schema').isVisible()) return;
    await makeCurrentPageAType(page);
    await addTypeProperty(page, PROPERTY);

    await createPage(page, NESTED_PAGE);
    await saveLastBlockAndEnter(page, 'parent block');
    // Each indent is a graph write that re-renders the block; let it land
    // before typing into it.
    await indentLastBlock(page);
    await waitForRemoteIdle(page);
    await saveLastBlockAndEnter(page, 'child block');
    await indentLastBlock(page);
    await waitForRemoteIdle(page);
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

};

type State = { name: string, open: (page: Page) => Promise<Locator[]> };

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
            await page.locator(menuButtonLocator).first().click();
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
            await page.locator(menuButtonLocator).first().click();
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
    },
    {
        name: 'search open',
        open: async page => {
            await visitPage(page, NESTED_PAGE);
            await page.locator(menuButtonLocator).first().click();
            await page.getByRole('button', { name: 'Find or Create a Page' }).click();
            await page.locator(athenaInputFieldLocator).fill('mobile-invariants');
            const dialog = page.getByRole('dialog', { name: 'Find or create a page' });
            await expect(dialog.getByText(NESTED_PAGE).first()).toBeVisible();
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
    test.skip(({ hasTouch }) => !hasTouch, 'touch projects only (playwright.mobile.config.ts)');
    // Fail on the step that is stuck, not on the test's overall timeout.
    test.use({ actionTimeout: 15_000 });

    test('P4, P5 and P9 hold on every route, apart from the recorded baseline', async ({ page }) => {
        test.setTimeout(300_000);
        const allowlist: Allowlist = UPDATE ? {} : JSON.parse(fs.readFileSync(ALLOWLIST, 'utf8'));
        const measured: Allowlist = {};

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
                measured[state.name] = found;
                if (UPDATE) return;

                for (const invariant of INVARIANTS) {
                    const allowed = allowlist[state.name]?.[invariant] ?? [];
                    expect.soft(found[invariant].filter(key => !allowed.includes(key)),
                        `${state.name}: ${invariant} violations not in the allowlist`).toEqual([]);
                    expect.soft(allowed.filter(key => !found[invariant].includes(key)),
                        `${state.name}: ${invariant} allowlist entries that no longer violate - delete them`).toEqual([]);
                }
            });
        }

        if (UPDATE) {
            fs.mkdirSync(path.dirname(ALLOWLIST), { recursive: true });
            fs.writeFileSync(ALLOWLIST, JSON.stringify(measured, null, 2) + '\n');
            return;
        }
        expect.soft(Object.keys(allowlist).filter(name => !(name in measured)),
            'allowlist routes that the spec does not visit - delete them').toEqual([]);
    });
});
