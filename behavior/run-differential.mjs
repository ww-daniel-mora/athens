#!/usr/bin/env node

import { chromium } from 'playwright';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { isDeepStrictEqual } from 'node:util';
import path from 'node:path';

const args = Object.fromEntries(process.argv.slice(2).map((arg, index, all) => {
  if (!arg.startsWith('--')) return [arg, true];
  const inline = arg.indexOf('=');
  if (inline !== -1) return [arg.slice(2, inline), arg.slice(inline + 1)];
  return [arg.slice(2), all[index + 1]?.startsWith('--') ? true : all[index + 1]];
}));

const upstreamUrl = args.upstream;
const currentUrl = args.current;
const outputDir = path.resolve(args.output || 'target/behavior/differential');
const mode = args.mode || 'differential';

if (!currentUrl || (mode === 'differential' && !upstreamUrl)) {
  console.error('usage: run-differential.mjs --current URL [--upstream URL] [--mode differential|modern-only] [--output DIR]');
  process.exit(2);
}

const manifest = JSON.parse(await readFile(new URL('./manifest.json', import.meta.url), 'utf8'));
const viewport = manifest.normalization.viewport;
const titlePrefix = 'Behavior Oracle';
// Share the disposable account with the generic boot/e2e probes. This lets
// the checks run sequentially against one in-memory backend without either
// probe permanently claiming bootstrap with incompatible credentials.
const credentials = {
  email: 'e2e@athens.test',
  password: 'e2e-test-password-not-for-real-use',
  'display-name': 'E2E Test',
  // Matches behavior/docker/current.Dockerfile's pinned CONFIG_EDN
  // :bootstrap-token. The oracle side (built from an older commit, see
  // build_oracle_context) predates the bootstrap-token requirement - an
  // extra, unrecognized body-params key there is simply ignored.
  'bootstrap-token': 'e2e-test-bootstrap-token-not-for-real-use',
};

// components/web.clj's wrap-anti-forgery-except-bearer requires this header
// on every session-cookie route (even unauthenticated ones like login/
// bootstrap), exempting only Authorization: Bearer requests - page.request
// has no browser XHR to inherit it from, so it's set explicitly wherever a
// POST targets the modern/current backend below (never the upstream one,
// which predates this API entirely).
const csrfHeaders = { 'X-Requested-With': 'XMLHttpRequest' };

// Only ever called against the modern/current target (see boot's `modern`
// flag) - upstream predates /api/v1 entirely, so these paths are never
// used against it.
async function ensureAuthenticated(page, baseUrl) {
  const bootstrap = await page.request.post(new URL('/api/v1/auth/bootstrap', baseUrl).toString(), {
    data: credentials,
    headers: csrfHeaders,
  });
  if (bootstrap.ok()) return;
  const login = await page.request.post(new URL('/api/v1/auth/login', baseUrl).toString(), {
    data: { email: credentials.email, password: credentials.password },
    headers: csrfHeaders,
  });
  if (!login.ok()) {
    throw new Error(`authentication setup failed: bootstrap=${bootstrap.status()} login=${login.status()}`);
  }
}

async function boot(browser, name, baseUrl, modern) {
  const context = await browser.newContext({
    viewport,
    colorScheme: 'light',
    locale: manifest.normalization.locale,
    timezoneId: manifest.normalization.timezone,
  });
  await context.addInitScript(() => {
    // Analytics is outside the behavior contract. Keep differential runs
    // hermetic so a PostHog outage/redirect cannot turn into a browser error.
    const noop = () => {};
    window.posthog = {
      __SV: true,
      init: noop,
      capture: noop,
      identify: noop,
      register: noop,
      reset: noop,
      opt_in_capturing: noop,
      opt_out_capturing: noop,
      has_opted_out_capturing: () => true,
      isFeatureEnabled: () => false,
      onFeatureFlags: noop,
      people: { set: noop, set_once: noop },
    };
    window.__ATHENS_RUNTIME_ERRORS__ = [];
    window.addEventListener('error', event => {
      const error = event.error;
      const print = value => {
        try {
          return window.cljs?.core?.pr_str?.call(null, value) || String(value);
        } catch (_ignored) {
          return String(value);
        }
      };
      window.__ATHENS_RUNTIME_ERRORS__.push({
        message: error?.message || event.message,
        printed: print(error),
        data: print(error?.data),
        cause: print(error?.cause),
        filename: event.filename,
        line: event.lineno,
        column: event.colno,
      });
    });
  });
  const page = await context.newPage();
  const consoleErrors = [];
  const pageErrors = [];
  const phase = { value: 'boot' };
  page.on('console', message => {
    if (message.type() === 'error') {
      consoleErrors.push({ text: message.text(), location: message.location(), phase: phase.value });
    }
  });
  page.on('pageerror', error => pageErrors.push({ message: error.message, stack: error.stack, phase: phase.value }));

  if (modern) await ensureAuthenticated(page, baseUrl);
  await page.goto(baseUrl, { waitUntil: 'domcontentloaded' });
  if (modern) {
    await page.locator('[data-athens-ready="true"]').waitFor({ timeout: 30_000 });
  } else {
    await page.locator('[aria-label="Show navigation"]').first().waitFor({ timeout: 30_000 });
  }
  await page.waitForFunction(() => typeof window.__ATHENS_BEHAVIOR__?.snapshot === 'function');
  return { name, baseUrl, context, page, consoleErrors, pageErrors, phase };
}

async function createPage(page, title) {
  const searchButton = page.getByRole('button', { name: 'Find or Create a Page' });
  if (!await searchButton.isVisible()) {
    await page.locator('[aria-label="Show navigation"]').first().click();
    await searchButton.waitFor();
  }
  await searchButton.click();
  const input = page.locator('[placeholder="Find or Create Page"]');
  await input.fill(title);
  await input.press('Enter');
  await page.waitForFunction(expectedTitle => {
    const graphReady = window.__ATHENS_BEHAVIOR__.snapshot(expectedTitle)
      .some(node => node.title === expectedTitle);
    const titleMounted = [...document.querySelectorAll('h1.page-title')]
      .some(element => element.textContent?.includes(expectedTitle)
        || element.querySelector('textarea')?.value === expectedTitle);
    return graphReady && titleMounted;
  }, title);
  await waitForSync(page);
}

async function enterBlock(page, text) {
  let input = page.locator('.block-input-textarea:focus');
  if (!await input.count()) {
    input = page.locator('.block-input-textarea').last();
    await input.click();
  }
  await input.fill('');
  await input.fill(text);
  await input.evaluate(element => {
    element.setSelectionRange(element.value.length, element.value.length);
  });
  await page.waitForFunction(expected => {
    const active = document.activeElement;
    return active?.classList.contains('block-input-textarea')
      && active.value === expected
      && active.selectionStart === expected.length
      && active.selectionEnd === expected.length;
  }, text);
  await input.press('Enter');
  await page.waitForFunction(() => document.activeElement?.classList.contains('block-input-textarea')
    && document.activeElement.value === '');
}

async function snapshot(page, prefix = titlePrefix) {
  return page.evaluate(value => window.__ATHENS_BEHAVIOR__.snapshot(value), prefix);
}

