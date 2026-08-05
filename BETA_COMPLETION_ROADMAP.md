# Beta Completion Roadmap

## Context

Athens' upstream development (github.com/athensresearch/athens) went dark on
**2022-12-12**, the last commit on `main` after tagging **v2.1.0-beta.5** on
2022-10-10. The project never reached `2.1.0` stable — `package.json` still
reads `2.1.0-beta.5` today, and this repo has stayed on that version through
the dependency modernization work.

Settings has always shipped a literal **"Experimental Feature Flags"** panel
(`src/cljs/athens/views/pages/settings.cljs`, `feature-flags-comp`), whose own
help text says: *"Optional experimental features that aren't ready for prime
time... we can't guarantee these will continue working or be supported in the
future."* Eight flags have sat there, off or opt-in, since before development
stopped: **Comments, Tasks, Queries, Reactions, Notifications, Properties,
Cover Photo, Time Controls.** None ever graduated.

This document is the result of a direct code investigation (three parallel
research passes across the whole `src/` tree, plus `git log`/`git show`
against `upstream/main` and its stale unmerged branches) into exactly how far
each of these — plus a few things the flags panel doesn't show (a REST API,
the context-menu system, Remote Backups) — actually got, with file:line
citations for every claim below. **React 18 is intentionally excluded**: it
was mid-flight when upstream went dark (merged → reverted → un-reverted, with
a same-week stabilization fix) but is fully superseded by this repo's own
React 18→19 modernization work (Phase F).

The goal is a working plan to either finish and un-flag each feature, or make
a deliberate, documented call to cut it.

## At a glance

| Feature | Status | Effort to graduate |
|---|---|---|
| **Reactions** | Functionally complete | Low — tests + a permission decision |
| **Cover Photo** | Functionally complete | Low — already works, just needs confidence |
| **Time Controls** | Functionally complete | Low — same |
| **Properties** | Mostly complete | Low — one mis-gated toggle to fix |
| **Context Menu system** | Effectively unified already | Low — one dead branch to wire or delete |
| **Comments** | Functional but blocked | Medium — mention list is hardcoded to 5 names |
| **Notifications** | Functional but fragile | Medium — real regression-causing bug found |
| **Tasks** | Substantial, real gaps | Medium-High — keyboard nav never finished |
| **Queries** | Real engine, narrow scope | High — no creation UI, single entity type, list view unbuilt |
| **REST API** | Fully built, unreachable | Medium — flip a flag, add docs/auth, or formally shelve |
| **Remote Backups** | Removed | Done — self-hosted has no paid tier, so the "coming soon" promise was deleted rather than built |

---

## Tier 1 — close to done

### Reactions
`src/cljs/athens/views/blocks/reactions.cljs`, `src/js/components/Block/Reactions.tsx`

The most complete of the eight. Toggle-add/remove per user, stored as graph
properties (`reactions.cljs:21-55`) through the same `:graph/update-in`
machinery every other edit uses — so it's real-time in multiplayer for free,
with correct cleanup of empty property nodes when the last reaction is
removed. 8 preset emojis plus a full emoji picker (`Reactions.tsx:69`), wired
into both blocks (`core.cljs:600-603`) and comments (`inline.cljs:185-188`).

*Historical note*: the `block-reactions` branch that looked like Reactions'
origin (upstream, June 2022, never merged) is actually unrelated — it's a
parallel "extensible editor" refactor that relocated reactions code, not the
feature's origin. The real feature has its own lineage that merged
successfully months earlier.

**To graduate**: add test coverage (currently zero), and decide on a
permission model — right now anyone with the flag on can react to anything.

### Cover Photo
`src/cljs/athens/views/pages/node_page.cljs:461,520,541-542`, `PageHeaderImage` in `src/js/components/Page/Page.tsx:147-170`

Fully working: an editable URL input persists to a real `":header/url"` graph
property, rendered with a real blurred-backdrop treatment. This is the
feature the unmerged upstream `page-header` branch (May 2022) was building —
that branch was never merged, but mainline **independently reimplemented the
same idea** afterward (different event, different component, but the same
persisted property key). Nothing here is missing; it reads as flagged for
polish/caution (no image upload, URL-paste only) rather than incompleteness.

**To graduate**: ship as-is, or add upload support if raw-URL-paste isn't
acceptable UX.

### Time Controls
`src/cljs/athens/time_controls.cljs`

