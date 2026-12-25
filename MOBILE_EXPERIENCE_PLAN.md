# Mobile and desktop experience plan

Drafted 2026-12-24. Status: **all nine decisions in section 3 made on 2026-12-24; ready to execute.**

Goal: Athens is as good to use on a phone or tablet browser as it is on a
desktop browser, without the desktop getting worse along the way.

This plan replaces the phase sequencing in `MOBILE_READINESS_ROADMAP.md`,
which predates ADR-0008 and still describes the deleted Task and Board
code. It keeps both rules from `doc/adr/0028-mobile-responsive-web.md`:
one responsive web client, no native app, no second UI.

**Scope, decided 2026-12-24: mobile means Android, in Firefox and
Chrome.** Firefox for Android is the owner's own browser, so it is the one
the device checks in section 5 are done in. Safari on iPhone and iPad is
not supported: nothing here is built, tested or device-checked for it, and
no ticket may spend time on a Safari-only failure.

Playwright cannot emulate a mobile Firefox (its Firefox build rejects
`isMobile`). So the automated mobile run uses Android Chrome profiles plus
a desktop Firefox project at phone size with touch enabled (M0-4), and
anything that only a real Firefox for Android can show is a device check.

It has four parts:

1. Where things stand (what is known, and how well it is known).
2. Principles to keep, each with a check that fails when it is broken.
3. Decisions needed from the project owner before some tickets can start.
4. Tickets, each with exit criteria, written to be handed one at a time to
   an execution model.

## 1. Where things stand

### Already done (from the readiness roadmap, verified at the time)

- Left and right sidebars collapse to drawers below `md`.
- All Pages table and the query table no longer overflow at phone width.
- Board cards: swipe scrolls, tap works, hold-and-drag reorders.
- `playwright.mobile.config.ts` runs the whole e2e suite on three
  Android-only projects (since m0-4): `mobile-chrome`, `android-tablet`
  and `firefox-touch`.
- Typed blocks: tapping a slot focuses its editor on WebKit (fixed in
  beta.71).

### Gaps found by searching the source on 2026-12-24

These come from grep, not from a live device. Ticket M0-1 turns them into
measured facts before anything is fixed.

| Gap | Evidence | Why it matters on a phone |
|---|---|---|
| No on-screen way to indent or outdent a block | Indent is bound to Tab only (`views/blocks/textarea_keydown.cljs`) | A phone has no Tab key, so an outliner cannot be outlined |
| Block reordering by touch has no test | The bullet uses HTML5 `draggable` (`views/blocks/core.cljs:562`). Long-press on the bullet also fires the block menu | Android Chrome can start an HTML5 drag from a long-press; whether Firefox for Android does is not confirmed. Nobody has checked either here, or that the menu does not get in the way |
| Nothing reacts to the on-screen keyboard | No use of `visualViewport` anywhere | The keyboard can cover the block being typed in, and menus can open under it |
| No safe-area handling | No `safe-area-inset`, no `viewport-fit=cover` | Content can sit under the notch or the home indicator |
| No `enterkeyhint`; `inputmode` in two files only | grep | The keyboard's action key is unlabelled, and number fields get a letter keyboard |
| 18 files use hover handlers or `_hover` | grep | Anything revealed only on hover cannot be reached by touch |
| Touch target sizes never measured | Roadmap says "still open" | Small targets cause mis-taps |
| Graph view pan and zoom by touch never checked | Roadmap says "still open" | |
| Not installable | No web app manifest | Cannot be added to the home screen as an app |
| The mobile test run is not known to be green | Last full run recorded was 138 of 162 (August); on Safari profiles as well as Android | A red baseline hides new regressions |
| Typing `::` quickly drops keystrokes | Found during ADR-0008 work, on desktop too | Property creation is unreliable |

### What "great on desktop" means here

Desktop quality work is already scoped in `docs/UX_AUDIT_2026-10.md`
(phases 4 and 5, waiting on nine design decisions). This plan does not
repeat it. Its job for desktop is to guarantee that mobile work changes
nothing on a fine-pointer, wide-viewport browser unless a ticket says so.
Principle P1 and ticket M0-3 enforce that.

## 2. Principles to keep

Each principle has a check. A ticket is not done while any check fails.
Checks marked *(new)* are built by the M0 tickets.

