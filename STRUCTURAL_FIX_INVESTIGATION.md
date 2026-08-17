# Structural graph-write and task-creation investigation

## Outcome

Task conversion is now one atomic semantic event with stable, preallocated
property identities. The slash-command boundary applies that optimistic event
synchronously before returning to the browser event loop, then mounts creation
with the final title UID. The user can type immediately; no keystroke can land
in the obsolete plain-block editor, and server promotion cannot replace the
editor with a different property node.

UI ownership advances when the local atomic transaction succeeds. Athens'
existing ordered optimistic event log owns transport retry and promotion; the
browser does not wait for a server echo before accepting the next input. No
task correctness path depends on a timeout, animation completion, or a test
delay.

## Invariants exposed by the implementation

1. A logical graph transition is represented by one atomic event whenever its
   operations do not depend on intermediate committed state.
2. Property UIDs are allocated before an input-mode transition and remain
   stable through optimistic apply, server promotion, and UI rendering.
3. The old editor cannot remain interactive after the command has selected a
   new input mode.
4. Local optimistic completion is the UI boundary. Durable remote promotion is
   transport state, not a second component-lifecycle coordinator.
5. One-time transitions reserve their operation/entity synchronously.
   Repeatable transitions serialize one active write and coalesce overlap to
   the latest requested state, so work neither interleaves nor disappears.
6. Dependent transactions are sequenced by completion signals; independent
   operations are never serialized merely because they occur near each other.
7. The focused DOM textarea owns its native key event. Its focus boundary
   synchronizes re-frame editing/navigation state; a lagging duplicate flag
   cannot veto browser input.
8. A text editor's draft is initialized before its first render and is never
   overwritten by a stale graph value while dirty.
9. Task title data lives only in `:task/title`; the parent task block remains
   blank. Blur, Enter, and debounced autosave converge on one idempotent write
   path.
10. Form-2 Reagent components retain internal subscriptions and atoms but read
    behavioral callbacks from the current render, never from the render that
    happened to mount them.
11. Native text input owns the live draft. Graph state is adopted only while
    that draft is clean, and programmatic completion updates the DOM draft and
    its state mirror in one explicit transition.
12. A structural key action consumes its native event and applies optimistic
    graph state plus the next editing owner before returning; Backspace cannot
    remain attached to a task title that it just removed.
13. A persisted DataScript snapshot is a disposable materialized view, not a
    second source of truth. Startup installs it only when its checkpoint exists
    in the authoritative Fluree log; a lineage mismatch invalidates the view
    and deterministically rebuilds and checkpoints it from that log.

## New graph-write primitives

- `:graph/update-in` accepts explicit local `:on-success` and `:on-failure`
  continuations.
- `:graph/transact` commits a caller-built operation collection as one semantic
  atomic event and supports success/failure continuations.
- `:graph/update-in-seq` chains genuinely dependent transactions.
- `athens.utils.in-flight/reserve!` and `release!` provide a shared per-entity
  reservation instead of one-off guard atoms.

Task conversion builds `:entity/type`, title, status, optional assignee, and
source-string cleanup as consequences of one `:task/convert` event. It uses
the same implementation for `/task`, `/todo`, and menu conversion.

Tag page creation remains a sequence because the task tag write is built from
the state produced by those page-creation writes. Rapid tag updates serialize
and retain the newest complete value. A Kanban move is one atomic
`:task/move-card` event because its assignee/status operations share one
snapshot; rapid moves likewise retain the newest destination. Cursor movement
after indent/unindent is tied to transaction success. The redundant paste-image
timer was removed.

## What the failed approaches taught us

- A 50 ms timeout only hid scheduler ordering and failed under load.
- `r/after-render` orders Reagent's current render queue, not a separate
  re-frame event that has not yet selected the next component.
- Serializing every task property as its own round trip widened the window in
  which unrelated writers could interleave.
- Waiting for server sync before mounting creation made the old block remain a
  valid input target; immediate typing was therefore lost before the new
  editor appeared.
- Starting with a temporary title UID and replacing it after conversion
  remounted controlled input state. Stable preallocation removes that state
  altogether.
