# Mobile Readiness Roadmap (retired)

Retired 2026-12-24. Current mobile work is planned in
[`MOBILE_EXPERIENCE_PLAN.md`](MOBILE_EXPERIENCE_PLAN.md): principles and
their checks (section 2), decisions (section 3) and tickets (section 4).
Mobile means Android, in Firefox and Chrome. The two standing rules are
still `doc/adr/0028-mobile-responsive-web.md`.

## History: the four audit passes (August 2026)

Kept as written, as a record. They describe the code of that time, not the
current code: the Task and Board features they mention were removed by
ADR-0008 (user-defined types and one query block), the Safari device
profiles are no longer tested, and "not yet fixed" means not fixed then.
The per-surface table they refer to is in git history.

### First pass: the pilot mobile run (2026-08-23)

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

### Second pass: overflow audit (2026-08-23)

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

### Third pass: the whole e2e suite (2026-08-23)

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

### Fourth pass: board touch interactions (2026-08-24)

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