| # | Principle | Check |
|---|---|---|
| P1 | **Desktop does not regress.** A mobile ticket changes nothing at fine pointer and 1440px unless it says so. | `npm run client:e2e` passes. `npm run client:visual` shows no desktop snapshot diffs the ticket did not declare. |
| P2 | **Input mode and layout use different signals** (ADR 0028 rule 1). Touch behaviour is gated on `(pointer: coarse)`. Layout is gated on viewport width. | *(new)* `scripts/check-input-signals.sh` lists every use of both signals and fails on any use missing from `test/mobile/signal-allowlist.txt`. Each allowlist line names the file and says "layout" or "input mode". |
| P3 | **One component tree** (ADR 0028 rule 2). Narrow screens get a flatter layout of the same components. A touch-only control needs a written reason in its ticket. | Review: no new file or component named `*Mobile*`; any touch-only control cites its ticket. |
| P4 | **No sideways page scroll** from 320px to 430px wide. | *(new)* `mobile-invariants.spec.ts`: on every route in its list, `document.documentElement.scrollWidth <= clientWidth`. |
| P5 | **Touch targets are at least 44 by 44 CSS pixels on a coarse pointer.** Desktop density is unchanged. Links inside running text are exempt. | *(new)* `mobile-invariants.spec.ts` measures every visible button, link, input and `[role]` control. |
| P6 | **Nothing is hover-only.** Every action or piece of information revealed on hover is reachable by tap. | *(new)* `test/mobile/hover-inventory.md` lists each hover site and its tap equivalent. `check-input-signals.sh` fails when a hover site is missing from it. |
| P7 | **Every keyboard-only action has a touch path.** | *(new)* `test/mobile/action-parity.md`: one row per action (indent, outdent, move, undo, redo, open menu, zoom in, select, search). Each row names the mobile e2e test that performs it by touch. |
| P8 | **The on-screen keyboard never hides what you are typing in**, and menus stay inside the visible area. | Automated: a test shrinks the visual viewport and asserts the focused element and any open menu are inside it. Manual: the device checklist in section 5. |
| P9 | **Every text input sets `enterkeyhint`, and `inputmode` where the default keyboard is wrong.** | *(new)* `mobile-invariants.spec.ts` checks the attribute on every text input and textarea. |
| P10 | **Focus is driven by events and lifecycle, never by sleeps.** | grep: no new `waitForTimeout` in tests; no new `setTimeout` with a non-zero delay around `.focus()`. |
| P11 | **Motion explains and can be turned off.** | Existing: reduced-motion run of the changed surface. |
| P12 | **Light and dark both work.** | Existing: `a11y.spec.ts` in both themes on the mobile projects too. |
| P13 | **Allowlists only shrink.** Known violations are recorded once in M0-1. Later tickets remove entries; none may add one. | Review of the diff. `git diff --stat` on the allowlist files shows deletions only. |

## 3. Decisions

All nine were decided by the project owner on 2026-12-24. Tickets that
depend on one say so.

| # | Decision | Recommendation | Blocks |
|---|---|---|---|
| D1 | How do you indent, outdent and move a block on a phone? | **Decided 2026-12-24: yes.** An **editing bar docked above the keyboard**, shown only on a coarse pointer while a block is being edited. Buttons: outdent, indent, undo, redo, `[[`, `/`, hide keyboard. Reason: there is no Tab key. | M2-1, M2-2 |
| D2 | How do you reorder blocks by touch? | **Decided 2026-12-24: keep the existing drag.** The owner confirmed on their phone, in Firefox for Android, that long-press-and-drag on a bullet moves a block. No move buttons and no drag rewrite. | M2-2 |
| D3 | How do you open a block's menu by touch? | **Decided 2026-12-24: tap the bullet**, which already works. Make the bullet's tap area 44px. No long-press: on the bullet it starts a drag (D2), and on text it belongs to the system's text selection. | M2-3 |
| D4 | Multi-block selection on touch? | **Decided 2026-12-24: not in this plan.** Shift-click and drag-select have no touch equivalent that does not fight scrolling. Revisit after the editing bar ships. | none |
| D5 | Top toolbar or a bottom navigation bar on phones? | **Decided 2026-12-24: a fixed bottom bar** when no block is being edited, with Today, Search, Notifications and Menu. It is replaced by the editing bar (D1) while typing, as Obsidian does. The top keeps the page title and page actions. It does not float or hide on scroll. This is the second phone-only control in the plan. Reason: the drawer and search are otherwise a reach to the top of the screen. | M3-1 |
| D6 | Date picker on a coarse pointer: the current calendar popover or the system's native date picker? | **Decided 2026-12-24: native** (`<input type="date">`) on a coarse pointer; desktop keeps the calendar popover. It is built for thumbs and needs no layout work. | M2-5 |
| D7 | Query table at phone width: sideways scroll with the title column pinned, or one card per row? | **Decided 2026-12-24: pinned title column with sideways scroll.** Three rules: a shadow at the pinned column's edge whenever columns are hidden to the right; the title column is capped at half the screen width and wraps to two lines; the layout never switches automatically (the list layout is the card view, and the user picks it). | M2-6 |
| D8 | Make Athens installable to the home screen? | **Decided 2026-12-24: yes, manifest only.** No offline mode: the client always needs its server. | M4-1 |
| D9 | Do the new controls get a visual design step first? | **Decided 2026-12-24: yes, one short Pencil pass covering both the editing bar and the bottom navigation bar**, since they share the bottom edge and swap. The owner reviews the mockups before either is built (ticket M2-0). If Pencil is not signed in, the fallback is Ladle stories. | M2-0 |

## 4. Tickets

### Rules for whoever executes a ticket

- Do one ticket per session. Read `CLAUDE.md`, `AGENTS.md`,
  `doc/adr/0028-mobile-responsive-web.md` and section 2 of this file first.
- Build with `npm run client:dev-build`. Lint with `npm run lint`.
- Every ticket's exit criteria include, unless it says otherwise:
  `npm run client:test`, `npm run client:e2e`, and
  `npm run client:e2e:mobile` for the specs the ticket touches.