- Initializing a draft ratom during render leaves a queued corrective render
  that can erase the first native input. Draft state is now initialized before
  first render.
- Capturing creation callbacks in the outer function of a form-2 editor kept
  Enter wired to “submit creation” after the same DOM row became a saved task.
  Current callbacks now come from the inner render.
- Saving a task title through both its property and the parent block violated
  the storage invariant and produced rollback/rollforward bursts. One
  idempotent property writer now owns blur, Enter, and autosave.
- The ordinary block editor still reset a controlled ratom from an older graph
  snapshot on every render. Under rapid input, `/todo` visibly regressed to
  `/o`, leaving the slash menu query and textarea value inconsistent; Enter
  could execute a different command. Native draft ownership removes that
  split-brain state for the command source as well as task titles.
- The first live deployment exposed an unrelated startup assumption: a
  DataScript checkpoint from an earlier event-log lineage was loaded before
  its cursor was validated. Increasing the health timeout would not help—the
  JVM had exited. Startup now validates first, clears only the incompatible
  derived snapshot, replays the durable log, and persists the rebuilt view;
  unexpected event-log failures remain fatal.

These were design defects, not flaky tests. The final regression coverage types
without coordination sleeps, submits, immediately edits/deletes, and rapidly
creates five distinct tasks.

## Verification record

Completed on 2026-08-16:

- CLJS unit suite: 177/177 passing, including creation state and the
  latest-wins in-flight serializer.
- Backend suite: 241 tests / 1,460 assertions passing; source clj-kondo lint
  clean (zero warnings/errors).
- Materialized-view recovery: 2 focused tests / 7 assertions verify that a
  missing cursor rebuilds and checkpoints from the authoritative log while an
  unrelated event-log error still aborts startup.
- Live deployment: `v2.1.0-beta.12` became healthy with zero restarts. Startup
  rejected the stale checkpoint, replayed all 29 durable events, persisted the
  rebuilt view, passed the graph health check, and opened the web server. The
  health endpoint returned `ok`, and a headless Chromium load rendered the
  provisioned instance's login UI.
- Fresh Shadow application rebuild: 4,097 files compiled; only the four
  documented third-party compiler warnings remained.
- Production Shadow release: successful. Agentation is absent from both the
  release `app.js` and manifest because it is a development preload rather
  than an application dependency.
- Ladle production build: successful, including the TaskSurface state matrix.
- Pencil source: `designs/tasks/tasks.pen` parses as valid JSON.
- Disposable in-memory backend: healthy; three production-bundle browser
  boots all rendered navigation with zero console errors.
- Playwright exercised `/task` and `/todo`, forward/backward field navigation,
  Enter, Escape, native Backspace deletion, rapid five-task creation,
  accessibility, reduced motion, tags portal behavior, and input padding.
  Normal interaction cases passed in Chromium, Firefox, and WebKit. The
  five-task stress case passed in Chromium and Firefox without coordination
  sleeps. On the exhausted-swap host, later Chromium/WebKit batch attempts
  occasionally stopped answering Playwright protocol calls for the entire
  90-second runner budget (including a zero-wait `locator.count()`); isolated
  reruns distinguished that host/browser stall from an application-state
  timeout.

## Follow-up visual polish

Live review on 2026-08-16 found that the status checkbox and task title did not
share a convincing alignment and that the persistent keyboard-hint sentence
added clutter. The shared task surface now aligns the compact 16px status glyph
to the title's first line—even when the title wraps—inside a 24px interaction
target. The adapter-specific second offset and the hint rendering path were
removed rather than restyled.

The creating and saved geometry invariant passes in Chromium, Firefox, and
WebKit; the target is at least 24×24 and the glyph center remains within 2px of
the computed first-line center. A focused visual baseline and a wrapped-title
Ladle story cover the appearance. Ladle and the production build pass, and the
production bundle booted cleanly in three isolated browser runs. The host-level
Playwright protocol stall documented above remains reproducible in unrelated
long/stress runs before an application event is dispatched; no timeout or retry
was added to application code or tests.