async function waitForSync(page) {
  await page.waitForFunction(() => typeof window.__ATHENS_BEHAVIOR__.synced !== 'function'
    || window.__ATHENS_BEHAVIOR__.synced(), undefined, { timeout: 15_000 });
}

async function diagnostics(page) {
  return page.evaluate(() => window.__ATHENS_BEHAVIOR__.diagnostics?.() || null);
}

async function stableSnapshot(page, prefix = titlePrefix) {
  let previous;
  let stableReads = 0;
  for (let attempt = 0; attempt < 100; attempt += 1) {
    const current = await snapshot(page, prefix);
    const serialized = JSON.stringify(current);
    if (serialized === previous) {
      stableReads += 1;
      if (stableReads === 3) return current;
    } else {
      previous = serialized;
      stableReads = 0;
    }
    await page.waitForTimeout(100);
  }
  throw new Error('canonical graph snapshot did not become stable');
}

async function waitForSnapshot(page, label, predicate, prefix = titlePrefix) {
  let latest;
  for (let attempt = 0; attempt < 150; attempt += 1) {
    latest = await snapshot(page, prefix);
    if (predicate(latest)) {
      await waitForSync(page);
      const settled = await stableSnapshot(page, prefix);
      if (predicate(settled)) return settled;
      latest = settled;
    }
    await page.waitForTimeout(100);
  }
  const debug = await diagnostics(page);
  throw new Error(`canonical graph snapshot never reached ${label}: ${JSON.stringify(latest)}; diagnostics=${JSON.stringify(debug)}`);
}

function pageNode(state, title) {
  return state.find(node => node.title === title);
}

function rootBlockWithString(state, title, string) {
  return pageNode(state, title)?.children?.find(block => block.string === string);
}

async function renderedContract(page, title) {
  return page.evaluate(expectedTitle => {
    const titleElement = [...document.querySelectorAll('h1.page-title')]
      .find(element => element.textContent?.includes(expectedTitle)
        || element.querySelector('textarea')?.value === expectedTitle);
    const article = titleElement?.closest('article');
    const block = text => [...(article?.querySelectorAll('span.block') || [])]
      .find(element => element.textContent?.includes(text));
    const alpha = block('alpha');
    const beta = block('beta');
    const alphaContainer = alpha?.closest('.block-container');
    const alphaContent = alpha?.closest('.block-content');
    const alphaAnchor = alphaContainer?.querySelector('.anchor');
    const pageLink = alpha?.querySelector('.link');
    const pageLinkMarker = alpha?.querySelector('.fmt');
    const hashtag = beta?.querySelector('.hashtag');
    const linkColor = pageLink && getComputedStyle(pageLink).color;
    const contentColor = alphaContent && getComputedStyle(alphaContent).color;
    const anchorRect = alphaAnchor?.getBoundingClientRect();
    const contentRect = alphaContent?.getBoundingClientRect();
    const layout = document.querySelector('#main-layout');

    return {
      pageLinkText: pageLink?.textContent || null,
      pageLinkStyled: Boolean(linkColor && contentColor && linkColor !== contentColor),
      pageLinkMarkersMuted: Boolean(pageLinkMarker
        && Number.parseFloat(getComputedStyle(pageLinkMarker).opacity) < 1),
      hashtagText: hashtag?.textContent || null,
      anchorAndContentShareRow: Boolean(anchorRect && contentRect
        && Math.abs(anchorRect.top - contentRect.top) <= 2),
      layoutFillsViewport: Boolean(layout
        && Math.abs(layout.getBoundingClientRect().height - window.innerHeight) <= 1),
    };
  }, title);
}