A time-range slider and an edit-recency heatmap, computing real HSL colors
from block timestamps (`block-styles`, lines 83-104), wired into block
rendering (`views/blocks/core.cljs:531`). No stub code found anywhere.

**To graduate**: ship as-is.

### Properties
`src/cljs/athens/views/pages/node_page.cljs:554-559`, `src/js/components/Block/PropertyName.tsx`

Deeply wired into core rendering (not superficial) — `common-db.cljc:330,413,498`,
`views/blocks/core.cljs:451,552,736`, `textarea_keydown.cljs:878` all touch
property blocks. `PropertyName.tsx` is fully built (drag handling, click
navigation).

**To graduate**: fix one real bug — the page-header "edit properties" toggle
button is gated by `cover-photo-enabled?` instead of `properties-enabled?`
(`node_page.cljs:520`), so it's tied to the wrong flag.

### Context Menu system
`src/js/components/App/ContextMenuContext.tsx`

The beta.4 changelog's "context menus can combine" / "initial menu works"
work is done, not abandoned. One global provider (mounted once in
`views.cljs:54`), built on Chakra v3's `Menu.Root`/`Menu.Positioner`/`Menu.Content`,
used consistently by the main block context menu (`blocks/core.cljs:489-490,522-530,572-588`)
and every beta feature's own menus (Notifications, Taskbox, Comments,
KanbanBoard).