- A test that fails once is rerun alone before it is called flaky. This
  machine is under memory pressure; `scripts/preflight-check.sh` reports it.
- **Stop and report instead of weakening a check.** Do not add allowlist
  entries, skip a test, add a sleep, or loosen an assertion to get to
  green. If an exit criterion cannot be met, say which and why.
- Do not touch `docker-compose.yml` or Fluree. Do not deploy.
- Commit once per ticket, with the ticket ID in the message, in lower
  case (`m0-1`): the commitlint hook rejects a capitalised subject.
- `yarn` is not on PATH under the current Node. The npm scripts and
  Playwright's `webServer` call it, so put a working `yarn` on PATH for
  the session (a symlink in a scratch directory is enough). Do not change
  system configuration.
- Real-device behaviour cannot be proven in Playwright. Where a ticket
  lists a device check, leave it unticked in section 5 for the owner.

Sizes: S is under half a day, M is about a day, L is several days.

### M0. Guardrails

Build the checks first so every later ticket is developed against them.

#### M0-1. Mobile invariants spec and a measured baseline (M)

- **Goal:** turn section 1's grep findings into measured facts and a test
  that keeps them from getting worse.
- **Do:**
  - Add `test/e2e/mobile-invariants.spec.ts`. For each route in a list
    (daily notes, a page with nested blocks, a typed block, a query in
    each layout, All Pages, graph, settings, an open left drawer, an open
    right drawer, search, the block menu, the slash menu), assert P4, P5
    and P9.
  - Record current violations in `test/mobile/invariants-allowlist.json`,
    keyed by route and a stable selector. The spec fails on a violation
    not in the file, and also fails on an entry that no longer violates,
    so the file can only shrink.
  - Write the counts per route into section 6 of this file.
- **Exit criteria:**
  - The spec passes on the Android projects.
  - Deleting any one allowlist entry makes it fail, shown in the report.
  - Section 6 has real numbers.
- **Out of scope:** fixing any violation.

#### M0-2. Signal and hover checks (S)

- **Goal:** P2 and P6 are enforced by a script.
- **Do:**
  - Add `scripts/check-input-signals.sh`. It greps `src/js` and `src/cljs`
    for viewport signals (`useBreakpointValue`, `viewport/narrow?`,
    `useMediaQuery`), pointer signals (`usePointerCoarse`,
    `pointer: coarse`, `pointer/coarse?`) and hover sites (`_hover`,
    `_groupHover`, `onMouseEnter`, `onMouseOver`, `:hover`).
  - Create `test/mobile/signal-allowlist.txt` and
    `test/mobile/hover-inventory.md` from the current results. For each
    hover site, record what it reveals: styling only, an action, or
    information. For actions and information, record the tap equivalent
    or "none".
  - Call the script from `npm run lint`.
- **Exit criteria:**
  - The script exits 0 on the current tree and non-zero when a new,
    unlisted use is added (show both runs).
  - Every hover site has a row. The "none" rows are listed in the report;
    they are the input to M3-3.

#### M0-3. Desktop and phone visual baselines (S)

- **Goal:** P1 has a visual check, and phone layouts have one too.
- **Do:** extend `test/visual/visual.spec.ts` and
  `playwright.visual.config.ts` so the same surfaces as M0-1 are captured
  at 1440×900 and 390×844, in light and dark.
- **Exit criteria:** `npm run client:visual` passes twice in a row with
  the committed snapshots.
- **Done (m0-3, `70de341f`).** What was built differs from the text above:
  - The new surfaces live in `test/visual/surfaces.spec.ts` with their own
    backend (port 3002) and fixed fixtures. Projects are `desktop`
    (1440×900) and `phone` (Pixel 7 at 412×915). 56 images, 2.4 MB.
  - New surfaces allow zero differing pixels. The 8 older images in
    `visual.spec.ts` still allow 2%, and a page-title line-height change
    passed them unnoticed during grading; M0-5 tightens or retires them.
  - Hidden from every shot: presence avatars and colours, the version
    link, and the graph canvas. All Pages masks its date columns.
  - Images were made on one machine. A Chromium upgrade may need them
    regenerated; review the diffs when that happens.
  - Several phone images record layouts that are broken today (right
    drawer, query config and table). The tickets that fix them must
    regenerate those images and say so in their report.

#### M0-4. Green mobile baseline (M)

- **Goal:** `npm run client:e2e:mobile` exits 0, so a later failure means
  something.