async function geometrySanity(page, label) {
  if (!manifest.geometry?.enabled) return [];
  const { maxIconPx, overflowTolerancePx, clippedOutlineTolerancePx } = manifest.geometry;
  return page.evaluate(({ label, maxIconPx, overflowTolerancePx, clippedOutlineTolerancePx }) => {
    const violations = [];
    const describe = element => {
      const id = element.id ? `#${element.id}` : '';
      const classes = typeof element.className === 'string' && element.className
        ? `.${element.className.trim().split(/\s+/).slice(0, 3).join('.')}`
        : '';
      return `${element.tagName.toLowerCase()}${id}${classes}`;
    };

    // Icon-size ceiling: Chakra v3's Icon recipe has no default size at all
    // (v2 implicitly sized bare icons to 1em) - an icon with nothing else
    // constraining it (no Button/IconButton ancestor providing its own
    // implicit icon sizing) can render at an arbitrary, unbounded size.
    for (const svg of document.querySelectorAll('svg')) {
      const rect = svg.getBoundingClientRect();
      if (rect.width > maxIconPx || rect.height > maxIconPx) {
        violations.push({
          type: 'oversized-icon',
          page: label,
          selector: describe(svg),
          width: Math.round(rect.width),
          height: Math.round(rect.height),
        });
      }
    }

    // Viewport-overflow: nothing should extend past the viewport edge unless
    // it's inside a recognized scrollable container. Only the element whose
    // own size (not merely inherited from an already-overflowing parent)
    // introduces the overflow is reported, so one bad container doesn't
    // flood the report with every descendant.
    const viewportWidth = document.documentElement.clientWidth;
    const viewportHeight = document.documentElement.clientHeight;
    const isInsideScrollable = element => {
      let node = element.parentElement;
      while (node) {
        const style = getComputedStyle(node);
        const scrollable = style.overflowX === 'auto' || style.overflowX === 'scroll'
          || style.overflowY === 'auto' || style.overflowY === 'scroll';
        if (scrollable && (node.scrollWidth > node.clientWidth || node.scrollHeight > node.clientHeight)) {
          return true;
        }
        node = node.parentElement;
      }
      return false;
    };
    for (const element of document.querySelectorAll('body *')) {
      const rect = element.getBoundingClientRect();
      if (rect.width === 0 || rect.height === 0) continue;
      const overflowsRight = rect.right > viewportWidth + overflowTolerancePx;
      const overflowsBottom = rect.bottom > viewportHeight + overflowTolerancePx;
      if (!overflowsRight && !overflowsBottom) continue;
      const parentRect = element.parentElement?.getBoundingClientRect();
      const parentAlreadyOverflows = parentRect && (
        (overflowsRight && parentRect.right >= rect.right - 1)
        || (overflowsBottom && parentRect.bottom >= rect.bottom - 1)
      );
      if (parentAlreadyOverflows || isInsideScrollable(element)) continue;
      violations.push({
        type: 'viewport-overflow',
        page: label,
        selector: describe(element),
        right: Math.round(rect.right),
        bottom: Math.round(rect.bottom),
        viewportWidth,
        viewportHeight,
      });
    }

    // Row content underflow: a flex row (e.g. a virtualized table row built
    // from `[role=row]` > `[role=cell]` divs, as in AllPagesTable.tsx) whose
    // children collectively fall well short of the row's own width usually
    // means a column-sizing rule silently failed to apply (flex-basis fell
    // back to `auto`/size-to-content) rather than an intentional narrow
    // row - this is exactly the AllPagesTable bug where a `[role=row] >
    // *:nth-of-type(n)` css-prop selector with no `&` in it wasn't
    // recognized by Chakra v3's runtime css() engine as a selector at all
    // (see AllPagesTable.tsx's columnWidthCss for the full mechanism),
    // leaving a large unstyled gap that no overflow/icon-size check could
    // catch (nothing was overflowing - content was just too *small*, the
    // opposite problem). Only flagged when the row has more than one cell
    // (a single-cell/empty row legitimately may not fill its
    // container) and the gap exceeds a generous tolerance, to avoid flagging
    // intentionally narrow content.
    const rowUnderflowTolerancePx = 40;
    for (const row of document.querySelectorAll('[role="row"]')) {
      const cells = row.querySelectorAll(':scope > [role="cell"], :scope > [role="columnheader"]');
      if (cells.length < 2) continue;
      const rowRect = row.getBoundingClientRect();
      if (rowRect.width === 0) continue;
      let lastCellRight = 0;
      for (const cell of cells) {
        const cellRect = cell.getBoundingClientRect();
        lastCellRight = Math.max(lastCellRight, cellRect.right);
      }
      const gap = rowRect.right - lastCellRight;
      if (gap > rowUnderflowTolerancePx) {
        violations.push({
          type: 'row-content-underflow',
          page: label,
          selector: describe(row),
          rowWidth: Math.round(rowRect.width),
          lastCellRight: Math.round(lastCellRight),
          gapPx: Math.round(gap),
        });
      }
    }

    // Inline-text button height inflation: a Chakra Button rendered inline
    // within running prose (it has a plain, non-empty text-node sibling
    // that shares its own text LINE, in a normal-flow parent - a page-link,
    // hashtag, or url-link sitting in a sentence) but whose own height
    // dramatically exceeds a normal text line's height for its font-size.
    // Chakra's default Button *size* (md) - 0 16px padding, ~40px
    // min-height - is meant for a real clickable control with a
    // comfortable touch target, not a word inside a sentence; that
    // mismatch is what visually reads as text "floating" above or below
    // its line (confirmed directly against a real bug: the hashtag Button
    // in parse_renderer.cljs measured 40px tall against a ~24px
    // surrounding line-height before being fixed with explicit
    // padding/height resets).
    //
    // "Shares its parent" alone (the original form of this check) is too
    // coarse and produced two false positives on the Settings page:
    // settings.cljs's "Log out" Button sits in a plain Box below a
    // separate, full-width Text paragraph ("Role: member") - a real
    // block-stacked sibling, never sharing a line with the button, not
    // prose the button interrupts - and its "Revoke" Button sits in a
    // `Flex align="center"` row next to Text labels - deliberately laid
    // out as discrete toolbar items, not running text. Both are exactly
    // the "real standalone button" case this check means to exclude; ANY
    // Flex/Grid row of a label next to an action button would trip the
    // same false positive. Two conditions now both have to hold, matching
    // what "inline in a sentence" actually means: (1) the shared parent
    // must be in normal document flow, not a Flex/Grid layout (a toolbar
    // row's parent is explicitly Flex/Grid; a paragraph's is not), and
    // (2) the candidate text sibling's own box must vertically overlap the
    // button's (i.e. share a text line) - true for a hashtag between two
    // words in the same paragraph, false for "Role: member" stacked above
    // "Log out" as two separate block-level siblings even though both (1)
    // and a naive sibling check pass for that pair individually.
    const inlineButtonRatioCeiling = 1.8;
    const verticallyOverlaps = (a, b) => a.top < b.bottom && b.top < a.bottom;
    const findInlineTextSiblingRect = element => {
      const parent = element.parentElement;
      if (!parent) return null;
      const parentDisplay = getComputedStyle(parent).display;
      if (parentDisplay.includes('flex') || parentDisplay.includes('grid')) return null;
      for (const node of parent.childNodes) {
        if (node.nodeType === Node.TEXT_NODE && node.textContent.trim().length > 0) {
          const range = document.createRange();
          range.selectNodeContents(node);
          return range.getBoundingClientRect();
        }
      }
      for (const sibling of parent.children) {
        if (sibling === element) continue;
        if (sibling.children.length === 0 && sibling.tagName !== 'BUTTON' && sibling.textContent.trim().length > 0) {
          return sibling.getBoundingClientRect();
        }
      }
      return null;
    };
    for (const button of document.querySelectorAll('button.chakra-button')) {
      const text = button.innerText.trim();
      if (!text) continue;
      const rect = button.getBoundingClientRect();
      if (rect.height === 0) continue;
      const siblingRect = findInlineTextSiblingRect(button);
      if (!siblingRect || !verticallyOverlaps(siblingRect, rect)) continue;
      const fontSize = Number.parseFloat(getComputedStyle(button).fontSize);
      const ratio = rect.height / fontSize;
      if (ratio > inlineButtonRatioCeiling) {
        violations.push({
          type: 'inline-button-height-inflation',
          page: label,
          selector: describe(button),
          text: text.slice(0, 30),
          height: Math.round(rect.height),
          fontSize: Math.round(fontSize),
          ratio: Number(ratio.toFixed(2)),
          ceiling: inlineButtonRatioCeiling,
        });
      }
    }

    // Known compact-text-styled buttons: a fixed allowlist of selectors for
    // Buttons that are deliberately styled to read as plain text/headings
    // rather than boxed controls (identified by their own explicit
    // className, the same convention as css class markers elsewhere in
    // this codebase) but aren't literally inline-in-a-sentence, so the
    // text-sibling check above can't reach them structurally. Add a
    // selector here whenever a new one is found and fixed, the same way
    // maxIconPx/overflowTolerancePx grew from one bug each.
    const compactTextButtonSelectors = ['.hashtag', '.reference-header'];
    for (const selector of compactTextButtonSelectors) {
      for (const button of document.querySelectorAll(selector)) {
        const rect = button.getBoundingClientRect();
        if (rect.height === 0) continue;
        const fontSize = Number.parseFloat(getComputedStyle(button).fontSize);
        const ratio = rect.height / fontSize;
        if (ratio > inlineButtonRatioCeiling) {
          violations.push({
            type: 'inline-button-height-inflation',
            page: label,
            selector: `${selector} (${describe(button)})`,
            text: button.innerText.trim().slice(0, 30),
            height: Math.round(rect.height),
            fontSize: Math.round(fontSize),
            ratio: Number(ratio.toFixed(2)),
            ceiling: inlineButtonRatioCeiling,
          });
        }
      }
    }

    // Zero-size interactive controls: a Chakra Switch's control (the boxed
    // track+thumb, not its label) rendering at 0x0 - functionally still
    // clickable (its hidden checkbox input still toggles), but completely
    // invisible, so a user has no way to discover the control exists at
    // all. Confirmed as a real bug in settings.cljs's "Experimental
    // Feature Flags" toggles: SwitchRoot never received its own generated
    // className (unlike SwitchControl/SwitchThumb/SwitchLabel), so the
    // `--switch-width`/`--switch-height` CSS custom properties the
    // control's own class reads via `var(...)` were never defined
    // anywhere, and resolved to nothing. Generic across every Switch in
    // the app (keyed off Chakra's own `chakra-switch__control` class, not
    // one specific page), not a one-off allowlist entry, since any new
    // Switch usage is equally exposed to the same root cause recurring.
    //
    // Settings is a Dialog overlaying whatever route is active underneath
    // it (e.g. Graph, whose own control panels can be legitimately
    // collapsed via Chakra's Collapsible - height animated to 0, not
    // display:none) - that underlying page stays mounted, so a page-wide
    // selector during the 'settings' phase also reaches switches that are
    // *correctly* 0-height because their whole collapsed section is.
    // isInLegitimatelyCollapsedAncestor walks up the tree and skips those,
    // rather than flagging every 0-size ancestor chain as this bug.
    const isInLegitimatelyCollapsedAncestor = element => {
      for (let ancestor = element.parentElement; ancestor && ancestor !== document.body; ancestor = ancestor.parentElement) {
        const rect = ancestor.getBoundingClientRect();
        if (rect.width === 0 || rect.height === 0) return true;
      }
      return false;
    };
    for (const control of document.querySelectorAll('.chakra-switch__control')) {
      const rect = control.getBoundingClientRect();
      if ((rect.width === 0 || rect.height === 0) && !isInLegitimatelyCollapsedAncestor(control)) {
        violations.push({
          type: 'zero-size-interactive-control',
          page: label,
          selector: describe(control),
          width: Math.round(rect.width),
          height: Math.round(rect.height),
        });
      }
    }

    // Outline clipped by an ancestor's overflow: a CSS `outline` (with or
    // without `outline-offset`) paints outside the element's own box, and
    // an ancestor with `overflow: hidden/clip/scroll/auto` clips anything
    // that escapes ITS box - including a descendant's outline, which
    // isn't "sticking out of the viewport" (the overflow check above
    // wouldn't catch it) and doesn't change the element's own rendered
    // size (nothing here is zero-size or icon-oversized either). Confirmed
    // as a real bug: TaskCreationField.tsx's active-field dashed outline
    // sat inside a generic, unrelated block-content wrapper whose own
    // `overflow: hidden` boundary coincided almost exactly with the
    // field's own top edge, silently clipping the outline's top line with
    // zero margin to spare - found only by manually walking the ancestor
    // chain by hand (see the athens-clojure skill's debugging trail).
    // Only elements with a real, currently-visible outline are checked
    // (outlineStyle !== 'none'), and only the amount that escapes past
    // clippedOutlineTolerancePx is reported, to avoid flagging ordinary
    // sub-pixel rounding.
    const outlinePaintExpansion = element => {
      const style = getComputedStyle(element);
      if (style.outlineStyle === 'none') return 0;
      const width = Number.parseFloat(style.outlineWidth) || 0;
      const offset = Number.parseFloat(style.outlineOffset) || 0;
      return width + offset;
    };
    const clipOverflowValues = new Set(['hidden', 'clip', 'scroll', 'auto']);
    for (const element of document.querySelectorAll('body *')) {
      const expansion = outlinePaintExpansion(element);
      if (expansion <= 0) continue;
      const rect = element.getBoundingClientRect();
      if (rect.width === 0 && rect.height === 0) continue;
      const paintRect = {
        top: rect.top - expansion,
        right: rect.right + expansion,
        bottom: rect.bottom + expansion,
        left: rect.left - expansion,
      };
      for (let ancestor = element.parentElement; ancestor; ancestor = ancestor.parentElement) {
        const ancestorStyle = getComputedStyle(ancestor);
        const clipsY = clipOverflowValues.has(ancestorStyle.overflowY);
        const clipsX = clipOverflowValues.has(ancestorStyle.overflowX);
        if (!clipsX && !clipsY) continue;
        const ancestorRect = ancestor.getBoundingClientRect();
        const edges = {
          top: clipsY ? ancestorRect.top - paintRect.top : 0,
          bottom: clipsY ? paintRect.bottom - ancestorRect.bottom : 0,
          left: clipsX ? ancestorRect.left - paintRect.left : 0,
          right: clipsX ? paintRect.right - ancestorRect.right : 0,
        };
        for (const [edge, amount] of Object.entries(edges)) {
          if (amount > clippedOutlineTolerancePx) {
            violations.push({
              type: 'clipped-outline',
              page: label,
              selector: describe(element),
              ancestorSelector: describe(ancestor),
              edge,
              clippedByPx: Math.round(amount * 10) / 10,
            });
          }
        }
      }
    }

    return violations;
  }, { label, maxIconPx, overflowTolerancePx, clippedOutlineTolerancePx });
}

