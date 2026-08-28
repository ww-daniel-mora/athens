# Mobile Readiness Roadmap

## Context

This roadmap treats mobile/touch quality as a cross-cutting bar (per
`doc/adr/0028-mobile-responsive-web.md`) rather than a feature to
graduate — unlike `BETA_COMPLETION_ROADMAP.md`'s per-flag format, rows here
are **app surfaces**, since mobile-readiness cuts across every feature
flag's on/off state. Most rows below have no prior live investigation to
cite, so "current state" defaults to **Unverified** rather than asserting
a specific defect nobody has confirmed. Madlibs is the one exception on
two counts: it already has real, load-bearing architecture
(`src/cljs/athens/madlibs/stepper.cljs`) documented in its own source as
anticipating exactly this work (why it's Phase 1), and the very first run
of `playwright.mobile.config.ts` (below) already turned up a real,
confirmed defect blocking it, not a hypothetical one.

**First real finding (2026-08-23, `playwright.mobile.config.ts`'s pilot
run against `tasks.spec.ts`/`board.spec.ts`):** 28 of 90 tests failed,
cleanly split into two distinct, unrelated root causes — real signal,
not flakiness:

- **`mobile-safari` (iPhone 14) and `mobile-chrome` (Pixel 7) — 13
  failures each, `tablet-safari` (iPad, same specs) had none of this
  class.** Every failure is the same shape: `locator.click`/`toBeVisible`
  timing out with "element is not visible" against a real, resolved DOM
  node. A representative page snapshot
  (`test-results/board--board-creates-a-rea-.../error-context.md`) shows
  why: the **left sidebar renders at full width and does not collapse at
  phone viewport width** — "Assigned to Me," the board/task widgets, and
  "Shortcuts" all still take up their full desktop layout, pushing the
  main content's interactive elements (the block textarea, the task
  title slot) out of the visible viewport even though they're still
  correctly in the DOM. This directly confirms the Left sidebar row's
  predicted defect below — it's promoted from Unverified to **Confirmed**
  — and is the likely (not yet separately confirmed) cause of the same
  failure shape wherever Right sidebar content is also on screen.
- **`tablet-safari` — 2 failures, both keyboard-combo tests
  (`Ctrl+Enter`, and the Madlibs `Tab`/`Shift+Tab` traversal test), not
  visibility.** Root cause is different and narrower: Playwright's
  `hasTouch: true` emulation doesn't reliably dispatch `Tab`/`Ctrl+Enter`
  synthetic keydown events the way a plain desktop browser context does.
  This isn't primarily a test-infra nuisance to route around — it's
  concrete, reproducible evidence for the whole premise of Phase 1: a
  real touchscreen has no hardware Tab key to send in the first place.
  Once `stepper/tap-driver` exists, mobile e2e coverage for Madlibs
  should assert against *that* interaction path (tap Next/Back, or
  auto-advance-on-commit) instead of a synthesized Tab keypress no real
  mobile user could ever produce.

**Second audit pass (2026-08-23, later the same day).** After Phase 0
shipped, live phone testing found two more real, confirmed bugs the
first pass's "Unverified" status had missed simply by not having reached
those surfaces yet:

- **All Pages table (`AllPagesTable.tsx`)** — reported live as text
  overlapping unreadably. `columnWidthCss` hardcoded desktop column
  widths (`7rem` + `16rem` + `16rem` = `39rem`/624px fixed minimum for
  the Links/Modified/Created columns alone), with the Title column's own
  width computed as `calc(100% - 39rem)` — negative on any viewport
  narrower than 624px, collapsing and overflowing the whole table. Fixed
  by dropping Modified/Created below `md` entirely (Title flexes to fill
  the row) rather than squeezing four columns into a viewport that can't
  hold them.