**To graduate**: one loose end — `AppToolbar/components/LocationIndicator.tsx:31-76`
has a dead branch (no caller passes it an `actions` prop, confirmed via
`AppToolbar.tsx:251-254`) already written against the *current* v3 API, just
never wired up. Either pass `actions` from a caller or delete the dead
branch; either way, its stale comment (claiming it's "v2's flat Menu API")
should go — the code under it is already v3.

---

## Tier 2 — functional, with real blockers

### Comments
`src/cljs/athens/views/comments/{core,inline}.cljs`, `src/js/components/Comments/Comments.tsx`

Threading, "follow-up" grouping (consecutive comments from the same author
within 30 min), edit/delete own comment, reactions-on-comments, and real
notification-on-comment integration (auto-creates a subscriber's user
page/inbox if needed, `notifications/core.cljs:105-129`) — all genuinely
built, not mocked.

**The actual blocker** — `core.cljs:223-224`:
```clojure
(def athens-users
  ["[[@Stuart]]" "[[@Alex]]" "[[@Jeff]]" "[[@Filipe]]" "[[@Sid]]"])
```
This is the original Athens dev team, hardcoded. `@mention` detection
(`get-all-mentions`, `core.cljs:226-233`) only matches these five literal
names — mentioning any real user of a real deployment does nothing: no
notification, no thread subscription. **This is the single biggest reason
Comments can't ship as a real feature today.**

Also found: no server-side authorization for edit/delete — `current-user-is-author?`
(`inline.cljs:65-72,92`) is a client-side-only check; nothing in
`src/clj/athens/self_hosted/` enforces it, so a crafted event could delete
someone else's comment. And `;; TODO Multiple threads` (`core.cljs:90-91`) —
only one thread per block is supported, by design-never-finished.

**To graduate**: (1) replace the hardcoded name list with a real lookup
against actual workspace users — this alone blocks shipping; (2) add
server-side authorization for edit/delete; (3) resolve or explicitly scope
out multi-thread support; (4) tests.

### Notifications
`src/cljs/athens/views/notifications/{core,actions,popover}.cljs`

Triggers: comments on a subscribed thread, `@mentions` (same 5-name
limitation as Comments, since it's the same detection code), and task
assignment (`:notification-for-assigned-task`, `events.cljs:857-877`).
Delivery isn't a dedicated channel — a notification is just a specially
tagged block synced through the normal graph-sync pipeline, which means it
works in multiplayer and does nothing in single-player (no other client to
sync to; worth an explicit decision either way). Mark-as-read/archive is real
and functional (`actions.cljs:38-53`).

**A real bug, and it's the changelog's own regression** — `popover.cljs:68-80,183,197,201`
rebuild a notification's displayed body/title by looking up the *live* block
by stored UID. If that block or thread was since deleted, the lookup returns
`nil`, which flows straight into `parse-and-render` with **no nil guard
anywhere in the call chain** (`parse_renderer.cljs:423-448` feeds it directly
into the instaparse grammar). This is exactly the failure shape behind
beta.5's own same-release fix, "notification contents should appear again"
(commit `419c140`) — the underlying gap was patched around, not closed.

Also found: `src/js/components/utils/useNotifications.tsx` is dead code —
never imported anywhere, and its `openItem` handler is a literal
`alert(...)` stub — sitting unused next to the real, working
`popover.cljs` implementation. There is no notification-preferences system
at all (no muting, no digest, nothing).

**To graduate**: (1) add a nil/blank guard before any string reaches
`parse-and-render` in the notification-rendering path — directly closes the
regression class; (2) decide and document single-player delivery behavior;
(3) delete the dead `useNotifications.tsx` or wire it in properly; (4) build
minimal notification preferences; (5) tests.

### Tasks
`src/cljs/athens/types/tasks/`, `src/js/components/Block/Taskbox.tsx`, `src/cljs/athens/views/left_sidebar/tasks.cljs`

The block-type protocol, status badge/menu (6 statuses), sidebar "Assigned to
Me" widget (real reactive DataScript queries, not sample data), "Convert to
Task" creation flow, and assignment notifications are all genuinely built and
working.

**What's missing is exactly what the changelog's own commit title admits**:
"Navigate tasks with keyboard part 1" — there was no part 2. Every
field-to-field keyboard handler is a literal no-op:
- `types/tasks/view/generic_textarea.cljs:58-66` — `;; TODO dispatch save and jump to next input` / `;; TODO implement focus on next input`, both just call the base update function and stop.
- `types/tasks/view.cljs:298-301` — same TODO, plus a stray `(println "TODO dispatch save and jump to next input")` left in.
- `types/tasks/view/inline_task_title.cljs:120-128` — a *more complete* version of this handling exists, but it's `#_`-commented out with a note referencing a Discord conversation ("Stuart's comment") that was apparently never resolved and re-enabled.

Other real gaps: the task popover hardcodes `show-description? false`,
`show-creator? false`, `show-created-date? false` (`view.cljs:125-130`) even
though the data for all three is already fetched — someone disabled the UI,
not the feature. `Taskbox.tsx`'s status list includes "Stalled"
(`Taskbox.tsx:73-78`) which doesn't exist in the canonical ClojureScript
status list (`shared.cljs:11-17`) — a real data-model mismatch. Two more
TODOs in the sidebar widget (`left_sidebar/tasks.cljs:50,140`) around
ref-click navigation and filtering.

**To graduate**: (1) implement real field-to-field keyboard navigation
(there's a half-finished version in commented-out code to start from); (2)
re-enable or formally cut the disabled description/creator/created-date
fields; (3) fix the Stalled status mismatch; (4) resolve the two sidebar
TODOs; (5) tests.

---

## Tier 3 — bigger calls to make

### Queries
`src/cljs/athens/types/query/{view,kanban,table}.cljs`, `src/js/components/Query/{Query,KanbanBoard,Table}.tsx`

The execution engine is real, not a demo: it runs genuine reactive DataScript
queries (`reactive/get-reactive-instances-of-key-value`), and the Kanban
board is a fully working drag-and-drop board (`@dnd-kit`) that writes status/
assignee changes straight back into the graph. This is not vaporware.

But its scope is much narrower than the Settings toggle implies, and it has
a hard usability gap:

- **There is no way to create a query block from the UI at all.** No
  command, no context-menu entry, nothing in `views/athena.cljs` (the
  command palette) or `views/blocks/core.cljs`. A `[[athens/query]]` block
  can only be created by hand-editing a block property — normal users can't
  discover this feature exists.
- It supports exactly **one entity type**, tasks. A second, comment-thread
  entity type is scoped in the schema comments and then commented out
  (`view.cljs:28`) — abandoned mid-build. Because of this, `DEFAULT-PROPS`
  still defaults a new query block to the now-nonexistent
  `"[[athens/comment-thread]]"` type (`view.cljs:55`), which would silently
  fall back to a broken/undefined state if a query block *could* be created.
- The `"list"` layout is a real, enumerated option
  (`LAYOUTS`, `view.cljs:36-37`) that renders `[:div "TODO"]`
  (`view.cljs:272`) — not built.
- A hidden-properties toggle is `#_`-commented dead code containing
  `(js/alert "not implemented")` (`view.cljs:120-123`).
- Kanban **column** editing (renaming/adding columns, as opposed to editing
  cards) was attempted and abandoned — three whole functions are
  commented out with the explicit note "the kanban board doesn't trigger a
  re-render because it isn't aware of property/values yet" (`kanban.cljs:267-307`).
- A literal `"TODO: Create title handler for queries"` string currently
  renders as a real heading in the live Kanban board UI (`kanban.cljs:204`).
- Table view's "+ New" button does nothing but `console.log` (`Table.tsx:75`).

**To graduate, in order of impact**: (1) add a real creation entry point —
without this, nothing else matters, since users can't reach the feature;
(2) fix `DEFAULT-PROPS`' broken default entity type; (3) explicitly decide
the scope — either build out more entity types to match what "Queries" as a
concept implies, or rename/reposition this as "Task Boards" and stop
implying general querying; (4) finish or remove the `"list"` layout option;
(5) remove the dead `AuthorFilter`/`ThisPageFilter` stub components in
`Query.tsx:86-92`; (6) fix the shipped TODO string in the Kanban heading;
(7) tests.

### REST API
`src/clj/athens/self_hosted/web/api.clj`

This is fully implemented, not a stub — real path-based read/write routes
(`POST /api/path/read`, `POST /api/path/write`) built on the same
event/graph-ops pipeline as normal client writes, so writes are validated
and broadcast to connected clients like any other edit. Auth is real HTTP
Basic auth, checked against the instance's shared password.

**It is simply unreachable in any shipped deployment.** The gate
(`api.clj:201`) returns an *empty route set* — not a 403, the routes don't
exist — unless `:feature-flags :api` is true in config. This flag has no UI
toggle (it's invisible, distinct from the 8 Settings flags) and is `false`
by default in `src/clj/config.default.edn`, `docker-compose.yml`, and the
Helm chart. The only place it's ever enabled is the local dev REPL config.
Documentation is inline curl examples in the source file only — no
`docs/API.md`, no OpenAPI spec, despite `reitit`/`malli`/OpenAPI tooling
being present in the dependency tree (unused here — these routes are plain
Compojure, tying into the still-pending "Phase H: reitit + malli upgrades"
modernization item).

**To graduate**: this is a strategic decision, not just cleanup — (1) if
shipping it: add a real docs page, move auth from shared-instance-password
Basic auth to scoped per-user API tokens, and decide whether/how to surface
the flag to operators (env var docs at minimum, Settings toggle at most);
(2) if not shipping it yet: leave it exactly as-is (already safely
unreachable by default) and just document *why* it exists and is disabled,
so it isn't rediscovered and half-enabled by accident.

### Remote Backups — REMOVED

Was a permanently `{:disabled true}` Settings section with a "Coming soon to
paid users and sponsors" message linking to OpenCollective, and a disabled
"Backup my DB to the cloud" button with no `onClick`. A repo-wide search for
any cloud storage SDK (S3, GCS, or similar) or backup-to-cloud code in
`src/clj` returned nothing — this was a monetization idea, not a paused
implementation.

Given the shift to a self-hosted product with no paid tier, there is nothing
to gate and no promise worth keeping half-made. `remote-backups-comp` was
deleted outright from `settings.cljs` rather than graduated. The companion
OpenCollective donor-email verification flow (`email-comp`,
`handle-submit-email`, `handle-reset-email` — a "Submit"/"Reset" UI that
called an external AWS Lambda to verify a linked OpenCollective donor email
and unlock the "Backups are coming soon" messaging) was removed at the same
time, along with its now-dead requires (`cljs-http.client`,
`cljs.core.async`, `athens.util/toast`, Chakra's `ButtonGroup`).

---

## Suggested order of work

1. **Ship the Tier 1 items essentially as-is** (Reactions, Cover Photo, Time
   Controls, Properties, Context Menu cleanup) — small, well-scoped, low
   risk, immediate visible progress toward a real `2.1.0`.
2. **Fix the Notifications nil-guard bug** — small, isolated, closes a real
   regression class regardless of what else happens with the feature.
3. **Fix the Comments mention list** — the single highest-leverage fix in
   this whole document; unblocks Comments and un-breaks mentions inside
   Notifications at the same time, since they share detection code.
4. **Finish Tasks' keyboard navigation** — the largest well-scoped remaining
   gap in an otherwise-complete feature.
5. **Decide Queries' actual scope**, then build the missing creation entry
   point — without it the feature is unreachable regardless of how much
   engine work happens underneath.
6. **Decide REST API and Remote Backups as product calls**, not engineering
   backlog items — one is finished-but-hidden (cheap either direction), the
   other is unbuilt (expensive to actually do, cheap to formally shelve).