async function geometrySweep(target) {
  const { page } = target;
  const violations = [];
  const collect = async label => { violations.push(...await geometrySanity(page, label)); };

  const searchButton = page.getByRole('button', { name: 'Find or Create a Page' });
  if (!await searchButton.isVisible()) {
    await page.locator('[aria-label="Show navigation"]').first().click();
    await searchButton.waitFor();
  }

  target.phase.value = 'geometry/daily-notes';
  await page.getByRole('button', { name: 'Daily Notes' }).click();
  await page.waitForFunction(() => window.location.hash === '#/');
  await page.waitForTimeout(500);
  await collect('daily-notes');
  // Scroll the actual content scroll region (not document.body - Athens uses
  // an inner Chakra scroll container) to exercise the infinite-scroll-back
  // sentinel that previously collapsed to zero height and never triggered.
  await page.evaluate(() => {
    const scrollable = [...document.querySelectorAll('*')].find(element => {
      const style = getComputedStyle(element);
      return (style.overflowY === 'auto' || style.overflowY === 'scroll')
        && element.scrollHeight > element.clientHeight
        && element.clientHeight > 200;
    });
    scrollable?.scrollTo(0, scrollable.scrollHeight);
  });
  await page.waitForTimeout(1500);
  await collect('daily-notes-scrolled');

  target.phase.value = 'geometry/welcome-page';
  // The only sidebar-reachable page that exercises breadcrumbs, hashtags,
  // and inline page-links together with an expanded Linked References
  // block - the surface where the inline-button-height-inflation check
  // above (and the bugs it exists to catch) actually live. Neither the
  // synthetic core-editing page nor any other geometrySweep stop renders
  // this combination.
  const welcomeShortcut = page.getByRole('button', { name: 'Welcome', exact: true });
  if (await welcomeShortcut.isVisible().catch(() => false)) {
    await welcomeShortcut.click();
    await page.waitForTimeout(500);
    const linkedRefsToggle = page.getByText(/^Linked References/);
    if (await linkedRefsToggle.isVisible().catch(() => false)) {
      await linkedRefsToggle.waitFor();
      await page.waitForTimeout(500);
    }
    await collect('welcome-page');
    await page.screenshot({ path: path.join(outputDir, `${target.name}-welcome-page.png`), fullPage: true });
  }

  target.phase.value = 'geometry/all-pages';
  await page.getByRole('button', { name: 'All Pages' }).click();
  await page.waitForFunction(() => window.location.hash === '#/pages');
  await page.locator('table').first().waitFor({ timeout: 10_000 }).catch(() => {});
  await collect('all-pages');
  const sortableHeader = page.getByRole('button', { name: /Links|Modified|Created/ }).first();
  if (await sortableHeader.isVisible().catch(() => false)) {
    await sortableHeader.click();
    await page.waitForTimeout(300);
    await collect('all-pages-sorted');
  }
  await page.screenshot({ path: path.join(outputDir, `${target.name}-all-pages.png`), fullPage: true });

  target.phase.value = 'geometry/graph';
  await page.getByRole('button', { name: 'Graph' }).click();
  await page.waitForFunction(() => window.location.hash === '#/graph');
  await page.waitForTimeout(1000);
  await collect('graph-collapsed');
  const nodesSection = page.getByText('Nodes', { exact: true });
  if (await nodesSection.isVisible().catch(() => false)) {
    await nodesSection.click();
    await page.waitForTimeout(500);
    await collect('graph-nodes-expanded');
  }
  await page.screenshot({ path: path.join(outputDir, `${target.name}-graph.png`), fullPage: true });

  target.phase.value = 'geometry/notifications';
  const notificationsButton = page.getByRole('button', { name: 'Notifications' });
  if (await notificationsButton.isVisible().catch(() => false)) {
    await notificationsButton.click();
    await page.waitForTimeout(500);
    await collect('notifications-popover');
    await page.keyboard.press('Escape');
    await page.waitForTimeout(300);
  }

  target.phase.value = 'geometry/settings';
  const sidebarFooter = page.locator('footer').filter({ hasText: 'Athens' }).first();
  await sidebarFooter.getByRole('button').nth(1).click();
  const settingsDialog = page.getByRole('dialog');
  await settingsDialog.waitFor();
  await page.waitForTimeout(500);
  await collect('settings');
  await page.screenshot({ path: path.join(outputDir, `${target.name}-settings.png`), fullPage: true });
  await settingsDialog.getByRole('button', { name: 'Close' }).click();
  await settingsDialog.waitFor({ state: 'hidden' });

  return violations;
}