- This prompted a systematic, proactive audit (rather than continuing to
  wait for the next live report) for the same hardcoded-desktop-width
  signature across the rest of the app — `calc(100% - Nrem)`/`calc(100vw
  - Nrem)`, fixed-`rem` multi-column layouts with no responsive override,
  `position: absolute`/`fixed` with hardcoded pixel offsets, literal
  `100vw`, and every consumer of the `--page-right-gutter-width`/
  `--page-left-gutter-width` CSS variables already implicated in the
  `.inline-presence` bug. Findings are folded into the per-surface table
  below rather than repeated here — short version: `board/view.cljs`'s
  `table-el` and `query/table.cljs`'s `QueryTableV2` shared the exact
  same shape as `AllPagesTable.tsx` (fixed now, see the Query table /
  Kanban row), and everything else audited (Settings tab contents,
  Comments, Notifications, `graph.cljs`'s floating controls panel) came
  back clean.

**Third pass — `playwright.mobile.config.ts` widened to the full e2e
suite (2026-08-23, same day), first-ever run: 138/162 passed.** Beyond
the already-catalogued categories (`Ctrl+Enter`/Tab `hasTouch` dispatch
limitations, `tasks.spec.ts:469`'s single-line assumption, the known
"Enter on an already-saved task" flake), this run's real value was
surfacing gaps the layout audit couldn't — genuinely new findings, not
yet fixed, recorded here rather than silently absorbed into a "done"
claim:

- **`left-sidebar.spec.ts` and `shortcut-dnd.spec.ts` (consistent across
  narrow profiles)** — both root-caused to real evidence, not
  speculation: `left-sidebar.spec.ts`'s hamburger-button click is blocked
  by an intercepting element on a fresh boot specifically (error-context
  shows a `chakra-stack`-wrapped div covering `[aria-label="Show
  navigation"]`) — boot's own onboarding flow dispatches
  `:left-sidebar/toggle` to auto-open the sidebar for first-time users
  (per the test's own header comment), and something in that onboarding
  path likely doesn't yet account for the drawer being closed-by-default
  on a narrow viewport. `shortcut-dnd.spec.ts` fails because it looks for
  shortcut buttons that only exist while the drawer is open, but
  `createPage`'s own implicit open-to-search now auto-closes on
  navigation (Phase 0's own, correct, already-shipped behavior) — the
  test's assumption that the sidebar stays open after being implicitly
  opened no longer holds on a narrow viewport. Both are pre-existing
  tests bumping into Phase 0's new (correct) drawer behavior, not new app
  bugs — but they need updating, not yet done.
- **`autocomplete_click.spec.ts` and `undo-input.spec.ts` — root-caused
  and fixed (2026-08-24), not a mobile/`hasTouch` limitation at all.**
  Both reproduced identically on plain desktop Chromium via
  `playwright.config.ts` — confirmed by running each spec against that
  config directly, before touching any code — so the earlier "likely the
  same `hasTouch` limitation" note above was wrong; these were real,
  always-broken bugs that a first-ever full-suite run simply surfaced for
  the first time, on every device. Two independent root causes, both
  traced to the same underlying regression:
  - `types/default/view.cljs`'s `outline-view-el` (the default block
    renderer) switched to an uncontrolled textarea (`:uncontrolled?
    true`, `:default-value` instead of `:value`) at some point, with a
    plain (non-reactive) `atom` mirroring the draft for save/autosave.
    `views/blocks/textarea_keydown.cljs`'s `auto-close-typed-pair!` (the
    `[[`/`((` auto-close-and-open-inline-search mechanism) and
    `handle-pair-char`'s wrap-selection branch never got updated for
    that: both still called bare `update-fn`, which only resets the
    plain atom and never touches the real DOM value on an uncontrolled
    textarea — so typing `[[` correctly detected the pair (confirmed via
    direct instrumentation: `pos`/`typed`/`close` all computed
    correctly) but the close-bracket splice was invisible, and the
    popover-open dispatch's own `double-pair-type` check then failed
    against a value that never actually got the first bracket closed.
    Fixed by writing `(set! (.-value target) new-value)` before
    `update-fn` in both functions — the same pattern this file's own
    `replace-range!` already established for every autocomplete-click
    completion path, just never applied here.
  - Separately, `undo`/`redo` were transacting correctly into DataScript
    (confirmed by logging the actual tx-data: the retraction/assertion
    datoms were exactly right) but the UI never repainted. Root cause:
    `outline-view-el`'s outer, genuinely-reactive `render-block`
    (subscribed to `get-reactive-block-document`) correctly recomputes
    and calls `update-fn` on an external graph change, but passes an
    unchanged `block` prop and a stable `state-hooks` map down to
    `editor/block-editor` — so Reagent's default argv-equality check
    skips re-invoking that child entirely, and it never re-reads the
    plain atom that just changed. Only visible for changes that land
    while a block *isn't* the one being actively typed into (undo/redo,
    or another user's concurrent edit) — ordinary local typing is
    unaffected since the textarea's own `on-change` drives the DOM
    directly. Fixed by folding the freshly-reactive string into the
    `block` map passed to `block-editor` (`(assoc block :block/string
    string)`), giving Reagent's diff a real signal exactly when the
    value actually changed, without turning the deliberately-plain
    `local-value` back into a ratom (which reintroduced the original
    character-loss bug this file's own comment describes).
  - A third, genuinely separate and narrower issue surfaced only after
    fixing the above: `undo-input.spec.ts` failed past the first undo on
    `mobile-safari`/`tablet-safari` specifically (not `mobile-chrome`).
    Root cause: `athens.util/get-os` detects "Mac" by substring-matching
    `navigator.appVersion`, and Apple's WebKit UA says "like Mac OS X" on
    iOS/iPadOS too, not just real macOS — so the app correctly-for-Apple-
    platforms expects Cmd (matching how a real iPad with a hardware
    keyboard behaves), but the test's `isMac` was `process.platform ===
    'darwin'` on the *host* machine, always sending Ctrl regardless of
    which browser engine was under test. Fixed in the test
    (`undo-input.spec.ts`) by keying the modifier off the `browserName`
    fixture instead — no app change needed, since the app's behavior is
    actually correct for real users on real Apple hardware.
- **`comments.spec.ts:70` (mobile-safari only) and
  `block-context-menu.spec.ts:65` (tablet-safari only)** — each failed on
  exactly one of three device profiles. Not investigated further this
  pass; could be device-specific or could be this machine's own
  documented memory-pressure flakiness under a long `workers: 1` run —
  undetermined.

None of this third pass's findings are fixed yet. They're recorded here,
honestly, as exactly what they are: real gaps a first-ever full mobile
test run was always going to surface, now that the run actually happened
instead of being deferred. Fixing them is separately scoped future work,
not silently folded into today's "done" rows above.

**Fourth pass — Board/kanban touch interactions, live-reported and fixed
(2026-08-24).** Reported directly from a real phone, not surfaced by
Playwright: "board interactions are broken on mobile — sliding cards
renders them wrong, tapping does nothing or blanks the page, can't drag
to change status, the open-in-sidebar icon does nothing." Four symptoms,
traced to two root causes plus two follow-on regressions the first fix
itself exposed:

- **`DndContext.tsx` registered `PointerSensor` with no
  `activationConstraint`.** `Sortable.tsx` spreads dnd-kit's own pointer
  listeners onto a card's entire root div (the card is its own drag
  handle), so on touch the sensor grabbed every gesture on first
  movement — a swipe meant to scroll the board became a stray card drag
  instead, and since browsers don't synthesize a `click` after a
  `touchmove`, taps (a card, the open-in-sidebar icon) stopped firing
  entirely. Fixed by adding a `TouchSensor` with the standard "hold
  still to drag, a quick swipe scrolls" `{delay: 250, tolerance: 5}`
  constraint, plus a small `{distance: 8}` constraint on `PointerSensor`
  so mouse dragging stays snappy — dnd-kit's own documented fix for this
  exact scroll-vs-drag-vs-tap ambiguity. Verified live with real CDP-
  level touch events (not mouse-drag standing in for touch): a swipe
  correctly scrolls the board (columns slide, cards stay put), a tap
  doesn't crash or blank the page, and a held-then-dragged card
  completes a real drop (dnd-kit's own accessibility announcement
  confirmed "was dropped over droppable area", not "cancelled").
- **The TouchSensor fix immediately regressed the open-in-sidebar
  icon a second time.** `card-shell.cljs`'s icon button only stopped
  propagation on `:onPointerDown`, guarding against `PointerSensor`
  alone — Pointer Events and legacy Touch Events are separate, parallel
  streams for the same physical touch, so stopping one's propagation
  does nothing to the other. `TouchSensor`'s own `touchstart` listener
  kept seeing every tap on the button as a potential drag start on the
  card underneath. Fixed by adding the matching `:onTouchStart` stop.
- **Separately, the door icon's own event
  (`:right-sidebar/open-item`) only ever set the persisted
  `:right-sidebar/open?` graph property, with no path to the ephemeral
  `mobileRightDrawerOpen` boolean Phase 0 introduced for narrow
  viewports** — so on a narrow viewport, opening a card in the sidebar
  appeared to do nothing. `useLayoutState.tsx` now watches
  `isRightSidebarPersistedOpen` (threaded through from `views.cljs`)
  and opens the ephemeral drawer whenever it flips true while narrow —
  fixes every caller of that event (block-ref context menus,
  notifications, router.cljs navigation), not just this one. That fix
  then exposed a fourth, subtler bug: the route-change effect closed
  *both* drawers unconditionally on every navigation, but the new
  watcher only fires on a false→true *transition* — once the persisted
  flag was already true, navigating away closed the drawer with nothing
  left to reopen it, permanently, for the rest of the session. Root-
  caused via live diagnostic logging (confirmed the watcher's own
  values at the moment of failure), not guessed. Fixed by scoping the
  route-change auto-close to the left drawer only — the right sidebar
  is a persistent reference panel, not a navigation affordance like the
  left one, matching how it already behaves on desktop (never
  auto-closes there either).
- **A fifth, unrelated bug found as a side effect of verifying the
  above**, not something the user reported: a task's title inside the
  right sidebar's embedded block-page view rendered as unreadable
  one-character-per-line text. Root cause: `Page.tsx`'s `PageHeader`
  hardcoded `px: 8`/`pt: 8` (32px each) instead of the `--page-padding`
  custom property `body`/`footer` already key off of, and
  `RightSidebar.tsx`'s `SidebarItem` deliberately sets
  `--page-padding: 0rem` for its own narrow embedded view — the header
  never participated, so two fixed 32px paddings against a container
  that can be well under 100px wide left almost nothing for the title.
  Fixed by switching to `var(--page-padding, 2rem)` (the `2rem`
  fallback exactly preserves the original look on a full page view,
  where `--page-padding` is never set). Verified across all 24 items
  live-open in the sidebar at the time (not just one sample), and
  confirmed zero change to the main/full-page header (`348px` title
  width on a `412px` page, matching pre-fix exactly).

This pass also confirms something the earlier "likely `hasTouch`
limitation" framing (see the `autocomplete_click.spec.ts`/
`undo-input.spec.ts` writeup above) should have already established as
a standing discipline: none of these four symptoms turned out to be
untestable/emulation-only — every one was a real, live-reproducible
bug with a concrete root cause, confirmed with direct evidence (real
CDP touch events, live diagnostic logging, computed-style measurements)
before being called fixed.

Athens is a self-hosted web client only (`doc/adr/0027-self-hosted-web-only.md`)
— every row below is about the one responsive web client getting good on
phone/tablet browsers, not a second UI or a native app.

**Second pass (2026-08-23, same day, after live phone testing found two
more real bugs the first pass's "Unverified" rows had optimistically
assumed were probably fine — see "Second audit pass" below).** The
original methodology marked most surfaces "Unverified" and deferred
investigation until a test happened to reach them. That undersold the
actual risk: this codebase had never once been tested at a narrow
viewport before today, so "Unverified" was quietly standing in for
"assume fine" rather than "assume broken until checked." Every row below
now reflects a real audit, not a placeholder — **Confirmed clean**
(checked, no defect of this kind found), **Found + Fixed** (this
session), or **Found + Deferred** (checked, real but lower-severity gap,
with the specific reason).

## At a glance

| Surface | Current state | Done looks like | Effort |
|---|---|---|---|
| Madlibs tap-driver (Task creation/editing, Board config sentence) | **Found + Fixed (partial)** — Board needs no driver (guarded off entirely via `:madlibs.pointer/coarse?`); Task's structured fields (assignee/priority/due-date) auto-advance on commit. Free-text fields (title/tags) still need the `NextBackNav`/`usePointerCoarse` fallback wired in (component exists, not connected) | `stepper/tap-driver` wired behind `(pointer: coarse)`; Task's free-text fields get an explicit Next/Back | Low (remaining piece is small) |
| Baseline layout/touch-target sweep (all surfaces) | **Audited** — two full grep passes across `src/js/` and `src/cljs/` for the hardcoded-desktop-width signature (fixed `rem`/`px`/`vw`, `calc(100% - Nrem)`, absolute-position offsets); results folded into the rows below. Touch-target sizing (44×44) itself not separately re-measured per control | Every interactive control ≥44×44px on coarse pointer; no horizontal scroll/clipping at common mobile widths (360–430px); no hover-only affordance without a touch equivalent | Done for overflow/collapse; touch-target audit still open |
| Block editor / textarea (`views/blocks/textarea_keydown.cljs`) | Unverified — not reached by either audit pass (both were layout/overflow-focused; virtual-keyboard-obscures-content and `enterkeyhint` are input-behavior concerns, a different check) | Virtual keyboard doesn't obscure the active block; `enterkeyhint`/`inputmode` set appropriately; block-reference/autocomplete popovers stay reachable and dismissible by tap | Medium |
| Task madlibs fields (`types/tasks/`, `js/components/Madlibs/FieldSlot.tsx`) | Found + Fixed (partial) — see Madlibs tap-driver row, same underlying work | Structured fields (assignee, date, status) are tap-friendly Chakra controls already; free-text fields get `enterkeyhint`; whole flow usable one-handed | Low (once tap-driver lands) |
| Board config row (`types/board/view.cljs`) | Confirmed clean — `options-el`'s `Sentence`/`FieldSlot` layout already wraps (`flexWrap`), no fixed-column overflow risk found | Always-mounted fields (no stepping) render as a stacked list under `md`, each ≥44px tall | Done |
| Query table / Kanban (`types/query/table.cljs`, `types/board/view.cljs`, `types/board/kanban.cljs`, `types/card_shell.cljs`, `js/components/DnD/DndContext.tsx`) | **Found + Fixed** — layout: `table-el`/`QueryTableV2` both hardcoded desktop column widths (20em title + up to four 9-16em property columns, 39-56em/624-896px fixed minimum) that, while already wrapped in `overflowX: auto` (never a hard collapse), left almost nothing visible before scrolling was required; narrower minimums below `md` via `:viewport/narrow?`. Raw `((block-ref))`/`[[page-ref]]` property values (status, assignee) also showed literal unresolved syntax instead of the referenced content in both the table and kanban column headings/cards - now resolved via `parse-and-render`/`board-shared/resolve-property-label`. Touch interaction (see "Fourth pass" above): `PointerSensor` had no activation threshold, so any touch-and-move on a card was grabbed as a drag before the browser could scroll or register a tap - swipe-to-scroll, tap-without-crashing, and drag-to-reorder are all now fixed and verified live with real touch events, not mouse-drag standing in for it | Table surface has a defined mobile fallback (stacked cards or horizontal-scroll-with-affordance, not silent overflow); Kanban columns are swipeable or stacked, not fixed-width overflow; a swipe scrolls, a tap doesn't crash, a held-drag reorders | Done |
| Left sidebar (`views/left_sidebar/`) | **Found + Fixed** — confirmed live on a real phone (squeezed main content into a one-character-per-line column). `useLayoutState.tsx`/`MainSidebar.tsx`/`AppToolbar.tsx`: viewport-driven ephemeral drawer state, closes on navigation | Collapses to an overlay/drawer below `md` rather than permanently consuming width; tap targets on nav rows ≥44px | Done |
| Right sidebar (`views/right_sidebar/`, `js/components/Page/Page.tsx`) | **Found + Fixed** — drawer treatment landed simultaneously with left sidebar (`RightSidebar.tsx`/`MainContent.tsx`); later found (Fourth pass) that navigation permanently closed the right drawer even though it's meant to persist as a reference panel (fixed by scoping the nav-closes-drawer effect to the left drawer only, matching desktop's own never-auto-closes behavior), and that any embedded block-page view inside it (a card opened via "open in sidebar", a block-ref context menu target) rendered its title as unreadable one-character-per-line text because `PageHeader`'s hardcoded padding didn't respect the sidebar's own narrower `--page-padding` override - fixed, verified across all 24 items open in the sidebar at the time, zero regression on the full-page header | Same drawer treatment as left sidebar; doesn't force two-sidebar layout on a phone-width viewport; stays open across navigation like desktop; any embedded content inside it is actually readable | Done |
| Settings (`js/components/SettingsShell/SettingsShell.tsx`, `views/pages/settings.cljs`) | **Confirmed clean** — dialog chrome already correct (`useBreakpointValue`); tab contents audited, some individual controls have fixed widths (`12rem`/`16rem`/`8rem` inputs/selects) but nothing overflows or hides content, just doesn't stretch to fill available width | Confirm the *contents* of each settings tab (not just the dialog chrome) are usable at 375px — chrome fix doesn't guarantee inner-content fix | Done (cosmetic fixed-width inputs could be revisited later, not urgent) |
| Comments threads (`views/comments/`) | **Confirmed clean** — audited, only a thin decorative divider and small absolute-positioned elements anchored to their own container edges, no fixed-width overflow risk | Thread view usable full-screen or as a bottom sheet below `md`; reply composer doesn't get obscured by virtual keyboard | Done for layout; virtual-keyboard-obscures-composer not separately checked |
| Notifications (`views/notifications/`) | **Confirmed clean** — audited, only a small fixed-offset count badge on the bell icon (`-3px`/`-1px`, anchored to a small icon, not page-relative), no overflow risk | List renders as a stacked, tap-friendly list; any hover-revealed action has a tap equivalent | Done |
| Page / graph / zoom views (`views/pages/graph.cljs`) | **Confirmed clean for static layout** — `graph-controls`' floating panel is a fixed `14em`/224px `position: absolute` overlay anchored to a corner, doesn't squeeze or overlap the canvas. Touch gesture support for pan/zoom itself (not a layout question) is a separate, unaudited concern | Pan/zoom works with touch gestures, not only wheel/drag-with-mouse; zoom controls are tap-sized | Done for layout; touch-gesture support still open (Medium-High, canvas/gesture work is usually the hardest category) |
| Top nav / app toolbar (`views/app_toolbar.cljs`) | Partially done — sidebar-toggle handlers already fixed this session; the rest of the toolbar (secondary icon overflow menu, `canShowFullSecondaryMenu` breakpoint) grepped clean but not live-tested at phone width | All controls reachable and ≥44px at phone width; overflow menu if needed rather than horizontal squeeze | Low |

## Acceptance criteria (the standing "mobile-ready" bar)

Applies to every row above and to any future UI change, per
`references/review-checklist.md`'s "Pointer and touch mode" section:

- Input-mode decisions (which interaction pattern, which affordance) are
  gated on `(pointer: coarse)`, never on viewport width. Viewport
  breakpoints (`useBreakpointValue`, `base`/`md`/`lg`) are for layout
  decisions only (does this row have room to stay wide) — see
  `SettingsShell.tsx` for the reference correct usage and
  `doc/adr/0028-mobile-responsive-web.md` for the rule.
- Every interactive control has a touch target of at least 44×44 CSS
  pixels (WCAG 2.5.5 Target Size, Level AAA — deliberately the stricter of
  the two WCAG target-size criteria, not the 24×24 AA minimum in 2.5.8;
  Apple's HIG uses the same 44×44 figure). Visual size can stay smaller if
  padding/hit-area extends to the full 44×44.
- No information or affordance is available on hover only. Every
  hover-revealed action (row actions, tooltips carrying real content) has
  a tap-reachable equivalent — a visible affordance, a long-press, or an
  always-visible control.
- Every free-text `<input>`/`<textarea>` sets `inputmode` and
  `enterkeyhint` appropriately for what submitting it actually does (e.g.
  `enterkeyhint="search"`, `enterkeyhint="done"`) — cheap, well-supported
  (Chrome 77+, iOS Safari 13.4+), no reason to skip it on new text inputs.
- `prefers-reduced-motion` is respected (`useReducedMotion()` per
  `FieldSlot.tsx`'s existing pattern) — doubly relevant on mobile where
  motion-sickness-triggering animation is more common.
- Any component doing programmatic `.focus()` defends against Zag-js's
  documented focus-timing ambiguity (chakra-ui/zag#2755) — see
  `athens.types.board.view/focus-config-step!`'s
  `(js/setTimeout #(...) 0)` for the pattern. Budget for this explicitly
  on any surface with virtual-keyboard-driven focus churn, don't
  rediscover it live.
- A real mobile-device Playwright pass (`playwright.mobile.config.ts`),
  not just a resized desktop browser window at 375px — device presets
  carry `hasTouch: true`/`isMobile: true` and touch-emulated `matchMedia`
  that a manually resized window does not.

## Phase sequencing

**Phase 0 — Left/right sidebar drawer collapse. Done.** The viewport-
driven ephemeral drawer state (`useLayoutState.tsx`/`MainSidebar.tsx`/
`RightSidebar.tsx`/`MainContent.tsx`/`AppToolbar.tsx`), closing on
navigation, confirmed live on a real phone.

**Phase 1 — Madlibs tap-driver. Mostly done.** Board needs no driver
(guarded off entirely). Task's structured fields auto-advance on commit.
Remaining: wire `NextBackNav`/`usePointerCoarse` (already built, not
connected) for the free-text title/tags fallback, and `task-el`'s
saved-row editing equivalent of the structured-field auto-advance.

**Phase 2 — Baseline layout/touch-target sweep, all surfaces. Audited.**
Two full grep passes for the hardcoded-desktop-width signature across
`src/js/` and `src/cljs/`, not a sample — see "Second audit pass" above
and the per-surface table. Found and fixed: `AllPagesTable.tsx`,
`board/view.cljs`'s `table-el`, `query/table.cljs`'s `QueryTableV2`.
Everything else audited came back clean or already-scrollable-not-broken.
Still open, not covered by this pass because it's a different kind of
check (input behavior/gesture support, not static layout): `enterkeyhint`/
`inputmode` coverage on the block editor, virtual-keyboard-obscures-
composer on Comments, touch-gesture pan/zoom on the graph view, and a
control-by-control 44×44 touch-target measurement.

**Phase 3 — Remaining per-surface work**, what's left after Phase 2's
audit: the block editor's `enterkeyhint`/virtual-keyboard behavior,
graph view's touch-gesture pan/zoom (hardest, gesture-heavy, do last),
and the Phase 1 leftovers above. Much shorter than originally scoped —
most surfaces the original sequencing worried about turned out clean.

**Phase 4 — Standing enforcement.** The `review-checklist.md`/`SKILL.md`/
`CLAUDE.md`/`AGENTS.md` edits and `playwright.mobile.config.ts` land
alongside Phase 1, not at the end, so Phases 2–3 are developed against
the new gate rather than needing a retrofit pass. (These are already
landing as part of the same change that creates this roadmap — see the
`athens-ui-design-loop` skill and `AGENTS.md`'s Verification section.)