- **Do:** run the full mobile suite. Sort each failure into a wrong test
  assumption (fix the test), an app bug (fix it if it is under an hour,
  otherwise add a ticket to this file), or a genuine emulation limit
  (assert the touch path instead of a synthesized key). First change
  `playwright.mobile.config.ts` to Android only: keep `mobile-chrome`
  (Pixel 7), remove `mobile-safari` and `tablet-safari`, add an
  Android tablet profile (for example `Galaxy Tab S4`) so the
  wide-but-touch case stays covered, and add a `firefox-touch` project
  (Firefox, 412×915, `hasTouch: true`, no `isMobile`). Confirm in that
  project that `(pointer: coarse)` matches; if it does not, say so in the
  report, because the touch-only code paths would then go untested in
  Firefox. Each project added here gets its own baseline in the invariants
  allowlist, generated once in this ticket; that is the one permitted
  exception to P13. Then start with the known failures:
  `left-sidebar.spec.ts`, `shortcut-dnd.spec.ts`, and `undo-input.spec.ts`
  leaving a fixed-title page behind for its retries. Also investigate two
  things M0-1 saw on `mobile-chrome`: failures in `a11y` (3), `comments`
  (2) and `left-sidebar` (1); and a typed block's title being lost once
  when typed straight after its slash command (`createTypedBlock`), which
  may be an app race rather than a test problem. Three more seen in m0-3,
  to reproduce and either fix or ticket: on a phone, "Show right sidebar"
  sometimes opens an empty drawer although the sidebar has an item; the
  first boot of an empty backend creates today's note with one or two
  empty blocks; and the search dialog's backdrop once stayed up after
  closing and swallowed clicks. The mobile e2e server still uses the
  shared `/srv/athens` SecureStore and DataScript directory; give it an
  empty one per run, as `playwright.visual.config.ts` now does.
- **Exit criteria:**
  - The full mobile suite passes twice in a row.
  - No test is skipped without a comment naming a ticket in this file.
  - The full desktop suite still passes.

- **Done (m0-4).** Notes:
  - Projects are `mobile-chrome`, `android-tablet` (Galaxy Tab S4
    landscape, 1138×712; portrait is below the `md` breakpoint) and
    `firefox-touch`, which reports `(pointer: coarse)` and `(hover: none)`
    with no browser preference.
  - App bugs fixed: see the m0-4 commit message.
  - One skip: the query Backspace test on touch (M2-7). New tickets: M2-7
    to M2-9 and M3-5 to M3-8.
  - Four phone visual snapshots changed (both left drawers, dark right
    drawer, dark search): the drawer backdrop now dims the toolbar icons and
    block text that used to paint above it.

#### M0-5. Retire the stale roadmap (S)

- **Do:** replace the body of `MOBILE_READINESS_ROADMAP.md` with a short
  note pointing here, keeping its four "pass" write-ups as history. Update
  the references in `CLAUDE.md`, `AGENTS.md` and the design-loop skill's
  checklist. Add P4 to P9 to `references/review-checklist.md`.
- **Exit criteria:** no doc describes Task or Board code as current
  (`grep -rn "types/tasks\|types/board" *.md doc docs .claude` returns
  only history sections).
- **Also (from m0-3):** `test/visual/visual.spec.ts` duplicates surfaces
  now covered by `surfaces.spec.ts` and compares at a 2% tolerance. Delete
  the tests whose surface the new spec covers, move what remains (welcome
  page, graph control panel) to zero differing pixels, and replace its
  `waitForTimeout` calls with waits on state. `npm run client:visual`
  must pass three times in a row afterwards.
- **Done (m0-5, `5406f6c9`).** Every visual test now allows zero
  differing pixels (set once in `playwright.visual.config.ts`). The old
  spec keeps three tests: welcome page light and dark, graph control
  panel. The welcome images include the seeded "My tasks" pinned query,
  so a change to seeded content changes them. The unused
  `playwright.tasks.config.ts` and its npm script were removed after
  grading. Three source comments and ADR 0028 still cite the retired
  roadmap; the link lands on its retirement note.

#### M0-6. Repair the invariants spec (S) — from the 2026-12-25 code review

- **P4 is blind to the page's own sideways scroll.** The spec compares only
  `document.documentElement.scrollWidth` with `clientWidth`, but
  `#main-layout` and `.main-content` set `overflowY: auto`, so wide
  content scrolls inside them and the document never grows. The recorded
  "P4: 0" in section 6 is therefore unproven. Check `#main-layout`,
  `.main-content`, each inspected scope, and every descendant that is
  scrollable sideways without being meant to be (a query table's own
  scroller is allowed by D7 and must be named as such). Regenerating the
  P4 baseline once is permitted here, because the old check could not
  see these; every new entry is listed in the report and assigned to the
  ticket that fixes it.
- **Fixture detection is fragile.** `createFixtures` takes "the type page
  shows `.type-schema`" as proof that every fixture exists, read with a
  no-wait `isVisible()`. A run that dies halfway leaves a backend where
  every later attempt skips creation and fails; a late render re-creates
  fixtures on top of existing ones. Check the last fixture created, with
  a waiting assertion, as `surfaces.spec.ts` does with its "Seed
  complete" page.
- **Exit criteria:** a throwaway wide element inside `.main-content`
  makes P4 fail on all three projects (shown, then removed); killing the
  fixture run halfway and rerunning recovers; the full mobile suite
  passes.

### M1. Foundations

#### M1-1. Viewport and safe areas (S)

- **Do:** add `viewport-fit=cover` to the viewport meta in
  `resources/public/index.html`. Pad the toolbar, both drawers and any
  bottom-anchored element with `env(safe-area-inset-*)`. Add a
  `theme-color` meta for light and dark.
- **Exit criteria:**
  - A test sets non-zero safe-area insets and asserts the toolbar's
    controls and the drawers' last rows are inside the safe rectangle.
  - Desktop snapshots unchanged.
- **Device check:** notch and home-indicator clearance in both
  orientations.