async function sharedJourney(target) {
  const { page } = target;
  const title = `${titlePrefix} Core Editing`;
  await createPage(page, title);

  const states = {};
  states.created = await stableSnapshot(page, title);

  await enterBlock(page, 'alpha [[Behavior Reference]]');
  await waitForSnapshot(page, 'the alpha block', state =>
    Boolean(rootBlockWithString(state, title, 'alpha [[Behavior Reference]]')), title);
  await enterBlock(page, 'beta #behavior-tag');
  await waitForSnapshot(page, 'the beta block', state =>
    Boolean(rootBlockWithString(state, title, 'beta #behavior-tag')), title);
  await enterBlock(page, 'gamma');
  states.edited = await waitForSnapshot(page, 'the gamma block', state =>
    Boolean(rootBlockWithString(state, title, 'gamma')), title);

  await page.getByText('gamma', { exact: true }).click();
  const gamma = page.locator('.block-input-textarea:focus');
  await gamma.press('Tab');
  states.indented = await waitForSnapshot(page, 'gamma nested below beta', state => {
    const beta = rootBlockWithString(state, title, 'beta #behavior-tag');
    return Boolean(beta?.children?.some(block => block.string === 'gamma'));
  }, title);
  await gamma.press('Shift+Tab');
  states.unindented = await waitForSnapshot(page, 'gamma returned to the page root', state =>
    Boolean(rootBlockWithString(state, title, 'gamma')), title);
  states.rendered = await renderedContract(page, title);

  await page.screenshot({ path: path.join(outputDir, `${target.name}-core.png`), fullPage: true });
  return states;
}

async function undoRedoJourney(target) {
  const { page } = target;
  const title = `${titlePrefix} Undo Redo`;
  await createPage(page, title);
  const stackDepths = { created: await diagnostics(page) };

  await enterBlock(page, 'one');
  await waitForSnapshot(page, 'undo fixture block one', state =>
    Boolean(rootBlockWithString(state, title, 'one')), title);
  stackDepths.one = await diagnostics(page);
  await enterBlock(page, 'two');
  await waitForSnapshot(page, 'undo fixture block two', state =>
    Boolean(rootBlockWithString(state, title, 'two')), title);
  stackDepths.two = await diagnostics(page);
  await enterBlock(page, 'three');

  const states = {};
  states.withThree = await waitForSnapshot(page, 'undo fixture block three', state =>
    Boolean(rootBlockWithString(state, title, 'three')), title);
  stackDepths.three = await diagnostics(page);

  await page.keyboard.press('Control+Z');
  states.undoLast = await waitForSnapshot(page, 'the last input undone', state =>
    !rootBlockWithString(state, title, 'three')
      && Boolean(rootBlockWithString(state, title, 'two')), title);
  stackDepths.undoLast = await diagnostics(page);
  await page.keyboard.press('Control+Z');
  await waitForSnapshot(page, 'the second input undone', state =>
    !rootBlockWithString(state, title, 'two')
      && Boolean(rootBlockWithString(state, title, 'one')), title);
  stackDepths.undoSecond = await diagnostics(page);
  await page.keyboard.press('Control+Z');
  try {
    states.undoAll = await waitForSnapshot(page, 'all three inputs undone with one empty editor', state => {
      const children = pageNode(state, title)?.children;
      return children?.length === 1 && children[0].string === '';
    }, title);
  } catch (error) {
    error.message += `; stackDepths=${JSON.stringify(stackDepths)}`;
    throw error;
  }
  stackDepths.undoAll = await diagnostics(page);

  await page.keyboard.press('Control+Shift+Z');
  await waitForSnapshot(page, 'the first input redone', state =>
    Boolean(rootBlockWithString(state, title, 'one')), title);
  await page.keyboard.press('Control+Shift+Z');
  await waitForSnapshot(page, 'the second input redone', state =>
    Boolean(rootBlockWithString(state, title, 'two')), title);
  await page.keyboard.press('Control+Shift+Z');
  states.redone = await waitForSnapshot(page, 'all three inputs redone', state =>
    Boolean(rootBlockWithString(state, title, 'three')), title);
  stackDepths.redone = await diagnostics(page);

  return states;
}

