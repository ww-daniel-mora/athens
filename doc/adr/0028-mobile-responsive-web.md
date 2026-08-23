# 28. Mobile as responsive web, not a native track

Date: 2026-08-23

Builds on [27. Self-hosted web only](./0027-self-hosted-web-only.md); does not
reopen it.


## Status

Accepted


## Context

ADR 27 committed Athens to a single deployment shape: a self-hosted web
client, served by and always talking to its own backend, browser-based, no
Electron build. That decision settled *which platforms Athens ships to* —
it did not settle *how well the one client it ships works on a phone or
tablet browser*. That gap has stayed open long enough that individual UI
features have made ad hoc, inconsistent calls about it: some use
`useBreakpointValue` for responsive layout (`SettingsShell.tsx`), most have
never been evaluated on a touch device at all.

Two more specific gaps surfaced during design-loop work on the Madlibs
(Task/Board) surfaces this session:

1. There is no standing rule for *which* signal should drive an
   input-method-specific decision (do we need a touch-friendly control
   here) versus a *layout* decision (does this row have room to stay wide).
   Developers reach for viewport width for both, but viewport width is not
   a reliable signal for pointer/touch capability — a touch laptop at
   1440px and a narrow desktop browser window both exist, and neither
   matches the assumption "narrow means touch, wide means mouse."
2. Zag-js (the state-machine library underlying Chakra v3's
   Combobox/Dialog/Drawer, which Athens uses throughout) has a documented
   ambiguity in its focus machine between programmatic and real
   user-driven focus (chakra-ui/zag#2755) that already caused a real,
   hard-to-diagnose focus-stealing bug in
   `athens.types.board.view/focus-config-step!`, fixed with a
   `(js/setTimeout #(...) 0)` deferral. Mobile's virtual-keyboard-driven
   focus churn (keyboard show/hide moves focus and resizes the viewport)
   makes this class of bug *more* likely to recur on touch than on desktop,
   not less, and every future component doing programmatic focus needs to
   budget for it.


## Decision

Mobile support for Athens means making the existing responsive web client
work well in a mobile browser. There is no separate native-app track, no
second UI implementation, and no plan to reconsider that scope — this ADR
is additive to ADR 27, not a re-litigation of it.

Two standing architectural rules govern all future UI work, effective
immediately for new work and enforced via the phased roadmap in
`MOBILE_READINESS_ROADMAP.md`:

### Rule 1 — pointer-mode and layout are different axes; use different signals

- Use CSS `(pointer: coarse)` / JS `matchMedia('(pointer: coarse)').matches`
  for any *input-mode* decision: which interaction pattern to wire up (e.g.
  tap-driven affordances vs. keyboard Tab-interception), whether to show a
  hover-only affordance at all, touch target sizing.
- Use viewport-width breakpoints (Chakra's `useBreakpointValue` /
  `base`/`md`/`lg` tokens) only for *layout* decisions: does a row have
  room to stay wide, does a dialog go full-screen. `SettingsShell.tsx`'s
  `useBreakpointValue<'lg' | 'full'>({ base: 'full', md: 'lg' })` is the
  reference example of a *correct* viewport-driven decision (it picks a
  dialog chrome, not an interaction mode) and should be cited as the
  pattern to follow for other full-screen-on-mobile surfaces (Comments
  threads, Board's config editor) precisely because it swaps chrome around
  the *same* component tree rather than forking it.
- Do not use viewport width as a proxy for "is this a touch device." A
  narrow desktop window is not a touch device; a tablet in landscape can
  be wider than `md`.

### Rule 2 — prefer graceful degradation to a parallel mobile UI

Default posture for any surface that currently assumes a wide viewport or a
precise pointer: fall back to a flatter, always-visible, stacked layout
before building a second, mobile-specific interaction pattern. This mirrors
the closest analogous prior art (Notion, Coda, Linear, Height all fall back
to a flat tap-any-field list on mobile for rich inline property editing
rather than replicating a sequential/wizard desktop flow; Coda's own docs
explicitly punt advanced editing to desktop). Build a parallel touch-specific
interaction only when a surface has a concrete, documented reason the flat
fallback genuinely doesn't work — not as the default starting point.

The Madlibs stepper (`athens.madlibs.stepper`) is the reference
implementation of this rule already landing in the codebase incidentally:
its event API (`:madlibs.step/advance!`/`retreat!`/`finish!`/`cancel!`) is
already input-method-agnostic by construction, with `keyboard-driver`
explicitly documented as "the one input-method-specific piece of the whole
mechanism — the mobile seam" anticipating a future `stepper/tap-driver`.
Concretely:

- Board's config sentence already always-mounts every field (no stepping
  necessary) — on a coarse-pointer device it needs no new driver at all,
  just skipping `keyboard-driver`'s Tab-interception wiring.
- Task's madlibs fields should dispatch `:madlibs.step/advance!` directly
  from each field's own commit callback (assignee selection, date pick)
  for structured fields, with an explicit small Next/Back affordance
  reserved only for genuinely ambiguous free-text fields (title,
  tags-while-typing) — a field's own unambiguous completion is the advance
  trigger, matching Typeform's mechanism, not a mandatory button on every
  field.


## Consequences

- Mobile-readiness is a cross-cutting quality bar enforced through the
  review/acceptance process (`references/review-checklist.md`), not an 8th
  runtime instance-feature flag next to `:tasks`/`:queries`/etc.
  (`src/clj/athens/self_hosted/web/api_v1/schema.clj:137-154`, currently 7
  entries: `:tasks :queries :reactions :notifications :properties
  :cover-photo :comments`) — it is not something an admin opts an instance
  into, it is a bar every future UI change must already clear.
- Any component doing programmatic `.focus()` management must budget for
  Zag's ambiguous focus-timing behavior defensively (the `setTimeout`
  pattern `focus-config-step!` already uses is the documented workaround,
  not a one-off hack) — this becomes a standing gotcha referenced from the
  review checklist, not something each future author rediscovers
  independently.
- `MOBILE_READINESS_ROADMAP.md` is the phased execution plan against these
  two rules, organized by app surface. This ADR does not itself schedule
  work; it fixes the two decisions (which signal, which default posture)
  that would otherwise be re-litigated per surface.
- No change to ADR 27's scope: still one deployment shape, one origin, no
  Electron, no native app.
