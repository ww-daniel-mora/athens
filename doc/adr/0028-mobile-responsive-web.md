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

Two more specific gaps surfaced in the sentences of typed blocks and
queries (`athens.lib.stepper.core`):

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
   the query sentence's focus on its fields, fixed with a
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
immediately:

### Rule 1 — pointer-mode and layout are different axes; use different signals

- Use the pointer for any *input-mode* decision: `(pointer: coarse)` in CSS,
  `athens.screen/coarse-pointer?` in ClojureScript and `usePointerCoarse` in TSX.
  Such a decision is which interaction pattern to wire up (e.g.
  tap-driven affordances vs. keyboard Tab-interception), whether to show a
  hover-only affordance at all, touch target sizing.
- Use viewport-width breakpoints (Chakra's `useBreakpointValue` /
  `base`/`md`/`lg` tokens, or `athens.screen/narrow?`) only
  for *layout* decisions: does a row have room to stay wide, does a dialog fill the
  screen. For a dialog that does so below `md`, spread `fullScreenBelowMd` from
  `src/js/components/utils/fullScreenDialog.ts` on its content, as search, help
  and settings do. It stays one component tree with another frame.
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

The Madlibs stepper (`athens.lib.stepper.core`) is the reference
implementation of this rule already landing in the codebase incidentally:
its commands (`go-to!`, `next!` and `close!`) are
independent of how it is operated. `on-key` is its only part for a
keyboard; by touch, a field's own commit calls the same
commands, except on the last step: that finishes the block directly, which keeps
the keyboard.
Concretely:

- The sentence of a query already always-mounts every field (no stepping
  necessary) — on a coarse-pointer device it needs no new driver at all,
  just no `on-key`: Backspace, Enter and Escape stay with the field.
- In a typed block, committing a slot's value or pressing Enter goes on to the
  next slot, and "Done" finishes: a finger has no Tab. There are no Next and
  Back buttons.


### What a phone gets, and why

Rule 2 asks for a reason for each control or behaviour that only a phone has.

| What | When | Why |
|---|---|---|
| Editing bar: outdent, indent, undo, redo, `[[`, `/`, hide keyboard | coarse pointer, while a block is edited | an on-screen keyboard has no Tab, Ctrl or Escape |
| Microphone in the editing bar, when the server has a speech service | coarse pointer, while a block is edited | the toolbar has none below `md`, and is out of reach |
| Navigation bar: Today, Search, Dictate (when the server has a speech service), Notifications, and the button of the menu with the name of the graph. Icons only; their words show while a sheet is open and while one is held | below `md`, except while a block is edited with a coarse pointer | the top of a phone is out of a thumb's reach |
| Back closes what covers the page | below `md`, while a dialog, a sheet or the card of the pages kept open is open | back is how a phone closes things |
| A page opens to be read; a tap edits it | coarse pointer | a script cannot open the keyboard, and an open keyboard hides half the page |
| Search, help and settings fill the screen | below `md` | there is no room beside them |
| The menu and the notifications are a sheet on the navigation bar, which stays in use | below `md` | it opens where the finger is, and closes there |
| The pages kept open are a card over the upper half of the page | below `md` | the page under it stays in use, also for writing |
| A line at the top names the graph and the page once the title is scrolled away | below `md` | the title keeps the whole width, and the menu of the page stays in reach |
| The graph's controls are below the graph | below `md` | on top they would cover much of it |
| A swipe on a board comes to rest on a column | below `md` | one column fills the screen |
| A query sentence has one field per line, and a property's name a line of its own | below `md` | side by side they do not fit |
| Small dialogs are sheets at the bottom | below `md` | the same component, where a thumb reaches it |
| The system's date picker | coarse pointer | it is made for thumbs |
| A query table's title column is narrower, shows two lines, and has a shadow at its edge | below `md` | it leaves room for the columns that scroll beside it |
| In a typed block a committed value or Enter goes to the next slot, and "Done" finishes | coarse pointer | a finger has no Tab |
| In the graph a tap shows a page's name and links, and a second tap opens it | coarse pointer | a finger cannot hover |
| Holding a control, or tapping what is not one, shows its tooltip | coarse pointer | a finger cannot hover |
| "Close search" button | below `md` | search fills the screen, so there is no outside to tap |
| A long press on a bullet and a drag move the block | coarse pointer | a drag without the press scrolls |

These hold on a desktop as well:

- The list of all pages leaves out its date columns when the table is narrower
  than 52rem, as in a window of 1024px with the left menu open. The page
  titles would have no room beside them.
- A query block's menu has "Delete query" when no blocks are under it.
- The toolbar lets clicks through to the page wherever the page shows through it.
- A count of unread notifications above 99 shows as "99+".
- On the top block of a linked reference, Enter makes a block under it, and
  Backspace at its start does nothing. A block beside it would not be shown there.

Several blocks cannot be selected by touch: a drag over text scrolls or selects
text. `test/mobile/action-parity.md` lists the touch path of each keyboard
action.


## Consequences

- Mobile-readiness is a cross-cutting quality bar enforced through the
  review/acceptance process (`references/review-checklist.md`), not another
  runtime instance-feature flag (`instance-features` in
  `src/clj/athens/self_hosted/web/api_v1/schema.clj`) — it is not something an admin opts an instance
  into, it is a bar every future UI change must already clear.
- Enter, Backspace, Delete and Tab in a block, and going from slot to slot,
  render and focus inside the key's own handler, so that the next key is not
  lost. `athens.features.editor.core` has the moves between blocks, and `athens.lib.stepper.core`
  the moves between slots. Two things do not: arrow keys, which go through the event
  queue, and a combobox that takes focus back while it closes
  (chakra-ui/zag#2755), which the query sentence waits for.
- No change to ADR 27's scope: still one deployment shape, one origin, no
  Electron, no native app.