async function navigationAndSettingsJourney(target) {
  const { page } = target;
  const searchButton = page.getByRole('button', { name: 'Find or Create a Page' });
  const navigationToggle = page.locator('[aria-label="Show navigation"]').first();
  const initiallyOpen = await searchButton.isVisible();

  target.phase.value = 'navigation/sidebar-close';
  await navigationToggle.click();
  await page.waitForFunction(wasOpen => {
    const button = [...document.querySelectorAll('button')]
      .find(element => element.textContent?.includes('Find or Create a Page'));
    return Boolean(button && button.getBoundingClientRect().width > 0) !== wasOpen;
  }, initiallyOpen);
  const toggledOpen = await searchButton.isVisible();

  target.phase.value = 'navigation/sidebar-open';
  await navigationToggle.click();
  await searchButton.waitFor({ state: initiallyOpen ? 'visible' : 'hidden' });
  if (!initiallyOpen) {
    await navigationToggle.click();
    await searchButton.waitFor({ state: 'visible' });
  }

  const sidebarFooter = page.locator('footer').filter({ hasText: 'Athens' }).first();
  const sidebarButtons = sidebarFooter.getByRole('button');
  const initialDark = await page.locator('body').evaluate(body => body.classList.contains('is-theme-dark'));
  target.phase.value = 'navigation/theme-toggle';
  await sidebarButtons.nth(0).click();
  await page.waitForFunction(wasDark => document.body.classList.contains('is-theme-dark') !== wasDark, initialDark);
  const themeChanged = await page.locator('body').evaluate((body, wasDark) =>
    body.classList.contains('is-theme-dark') !== wasDark, initialDark);
  await sidebarButtons.nth(0).click();
  await page.waitForFunction(wasDark => document.body.classList.contains('is-theme-dark') === wasDark, initialDark);

  target.phase.value = 'navigation/settings-open';
  await sidebarButtons.nth(1).click();
  const settingsDialog = page.getByRole('dialog');
  await settingsDialog.waitFor();
  const settingsOpened = await settingsDialog.getByText('Settings', { exact: true }).isVisible();
  await settingsDialog.getByRole('button', { name: 'Close' }).click();
  await settingsDialog.waitFor({ state: 'hidden' });

  target.phase.value = 'navigation/all-pages';
  await page.getByRole('button', { name: 'All Pages' }).click();
  await page.waitForFunction(() => window.location.hash === '#/pages');
  const allPagesHash = new URL(page.url()).hash;
  target.phase.value = 'navigation/graph';
  await page.getByRole('button', { name: 'Graph' }).click();
  await page.waitForFunction(() => window.location.hash === '#/graph');
  const graphHash = new URL(page.url()).hash;
  target.phase.value = 'navigation/daily-notes';
  await page.getByRole('button', { name: 'Daily Notes' }).click();
  await page.waitForFunction(() => window.location.hash === '#/');
  const homeHash = new URL(page.url()).hash;

  return {
    initiallyOpen,
    toggledOpen,
    restoredOpen: await searchButton.isVisible(),
    themeChanged,
    themeRestored: await page.locator('body').evaluate((body, wasDark) =>
      body.classList.contains('is-theme-dark') === wasDark, initialDark),
    settingsOpened,
    settingsClosed: !await settingsDialog.isVisible(),
    allPagesHash,
    graphHash,
    homeHash,
  };
}

async function modernContracts(target) {
  const health = await target.page.request.get(new URL('/health-check', target.baseUrl).toString());
  const metrics = await target.page.request.get(new URL('/metrics', target.baseUrl).toString());
  const session = await target.page.request.get(new URL('/api/v1/auth/session', target.baseUrl).toString());
  const anonymous = await target.context.browser().newContext();
  const anonymousPage = await anonymous.newPage();
  const anonymousSession = await anonymousPage.request.get(new URL('/api/v1/auth/session', target.baseUrl).toString());
  await anonymous.close();
  return {
    health: { status: health.status(), body: await health.text() },
    metrics: {
      status: metrics.status(),
      hasHttpMetric: (await metrics.text()).includes('http_requests'),
    },
    authenticatedSessionStatus: session.status(),
    anonymousSessionStatus: anonymousSession.status(),
  };
}

async function authAdminContracts(target) {
  const endpoint = pathName => new URL(pathName, target.baseUrl).toString();
  target.phase.value = 'auth/second-bootstrap';
  const secondBootstrap = await target.page.request.post(endpoint('/api/v1/auth/bootstrap'), {
    data: credentials,
    headers: csrfHeaders,
  });

  const loginContext = await target.context.browser().newContext();
  const loginPage = await loginContext.newPage();
  const wrongLogin = await loginPage.request.post(endpoint('/api/v1/auth/login'), {
    data: { email: credentials.email, password: 'definitely-wrong' },
    headers: csrfHeaders,
  });
  const login = await loginPage.request.post(endpoint('/api/v1/auth/login'), {
    data: { email: credentials.email, password: credentials.password },
    headers: csrfHeaders,
  });
  const loginSession = await loginPage.request.get(endpoint('/api/v1/auth/session'));
  const logout = await loginPage.request.post(endpoint('/api/v1/auth/logout'), { headers: csrfHeaders });
  const loggedOutSession = await loginPage.request.get(endpoint('/api/v1/auth/session'));
  await loginContext.close();

  const member = {
    email: 'behavior-member@athens.test',
    password: 'behavior-member-password-not-for-real-use',
    displayName: 'Behavior Member',
  };
  target.phase.value = 'auth/admin-invite';
  const invite = await target.page.request.post(endpoint('/api/v1/admin/invites/link'), {
    data: { role: 'member' },
    headers: csrfHeaders,
  });
  const inviteBody = await invite.json();
  const inviteToken = decodeURIComponent(inviteBody.url?.split('/').pop() || '');
  const pendingInvitesResponse = await target.page.request.get(endpoint('/api/v1/admin/users'));
  const pendingInvites = await pendingInvitesResponse.json();
  const pendingInvite = pendingInvites.invites?.find(candidate =>
    candidate['invite/uid'] === inviteBody.invite?.['invite/uid']);

  const memberContext = await target.context.browser().newContext();
  const memberPage = await memberContext.newPage();
  const completeInvite = await memberPage.request.post(endpoint('/api/v1/auth/complete-invite'), {
    data: {
      'invite-token': inviteToken,
      email: member.email,
      password: member.password,
      'display-name': member.displayName,
    },
    headers: csrfHeaders,
  });
  const completedAccount = completeInvite.ok() ? await completeInvite.json() : {};
  const memberUid = completedAccount['user/uid'];
  const reusedInvite = await memberPage.request.post(endpoint('/api/v1/auth/complete-invite'), {
    data: {
      'invite-token': inviteToken,
      email: 'different@example.com',
      password: member.password,
      'display-name': member.displayName,
    },
    headers: csrfHeaders,
  });
  const memberSession = await memberPage.request.get(endpoint('/api/v1/auth/session'));
  const memberAdminBefore = await memberPage.request.get(endpoint('/api/v1/admin/users'));
  target.phase.value = 'auth/member-profile-directory-token';
  const updateProfile = await memberPage.request.post(endpoint('/api/v1/users/profile'), {
    data: { 'display-name': 'Behavior Member Updated' },
    headers: csrfHeaders,
  });
  const directory = await memberPage.request.get(endpoint('/api/v1/users'));
  const tokenCreated = await memberPage.request.post(endpoint('/api/v1/tokens'), {
    data: { 'display-name': 'Behavior automation' },
    headers: csrfHeaders,
  });
  const tokenBody = tokenCreated.ok() ? await tokenCreated.json() : {};
  const tokenValue = tokenBody['token/value'];
  const tokenUid = tokenBody['token/uid'];
  const tokensListed = await memberPage.request.get(endpoint('/api/v1/tokens'));
  const tokenRevoked = await memberPage.request.post(endpoint(`/api/v1/tokens/${tokenUid}/revoke`), {
    headers: csrfHeaders,
  });
  const revokedBearer = await memberPage.request.get(endpoint('/api/v1/pages'), {
    headers: { Authorization: `Bearer ${tokenValue}` },
  });
  const liveTokenCreated = await memberPage.request.post(endpoint('/api/v1/tokens'), {
    data: { 'display-name': 'Revocation check' },
    headers: csrfHeaders,
  });
  const liveTokenBody = liveTokenCreated.ok() ? await liveTokenCreated.json() : {};
  target.phase.value = 'auth/admin-promote';
  const promote = await target.page.request.post(endpoint(`/api/v1/admin/users/${memberUid}/role`), {
    data: { role: 'admin' },
    headers: csrfHeaders,
  });
  const memberAdminAfter = await memberPage.request.get(endpoint('/api/v1/admin/users'));
  target.phase.value = 'auth/admin-revoke';
  const revoke = await target.page.request.post(endpoint(`/api/v1/admin/users/${memberUid}/revoke`), {
    headers: csrfHeaders,
  });
  const revokedSession = await memberPage.request.get(endpoint('/api/v1/auth/session'));
  const accountRevokedBearer = await memberPage.request.get(endpoint('/api/v1/pages'), {
    headers: { Authorization: `Bearer ${liveTokenBody['token/value']}` },
  });
  await memberContext.close();

  return {
    secondBootstrapStatus: secondBootstrap.status(),
    wrongLoginStatus: wrongLogin.status(),
    loginStatus: login.status(),
    loginSessionStatus: loginSession.status(),
    logoutStatus: logout.status(),
    loggedOutSessionStatus: loggedOutSession.status(),
    inviteStatus: invite.status(),
    pendingInviteVisibleWithoutSecret: Boolean(pendingInvite && inviteToken
      && !JSON.stringify(pendingInvite).includes(inviteToken)),
    completeInviteStatus: completeInvite.status(),
    reusedInviteStatus: reusedInvite.status(),
    memberSessionStatus: memberSession.status(),
    memberAdminBeforeStatus: memberAdminBefore.status(),
    updateProfileStatus: updateProfile.status(),
    directoryStatus: directory.status(),
    tokenCreatedStatus: tokenCreated.status(),
    tokensListedStatus: tokensListed.status(),
    tokenRevokedStatus: tokenRevoked.status(),
    revokedBearerStatus: revokedBearer.status(),
    liveTokenCreatedStatus: liveTokenCreated.status(),
    promoteStatus: promote.status(),
    memberAdminAfterStatus: memberAdminAfter.status(),
    revokeStatus: revoke.status(),
    revokedSessionStatus: revokedSession.status(),
    accountRevokedBearerStatus: accountRevokedBearer.status(),
  };
}