- **Done (m1-1, `a5109c29`).** Notes for later tickets:
  - The insets are read once into `--safe-area-inset-{top,right,bottom,left}`
    on `:root` (`theme.js`). Use these, never `env()` directly; the test
    `safe-area.spec.ts` overrides them.
  - `theme-color` follows the in-app theme. Firefox for Android does not
    support the tag at all, so it does nothing in the owner's browser.
  - **Device check, Firefox first:** Firefox 150 and later can report a
    bottom inset although the page already ends above the system
    navigation bar (bugzilla 2057232, open). Look for a blank strip under
    the page end and the drawers. If there is one, M3-1 must not add the
    bottom inset on top of it.
  - Before M2-1 and M3-1 place a bottom bar, read Chrome's edge-to-edge
    guide (developer.chrome.com/docs/css-ui/edge-to-edge) on positioning
    fixed bottom elements.
  - Also fixed: a sidebar docked open on desktop made the phone toolbar
    reserve 300px and push its controls off screen; a long page title in
    the phone toolbar now gives way, but is clipped without an ellipsis
    (M3-1 reworks that toolbar).
  - Not padded, left for M3-2: search, help and type dialogs, popovers,
    context and autocomplete menus, login and boot screens. Unchecked:
    the right sidebar resize handle with a right inset.

#### M1-2. Keyboard-aware viewport (M)

- **Goal:** P8.
- **Do:**
  - Add a `useVisualViewport` hook next to `usePointerCoarse.tsx` that
    writes `--keyboard-inset` on the root element.
  - When the inset changes while a block or input is focused, scroll it
    into the visible area.
  - Position the autocomplete, slash and inline-search menus
    (`Block/Autocomplete.tsx`) inside the visual viewport, flipping above
    the caret when there is no room below.
  - Check current browser support for `interactive-widget` in the
    viewport meta before using it; do not rely on memory.
- **Exit criteria:**
  - A unit test drives the hook with mocked `visualViewport` resize
    events.
  - An e2e test shrinks the viewport height with a block focused and a
    slash menu open, and asserts both stay fully visible.
  - Desktop unchanged.
- **Device check:** type at the bottom of a long page; open `/` and `[[`
  on the last block.

#### M1-3. Input attributes (S)

- **Goal:** P9.
- **Do:** set `enterkeyhint` by what Enter does: `search` for
  search fields, `done` for single-value editors, `enter` for the block
  textarea. Set `inputmode` on number and search fields. Set
  `autocapitalize` to sentences for blocks and off for search and
  property keys.
- **Exit criteria:** the P9 entries are gone from the invariants
  allowlist.

#### M1-4. Touch targets (M, may split by surface)

- **Goal:** P5.
- **Do:** clear the P5 allowlist entries. Extend the hit area with padding
  or `min-width`/`min-height` on the control itself under
  `(pointer: coarse)`; do not enlarge the visible glyph. Do not use a
  pseudo-element: the invariants spec measures the control's own box and
  would not see it. Order: toolbar and drawers, then block chrome (bullet,
  toggle, checkbox, property pills), then menus and dialogs.
- **Exit criteria:** no P5 entries remain. Desktop snapshots unchanged.
  Phone snapshots updated and described in the report.

### M2. The outliner on touch

#### M2-0. Design the two bottom bars (S) — D9

- **Goal:** one agreed design for the editing bar (D1) and the bottom
  navigation bar (D5) before either is built.
- **Do:**
  - Follow the `athens-ui-design-loop` skill. Create
    `designs/mobile-bars/mobile-bars.pen` and export review PNGs beside
    it. Check `node_modules/.bin/pen status` first; if it is not signed
    in, build the mockups as Ladle stories instead and say so.
  - Show both bars in page context at 412×915, light and dark: reading
    (navigation bar), editing with the keyboard up (editing bar), the
    swap between them, an unread notification count, and the pressed and
    disabled states of each button.
  - Use existing semantic tokens only.
- **Exit criteria:** the design source and exports are committed, and the
  owner has approved them. **This ticket ends by stopping for that
  approval.** M2-1 and M3-1 do not start without it.
- **Done and approved by the owner on 2026-12-25** (`c2a5a04b`, made in
  Pencil; source and exports in `designs/mobile-bars/`, measurements and
  tokens in its `README.md`). Approved with one change: indent and
  outdent get proper glyphs (text lines with a small arrow) in place of
  the plain left and right arrows. M2-1 draws them as new icons with a
  Ladle story, to be shown to the owner at grading.
- **Open questions from the design, settled by the grader from decisions
  already made** (the owner can overrule any of them):
  - Top toolbar below `md` keeps only the page title on scroll and the
    page actions menu (D5).
  - With notifications turned off on the instance the bar shows three
    items, not a disabled fourth.
  - Notifications open full screen below `md` (M3-2).
  - The left drawer and its backdrop cover the navigation bar.
  - A narrow window with a mouse keeps the navigation bar while typing:
    the navigation bar follows width, the editing bar follows pointer
    type (P2).

#### M2-1. Editing bar (L) — D1, after M2-0

- **Goal:** a block can be indented, outdented, undone and redone by
  touch. First rows of P7.
