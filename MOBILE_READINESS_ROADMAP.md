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

Athens is a self-hosted web client only (`doc/adr/0027-self-hosted-web-only.md`)
— every row below is about the one responsive web client getting good on
phone/tablet browsers, not a second UI or a native app.

## At a glance

| Surface | Current state | Done looks like | Effort |
|---|---|---|---|
| Madlibs tap-driver (Task creation/editing, Board config sentence) | Architecture ready, tap-driver not built (`stepper.cljs:117-121` names this seam explicitly) | `stepper/tap-driver` wired behind `(pointer: coarse)`; Board needs no driver at all (fields already always-mounted); Task's structured fields auto-advance on commit, free-text fields get an explicit Next/Back | Medium |
| Baseline layout/touch-target sweep (all surfaces) | Unverified | Every interactive control ≥44×44px on coarse pointer; no horizontal scroll/clipping at common mobile widths (360–430px); no hover-only affordance without a touch equivalent | Medium (breadth, not depth) |
| Block editor / textarea (`views/blocks/textarea_keydown.cljs`) | Unverified | Virtual keyboard doesn't obscure the active block; `enterkeyhint`/`inputmode` set appropriately; block-reference/autocomplete popovers stay reachable and dismissible by tap | Medium |
| Task madlibs fields (`types/tasks/`, `js/components/Madlibs/FieldSlot.tsx`) | Unverified beyond stepper architecture above | Structured fields (assignee, date, status) are tap-friendly Chakra controls already; free-text fields get `enterkeyhint`; whole flow usable one-handed | Low (once tap-driver lands) |
| Board config row (`types/board/view.cljs`) | Unverified | Always-mounted fields (no stepping) render as a stacked list under `md`, each ≥44px tall | Low |
| Query table / Kanban (`types/query/`, `types/board/kanban.cljs`) | Unverified | Table surface has a defined mobile fallback (stacked cards or horizontal-scroll-with-affordance, not silent overflow); Kanban columns are swipeable or stacked, not fixed-width overflow | Medium-High |
| Left sidebar (`views/left_sidebar/`) | **Confirmed broken** — renders full desktop width at phone viewports, pushing main-content interactive elements out of the visible viewport (13/13 `mobile-safari`/`mobile-chrome` failures in the pilot run trace to this) | Collapses to an overlay/drawer below `md` rather than permanently consuming width; tap targets on nav rows ≥44px | Medium |
| Right sidebar (`views/right_sidebar/`) | Unverified directly, but likely the same defect as Left sidebar by construction — not yet isolated by a dedicated test | Same drawer treatment as left sidebar; doesn't force two-sidebar layout on a phone-width viewport | Medium |
| Settings (`js/components/SettingsShell/SettingsShell.tsx`) | Partially done — already uses `useBreakpointValue` for full-screen-on-mobile dialog chrome | Confirm the *contents* of each settings tab (not just the dialog chrome) are usable at 375px — chrome fix doesn't guarantee inner-content fix | Low (chrome exists; verify contents) |
| Comments threads (`views/comments/`) | Unverified | Thread view usable full-screen or as a bottom sheet below `md`; reply composer doesn't get obscured by virtual keyboard | Medium |
| Notifications (`views/notifications/`) | Unverified | List renders as a stacked, tap-friendly list; any hover-revealed action has a tap equivalent | Low-Medium |
| Page / graph / zoom views (`views/pages/graph.cljs`) | Unverified | Pan/zoom works with touch gestures, not only wheel/drag-with-mouse; zoom controls are tap-sized | Medium-High (canvas/gesture work is usually the hardest category) |
| Top nav / app toolbar (`views/app_toolbar.cljs`) | Unverified | All controls reachable and ≥44px at phone width; overflow menu if needed rather than horizontal squeeze | Low-Medium |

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

**Phase 0 — Left sidebar drawer collapse (promoted ahead of the sequence
below by the pilot run's own finding).** The confirmed defect above
blocks nearly every other surface's own mobile verification, not just
the sidebar's — any e2e assertion against main-content interactive
elements at phone width will fail the same way until this lands,
regardless of that surface's own code being correct. Land the
`useBreakpointValue`-driven drawer collapse (same pattern as
`SettingsShell.tsx`) before broadening Phase 2's sweep past what the
pilot run already covers, or Phase 2/3's own mobile-device Playwright
passes will report false positives for surfaces that are actually fine.

**Phase 1 — Madlibs tap-driver (flagship, most shovel-ready).** Build
`stepper/tap-driver` per ADR 28's Rule 2 detail: Board needs no driver at
all; Task auto-advances structured fields directly from their own commit
callback, with an explicit small Next/Back reserved for free-text fields.
This is the one surface with real, already-documented architecture
waiting for exactly this — start here to prove the pattern before
generalizing it.

**Phase 2 — Baseline layout/touch-target sweep, all surfaces.** Not
per-surface polish yet — a single pass applying the acceptance criteria
above everywhere: 44×44 targets, no hover-only info, `enterkeyhint`/
`inputmode` on text inputs, no horizontal overflow at 360–430px. This is
what makes every later phase's "done" bar meaningful and catches the
cheapest, highest-volume issues before deeper per-surface work.

**Phase 3 — Per-surface structural work**, roughly ordered by expected
effort and how much shipped surface area it covers: block editor and Task
fields (both already touched by Phase 1's neighboring work) → left/right
sidebar drawer behavior → Settings content verification (chrome already
exists) → Comments/Notifications → Query table/Kanban → graph/zoom
(hardest, gesture-heavy, done last so lessons from earlier phases inform
it).

**Phase 4 — Standing enforcement.** The `review-checklist.md`/`SKILL.md`/
`CLAUDE.md`/`AGENTS.md` edits and `playwright.mobile.config.ts` land
alongside Phase 1, not at the end, so Phases 2–3 are developed against
the new gate rather than needing a retrofit pass. (These are already
landing as part of the same change that creates this roadmap — see the
`athens-ui-design-loop` skill and `AGENTS.md`'s Verification section.)