async function twoClientSyncContract(target) {
  const { page } = target;
  const peer = await boot(target.context.browser(), 'current-peer', target.baseUrl, true);
  const title = `${titlePrefix} Two Client Sync`;

  target.phase.value = 'two-client/create-primary';
  await createPage(page, title);
  await enterBlock(page, 'from primary');
  const primaryCreated = await waitForSnapshot(page, 'the primary client block', state =>
    Boolean(rootBlockWithString(state, title, 'from primary')), title);
  const peerReceived = await waitForSnapshot(peer.page, 'the primary block on the peer', state =>
    Boolean(rootBlockWithString(state, title, 'from primary')), title);

  peer.phase.value = 'two-client/open-peer';
  await createPage(peer.page, title);
  await enterBlock(peer.page, 'from peer');
  const primaryReceived = await waitForSnapshot(page, 'the peer block on the primary', state =>
    Boolean(rootBlockWithString(state, title, 'from peer')), title);

  peer.phase.value = 'two-client/offline';
  await peer.page.evaluate(() => window.__ATHENS_BEHAVIOR__.dropConnection());
  await peer.page.waitForFunction(() => window.__ATHENS_BEHAVIOR__.diagnostics()['connection-status'] === 'reconnecting');

  target.phase.value = 'two-client/write-while-peer-offline';
  await enterBlock(page, 'while peer offline');
  const primaryOfflineWritten = await waitForSnapshot(page, 'the offline-period block on primary', state =>
    Boolean(rootBlockWithString(state, title, 'while peer offline')), title);

  peer.phase.value = 'two-client/reconnect';
  const peerReconnected = await waitForSnapshot(peer.page, 'the offline-period block after reconnect', state =>
    Boolean(rootBlockWithString(state, title, 'while peer offline')), title);

  const result = {
    primaryCreated,
    peerReceived,
    primaryReceived,
    primaryOfflineWritten,
    peerReconnected,
    peerConsoleErrors: peer.consoleErrors,
    peerPageErrors: peer.pageErrors,
  };
  await peer.context.close();
  return result;
}

function visualComparison() {
  const upstreamImage = path.join(outputDir, 'upstream-core.png');
  const currentImage = path.join(outputDir, 'current-core.png');
  const diffImage = path.join(outputDir, 'core-diff.png');
  const identify = image => spawnSync('identify', ['-format', '%w %h', image], { encoding: 'utf8' });
  const upstreamSizeResult = identify(upstreamImage);
  const currentSizeResult = identify(currentImage);
  if (upstreamSizeResult.error || currentSizeResult.error) {
    return { equal: false, error: 'ImageMagick identify is required for visual comparison' };
  }
  const upstreamSize = upstreamSizeResult.stdout.trim().split(/\s+/).map(Number);
  const currentSize = currentSizeResult.stdout.trim().split(/\s+/).map(Number);
  const dimensionsEqual = isDeepStrictEqual(upstreamSize, currentSize);
  if (!dimensionsEqual) {
    return { equal: false, dimensionsEqual, upstreamSize, currentSize, changedPixelRatio: 1 };
  }

  const comparison = spawnSync('compare', [
    '-metric', 'AE',
    '-fuzz', `${manifest.visual.fuzzPercent}%`,
    upstreamImage,
    currentImage,
    diffImage,
  ], { encoding: 'utf8' });
  if (comparison.error || ![0, 1].includes(comparison.status)) {
    return {
      equal: false,
      error: comparison.error?.message || comparison.stderr.trim() || `compare exited ${comparison.status}`,
    };
  }
  const changedPixels = Number.parseFloat(comparison.stderr.trim() || '0');
  const totalPixels = upstreamSize[0] * upstreamSize[1];
  const changedPixelRatio = changedPixels / totalPixels;
  return {
    equal: changedPixelRatio <= manifest.visual.maximumChangedPixelRatio,
    dimensionsEqual,
    upstreamSize,
    currentSize,
    changedPixels,
    changedPixelRatio,
    maximumChangedPixelRatio: manifest.visual.maximumChangedPixelRatio,
    fuzzPercent: manifest.visual.fuzzPercent,
    diffImage,
  };
}

function htmlEscape(value) {
  return value.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');
}

await mkdir(outputDir, { recursive: true });
const browser = await chromium.launch({ headless: true });
const report = { mode, generatedAt: new Date().toISOString(), oracle: manifest.oracle.expectedCommit, targets: {}, comparisons: [] };
let failed = false;
let upstream;
let current;