- **Do:**
  - Build to the design approved in M2-0.
  - Build a controlled TSX component with Ladle stories. Mount it only on
    a coarse pointer while a block is being edited, pinned above
    `--keyboard-inset` (M1-2).
  - Buttons dispatch the existing events (`:indent`, `:unindent`, undo,
    redo) and insert `[[` or `/` through the same path typing uses.
  - Buttons must not take focus from the textarea. Use the pattern
    already in `autocomplete_slash.cljs` (`onMouseDown` /
    `onPointerDown` with `preventDefault`).
- **Exit criteria:**
  - Mobile e2e: indent, outdent, undo and redo by tapping the bar; the
    textarea keeps focus and its caret position after each.
  - Desktop e2e: the bar is never in the DOM at a fine pointer.
  - Rows added to `test/mobile/action-parity.md`.
- **Depends on:** M1-2, M2-0.
- **Device check:** the bar sits flush on the keyboard in Firefox for Android, and survives hiding and showing the keyboard.

#### M2-2. Keep block drag working by touch (S)

- **Goal:** the long-press drag that already works on Android (D2) stays
  working and is easy to hit.
- **Do:** make sure M1-4's larger bullet hit area does not break drag
  start. Check the drop indicator is visible under a finger. Add the
  "move a block" row to `test/mobile/action-parity.md`, marked as a
  device check if a touch-driven HTML5 drag cannot be produced in
  Playwright; try real CDP touch events first, as the board fix did.
- **Exit criteria:** desktop drag e2e still passes. Either a mobile e2e
  drags a block by touch, or the report says why that is not possible and
  the device check stands in.
- **Depends on:** M1-4.
- **Device check:** drag a block above another, and into another as a
  child, in Firefox for Android.

#### M2-3. Block menu by touch (S) — D3

- **Do:** confirm tapping the bullet opens the block menu on the Android
  projects and that every item fits the screen and is 44px tall.
  Double-tap on the bullet zooms into the block on desktop; give that a
  menu item ("Open") if it is not reliably reachable by touch.
- **Exit criteria:** mobile e2e opens the menu by tap, runs one action,
  and zooms into a block. Parity rows added.

#### M2-4. Autocomplete by touch, and the `::` bug (M)

- **Do:**
  - Check every inline menu (`/`, `[[`, `((`, `#`, `;;`, `::`): tapping
    an item selects it without the textarea losing focus or a stale blur
    save overwriting the result. The slash menu was fixed this way in
    ADR-0008 work; apply the same fix where missing.
  - Find the root cause of fast `::` typing moving focus and dropping
    keystrokes, and fix it. It reproduces on desktop.
- **Exit criteria:**
  - One e2e per menu type selects an item by tap on the mobile projects.
  - A desktop e2e types `Key::value` with no delay 20 times and gets the
    right key and value every time.
  - The property test in `types.spec.ts` that sets its property through a
    graph event goes back to typing it.

#### M2-5. Typed blocks on a phone (M) — D6

- **Do:** the slot rail wraps under the title and never scrolls sideways.
  Each kind's editor is usable by thumb: choice, person and page pickers
  open inside the visual viewport; number gets a numeric keyboard; date
  follows D6. Creation by touch: the commit of one slot moves to the
  next, and a visible "Done" ends the flow.
- **Exit criteria:** mobile e2e creates a typed block with one property
  of each kind without any synthesized Tab key. Desktop types suite
  unchanged and passing.

#### M2-6. Query block on a phone (M) — D7

- **Seen in m0-3 at 412px:** the `athens/query/*` property rows under the
  query are clipped at the right edge, the table's third column and the
  board's second column start off-screen, and the table has no hint that
  more columns exist.
- **Seen in m0-4, not explained:** after tapping a blank on touch, its
  list is open but document focus is on `body`.
- **Seen in m0-4:** tapping a filled blank of the config sentence opens a
  list filtered by the current value, so the old value has to be erased
  before another option can be picked.
- **Do:** the config sentence stacks one field per line below `md`. Table
  follows D7, including its three rules. Board columns scroll sideways with scroll snapping. List
  layout needs no change beyond target sizes. Pinned queries in the left
  drawer: rows are 44px and tapping one closes the drawer and navigates.
- **Exit criteria:** mobile e2e builds a query with one condition, views
  it in all three layouts, pins it, and opens a result from the drawer.
  P4 holds on each layout. In the table at 390px with four property
  columns: the title stays in view while scrolling sideways, at least one
  property column is visible before scrolling, and the edge shadow shows
  only while columns are hidden.

#### M2-7. Delete a query block by touch (S)

- **Seen in m0-4:** on a coarse pointer the query block wires no keyboard
  driver, and the block menu has no delete item, so there is no way to
  delete a query block on a phone.
- **Exit criteria:** a mobile e2e deletes a query block by touch. The
  `test.skip` on the Backspace test in `queries.spec.ts` is replaced by it.

#### M2-8. Remaining touch drags (S)

- **Seen in m0-4:** `Layout/List.tsx` (right sidebar items) still uses
  only dnd-kit's `PointerSensor`, the setup that could not reorder
  shortcuts by touch. `DnD/DndContext.tsx` (board) pairs it with a
  `TouchSensor` that the pointer sensor can pre-empt. Neither is tested by
  touch. Playwright cannot send Firefox a touch drag, so Firefox needs the
  device check.
- **Exit criteria:** a Chromium touch drag reorders sidebar items, board
  columns and cards, and a swipe still scrolls.

#### M2-9. Editor autosave can overwrite newer text (S)

- **Seen in m0-4:** the outline editor's debounced autosave wrote stale
  text over a typed block's new title (fixed there). `zoomed-in-view-el`
  in `types/default/view.cljs` has the same debounce pattern and was not
  changed or tested.
- **Exit criteria:** a test that types in the zoomed-in editor, replaces
  it within two seconds, and finds the newest text kept.

### M3. Surfaces

#### M3-1. Bottom navigation bar (L) — decided in D5, after M2-0

- **Goal:** on a phone, the main destinations are within thumb reach.
- **Do:**
  - Build to the design approved in M2-0.
  - Build a controlled TSX component with Ladle stories: Today, Search,
    Notifications (with its unread count) and Menu (opens the left
    drawer). Each item is at least 44px and has a text label.
  - Show it below `md` only. This is a layout decision, so it is gated on
    viewport width (P2), not on pointer type.
  - It is fixed: it never floats and never hides on scroll. It is
    replaced by the editing bar while a block is being edited, and comes
    back when editing ends.
  - Pad it with the bottom safe-area inset (M1-1), and pad page content
    so the last block is not hidden behind it.
  - Remove from the top toolbar, below `md`, whatever the bar now covers.
    The top keeps the page title and page actions; anything left over
    goes in an overflow menu instead of being squeezed.
  - Search opens full screen below `md` with `enterkeyhint="search"`.
  - Browser back closes an open drawer or full-screen dialog before
    leaving the page.
- **Exit criteria:**
  - Mobile e2e: each bar item does its job; focusing a block swaps the
    bar for the editing bar, and leaving the block swaps it back; back
    closes a drawer.
  - At `md` and wider the bar is never in the DOM, and desktop snapshots
    are unchanged.
  - P4 and P5 hold with the bar present. Parity rows added for search
    and menu.
- **Depends on:** M1-1, M2-1.
- **Device check:** in Firefox for Android with the address bar at the
  bottom, the two bars stack without overlapping; in the installed
  home-screen app (M4-1) the bar sits on the bottom edge.

#### M3-2. Dialogs, popovers and composers (M)

- **Do:** below `md`, each of these uses the full screen or a bottom
  sheet, following `SettingsShell.tsx`'s pattern: help, confirmation, the
  "Make a type" prompt, emoji picker, notifications, comment threads. The
  comment composer stays above the keyboard (M1-2).
  The right sidebar drawer is first: at 412px it is about a third of the
  screen wide, so a page title wraps one letter per line and block text
  has no width (see `right-sidebar-*-phone` in the visual snapshots).
  Below `md` it takes the full width. The search dialog must not show its
  "shift + enter" hint on a coarse pointer.
- **Exit criteria:** one mobile e2e per surface opens it, completes its
  main action and closes it. P4 and P5 hold with each open (add them to
  the invariants route list).

#### M3-3. Hover-only sweep (M)

- **Do:** for every "none" row in `test/mobile/hover-inventory.md`, give
  the action or information a tap path. Default: under `(hover: none)`,
  show the control always, at reduced emphasis.
  Also resolve the `unverified` rows (graph node hover, time slider) by
  testing them on the touch project. Known limits of the check from
  m0-2, to cover by hand in this ticket: native `title` attributes and
  CSS `@media` rules are not tracked, and a second hover use in an
  already-listed file passes unnoticed. Fix the right sidebar button
  whose tooltip says "Open" while its `aria-label` says "Close".
- **Exit criteria:** no "none" or "unverified" rows remain, except
  drag-to-select (D4) and the mouse-only sidebar resize handle, which
  stay listed with that reason. Desktop snapshots unchanged.

#### M3-4. Graph view by touch (M, do last)

- **Do:** check what the graph library supports before writing gesture
  code. One-finger drag pans, pinch zooms, tap selects a node. Controls
  panel is 44px and does not cover the canvas at 390px.
- **Exit criteria:** an e2e using real touch events (CDP, as the board
  fix did) pans and zooms and asserts the transform changed.
- **Device check:** pinch feels right and does not zoom the page.

#### M3-5. Comment gutter is not reserved (S)

- **Seen in m0-4, on desktop too:** with comments on, `MainContent` should
  pad the page by the rail's 320px; the computed `padding-right` was 0px at
  1138px and 1280px, so block text can run under the rail. m0-4 only put
  the rail above the text so that its buttons can be clicked.
- **Exit criteria:** text and rail never overlap at 1100px and above.

#### M3-6. Dialog backdrops can stay up (S)

- **Seen in m0-4:** a closed search dialog's backdrop sometimes stayed and
  swallowed clicks (1 in 40 in Firefox). Cause: the fade-out ended before
  the presence machine (`@zag-js/presence` 1.41.2) listened for it. Fixed
  for search by dropping its exit animation; other dialogs share the
  library.
- **Exit criteria:** each other dialog is opened and closed 100 times in
  `firefox-touch` without a stuck backdrop, or is fixed.