try {
  if (mode === 'differential') upstream = await boot(browser, 'upstream', upstreamUrl, false);
  current = await boot(browser, 'current', currentUrl, true);

  if (upstream) {
    upstream.phase.value = 'core-editing';
    report.targets.upstream = { states: await sharedJourney(upstream) };
    upstream.phase.value = 'undo-redo';
    report.targets.upstream.undoRedo = await undoRedoJourney(upstream);
    upstream.phase.value = 'navigation-settings';
    report.targets.upstream.navigationAndSettings = await navigationAndSettingsJourney(upstream);
    report.targets.upstream.consoleErrors = upstream.consoleErrors;
    report.targets.upstream.pageErrors = upstream.pageErrors;
  }

  current.phase.value = 'core-editing';
  report.targets.current = { states: await sharedJourney(current) };
  current.phase.value = 'undo-redo';
  report.targets.current.undoRedo = await undoRedoJourney(current);
  current.phase.value = 'navigation-settings';
  report.targets.current.navigationAndSettings = await navigationAndSettingsJourney(current);
  if (manifest.geometry?.enabled) {
    current.phase.value = 'geometry-sweep';
    report.targets.current.geometryViolations = await geometrySweep(current);
  }
  current.phase.value = 'two-client-sync';
  report.targets.current.twoClient = await twoClientSyncContract(current);
  current.phase.value = 'modern-contracts';
  report.targets.current.contracts = await modernContracts(current);
  current.phase.value = 'auth-admin-contracts';
  report.targets.current.authAdmin = await authAdminContracts(current);
  report.targets.current.runtimeErrors = await current.page.evaluate(() => window.__ATHENS_RUNTIME_ERRORS__);
  report.targets.current.consoleErrors = current.consoleErrors;
  report.targets.current.pageErrors = current.pageErrors;

  if (upstream) {
    for (const stateName of Object.keys(report.targets.upstream.states)) {
      const equal = isDeepStrictEqual(report.targets.upstream.states[stateName], report.targets.current.states[stateName]);
      report.comparisons.push({ scenario: `core-editing/${stateName}`, equal });
      if (!equal) failed = true;
    }
    for (const stateName of Object.keys(report.targets.upstream.undoRedo)) {
      const equal = isDeepStrictEqual(report.targets.upstream.undoRedo[stateName], report.targets.current.undoRedo[stateName]);
      report.comparisons.push({ scenario: `undo-redo/${stateName}`, equal });
      if (!equal) failed = true;
    }
    const navigationEqual = isDeepStrictEqual(
      report.targets.upstream.navigationAndSettings,
      report.targets.current.navigationAndSettings,
    );
    report.comparisons.push({ scenario: 'sidebar-navigation-theme-settings', equal: navigationEqual });
    if (!navigationEqual) failed = true;

    if (manifest.visual.enabled) {
      const visual = visualComparison();
      report.comparisons.push({ scenario: 'visual/core-editing', ...visual });
      if (!visual.equal) failed = true;
    }
  }

  if (manifest.geometry?.enabled) {
    const geometryViolations = report.targets.current.geometryViolations || [];
    report.comparisons.push({
      scenario: 'geometry/icon-size-and-overflow',
      equal: geometryViolations.length === 0,
      violations: geometryViolations,
    });
    if (geometryViolations.length > 0) failed = true;
  }

  const contracts = report.targets.current.contracts;
  const contractsPass = contracts.health.status === 200
    && contracts.health.body === 'ok'
    && contracts.metrics.status === 200
    && contracts.metrics.hasHttpMetric
    && contracts.authenticatedSessionStatus === 200
    && contracts.anonymousSessionStatus === 401;
  report.comparisons.push({ scenario: 'modern/health-metrics-session', equal: contractsPass });
  if (!contractsPass || current.consoleErrors.length || current.pageErrors.length) failed = true;

  const authAdmin = report.targets.current.authAdmin;
  const authAdminPass = authAdmin.secondBootstrapStatus === 403
    && authAdmin.wrongLoginStatus === 401
    && authAdmin.loginStatus === 200
    && authAdmin.loginSessionStatus === 200
    && authAdmin.logoutStatus === 200
    && authAdmin.loggedOutSessionStatus === 401
    && authAdmin.inviteStatus === 201
    && authAdmin.pendingInviteVisibleWithoutSecret
    && authAdmin.completeInviteStatus === 200
    // RFC 9457 semantics now (docs/adr/0004): a consumed invite is a real
    // conflict with existing state (:secure-store/error :invite-unavailable),
    // not a validation error - 409, not the old flat 400 every admin-route
    // error used to return regardless of category (see api-v1.problem's
    // secure-store-error-status).
    && authAdmin.reusedInviteStatus === 409
    && authAdmin.memberSessionStatus === 200
    && authAdmin.memberAdminBeforeStatus === 403
    && authAdmin.updateProfileStatus === 200
    && authAdmin.directoryStatus === 200
    && authAdmin.tokenCreatedStatus === 200
    && authAdmin.tokensListedStatus === 200
    && authAdmin.tokenRevokedStatus === 200
    && authAdmin.revokedBearerStatus === 401
    && authAdmin.liveTokenCreatedStatus === 200
    && authAdmin.promoteStatus === 200
    && authAdmin.memberAdminAfterStatus === 200
    && authAdmin.revokeStatus === 200
    && authAdmin.revokedSessionStatus === 401
    && authAdmin.accountRevokedBearerStatus === 401;
  report.comparisons.push({ scenario: 'modern/auth-invite-role-revoke', equal: authAdminPass });
  if (!authAdminPass) failed = true;

  const twoClient = report.targets.current.twoClient;
  const twoClientPass = isDeepStrictEqual(twoClient.primaryCreated, twoClient.peerReceived)
    && isDeepStrictEqual(twoClient.primaryOfflineWritten, twoClient.peerReconnected)
    && twoClient.peerConsoleErrors.length === 0
    && twoClient.peerPageErrors.length === 0;
  report.comparisons.push({ scenario: 'modern/reconnect-and-two-client-sync', equal: twoClientPass });
  if (!twoClientPass) failed = true;

  if (upstream) await upstream.context.close();
  await current.context.close();
} catch (error) {
  failed = true;
  if (current) {
    report.targets.current ||= {};
    report.targets.current.runtimeErrors = await current.page.evaluate(() => window.__ATHENS_RUNTIME_ERRORS__).catch(() => []);
    report.targets.current.consoleErrors = current.consoleErrors;
    report.targets.current.pageErrors = current.pageErrors;
  }
  report.fatal = { message: error.message, stack: error.stack };
} finally {
  await browser.close();
}

report.status = failed ? 'FAIL' : 'PASS';
await writeFile(path.join(outputDir, 'report.json'), `${JSON.stringify(report, null, 2)}\n`);
await writeFile(path.join(outputDir, 'report.html'), `<!doctype html><meta charset="utf-8"><title>Athens behavior report</title><style>body{font:14px ui-monospace,monospace;margin:2rem;white-space:pre-wrap} .PASS{color:#087830}.FAIL{color:#b42318}</style><h1 class="${report.status}">${report.status}: Athens behavior harness</h1><pre>${htmlEscape(JSON.stringify(report, null, 2))}</pre>`);
console.log(JSON.stringify({ status: report.status, report: path.join(outputDir, 'report.json') }));
process.exit(failed ? 1 : 0);