#### M3-7. Reloading a newly created page shows 404 (S)

- **Seen in m0-4, not specific to mobile:** create a page, reload while on
  `#/page/<uid>`, and "404: Page not found" stays. The loaded graph has no
  entity with that uid (probably the server assigns its own).
- **Exit criteria:** the reload shows the page.

#### M3-8. Right sidebar items nest buttons inside a button (S)

- **Seen in m0-4, not specific to mobile:** the sortable wrapper of each
  right sidebar item has `role="button"` around the item's own buttons; axe
  reports `nested-interactive` and `button-name` when items are open. The
  a11y spec does not open an item, so nothing catches it.
- **Exit criteria:** axe passes with two items open.

### M4. Installable and fast

#### M4-1. Home-screen install (S) — D8

- **Do:** first confirm from current documentation how Firefox for
  Android treats an installed web app (whether it opens full screen from
  the manifest), and say so in the report. Then add a web app manifest, icons (including a maskable one) and
  the Apple touch icon. `display: standalone`. No service worker.
- **Exit criteria:** Chrome's installability check passes (Lighthouse
  from the CLI). A plain browser tab is unchanged.
- **Device check:** add to home screen from Firefox for Android; it opens
  without browser chrome and respects safe areas.

#### M4-2. Phone performance baseline (S, measurement only)

- **Do:** with 4× CPU throttling and a slow-4G profile on the Pixel 7
  project, measure time from navigation to the first editable block, and
  the delay from a keystroke to its paint in a page of 500 blocks. Record
  the numbers in section 6 and propose budgets.
- **Exit criteria:** numbers recorded, with the script that produced
  them committed. No optimisation in this ticket; follow-up tickets are
  written from the results.

### Order and dependencies

```
M0-1 ─┬─ M1-3, M1-4
M0-2 ─┼─ M3-3
M0-3 ─┤
M0-4 ─┘   (all of M0 before anything else)
M1-1
M2-0 (owner approval) ─┐
M1-2 ──────────────────┴─ M2-1
M1-4 ─── M2-2
M2-3, M2-4 (independent)
M2-5, M2-6 (after M1-2 and M1-4)
M3-1  (after M1-1 and M2-1)
M3-2, M3-3, M3-4 (after M1)
M4-*  (any time after M0)
```

Every decision is made. The only ticket that waits on the owner is M2-0's
approval of the mockups, which gates M2-1 and M3-1.

## 5. Device checklist (owner, on a real phone)

Playwright cannot show a real on-screen keyboard, a notch or a pinch.
These are checked by hand after the named ticket is deployed.

- [ ] M1-1: nothing under the notch or home indicator, portrait and
      landscape.
- [ ] M1-2: typing on the last block of a long page keeps the caret
      visible; `/` and `[[` menus are fully visible.
- [ ] M1-3: the keyboard's action key reads Search, Done or Enter as
      expected.
- [ ] M2-1: the editing bar sits on the keyboard; indent and outdent feel
      immediate.
- [ ] M2-2: drag a block above another, and into another as a child.
- [ ] M2-5: create a typed block with one hand.
- [ ] M3-1: the bottom bar and Firefox's own bottom address bar do not
      overlap; the bar swaps cleanly with the editing bar.
- [ ] M3-4: pinch zooms the graph, not the page.
- [ ] M4-1: home-screen app opens full screen.

## 6. Measurements

Filled in by M0-1 and M4-2.

### M0-1: invariant violations (2026-12-24)

Measured by `test/e2e/mobile-invariants.spec.ts` on the `mobile-chrome`
project (Pixel 7, 412px wide), all instance features on. A count is the
number of entries in `test/mobile/invariants-allowlist.json`, not of
elements: one entry covers every element of the same kind in that state (all
block bullets, all All Pages rows, all slash menu items). Drawers, dialogs
and menus are measured on their own; the page behind them is not repeated.

| Route or state | P4 | P5 | P9 |
|---|---:|---:|---:|
| daily notes | 0 | 10 | 1 |
| page with nested blocks | 0 | 11 | 1 |
| typed block | 0 | 10 | 1 |
| query, table layout | 0 | 16 | 5 |
| query, list layout | 0 | 16 | 5 |
| query, board layout | 0 | 18 | 5 |
| all pages | 0 | 7 | 0 |
| graph | 0 | 6 | 0 |
| settings (User settings tab) | 0 | 10 | 2 |
| left drawer open | 0 | 11 | 0 |
| right drawer open | 0 | 6 | 0 |
| search open | 0 | 1 | 1 |
| block menu open | 0 | 13 | 0 |
| slash menu open | 0 | 2 | 1 |
| **Total** | **0** | **137** | **22** |

P5 measures bounding boxes, so a hit area enlarged with a pseudo-element
(one option in M1-4) would not count; use padding or `min-width` and
`min-height`, or teach the spec to measure the pseudo-element first.

## Not in this plan

- Safari on iPhone and iPad.
- A native app or a second UI (ADR 0027, ADR 0028).
- Offline use.
- Multi-block selection by touch (D4).
- The desktop design decisions in `docs/UX_AUDIT_2026-10.md` phases 4
  and 5.
