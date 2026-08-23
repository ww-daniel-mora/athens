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
| **Reactions** | Graduated | Done — instance-wide admin flag, permission model documented + tested (ops-level and e2e) |
| **Cover Photo** | Functionally complete | Low — already works, just needs confidence |
| **Time Controls** | Functionally complete | Low — same |
| **Properties** | Graduated | Done — toggle button now gated on the correct flag |
| **Context Menu system** | Graduated | Done — location dropdown wired up with a starter action set |
| **Comments** | Multi-thread shipped, design-reviewed | Low — graduation is a product call away |
| **Notifications** | Functional, crash fixed | Low-Medium — preferences + dead-code cleanup remain |
| **Tasks** | Rebuilt, coverage complete | Low — unified with Todo, madlibs creation flow, functionally solid after heavy live hardening; the automated-coverage bar this doc set (tab sequence, Enter-anytime, Esc-cancel, legacy-migration fixture) is now fully met - graduation is a deliberate call away, not blocked on missing tests anymore |
| **Queries** | Creation entry point shipped; scope still narrow | Medium — `/query` and a second, generic `/board` type both exist now (real creation UI, no longer unreachable); single-entity-type scope, Kanban column editing, and the list layout are still open product decisions |
| **REST API** | Graduated | Done — `/api/v1`, always-on, PAT auth, OpenAPI docs |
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

**Graduated.** Reactions is one of the six flags promoted from a per-browser
toggle to a real, typed `instance_features` table column (self-hosted
Settings → Administration → Experimental features), default off,
admin-controlled instance-wide rather than an individual user opt-in - see
`SETTINGS_SHELL_PLAN.md`. The permission model this entry used to call
undecided is documented directly in `reactions.cljs:21-40`: every reaction's
identity is the sender's real, server-verified `:user/uid`, independently
re-checked server-side on both add and remove
(`web.datascript/authorized?`/`reaction-authorized?`) so a crafted client
can never add or remove another account's reaction regardless of what the
event claims. Test coverage: ops-level authorization (spoofing/add/remove,
including the last-reaction cleanup path) in
`test/athens/self_hosted/web/datascript_test.clj`
(`authorized?-rejects-a-reaction-claiming-a-different-users-uid`), UI-level
in `test/e2e/reactions.spec.ts` (add/remove toggling, multiple simultaneous
reactions on one block).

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

**Graduated.** The page-header "edit properties" toggle button was gated by
`cover-photo-enabled?` instead of `properties-enabled?` (`node_page.cljs:502`)
— the panel it opens edits `:header/url` through the same generic
block-property mechanism as the rest of the feature, so it belongs behind the
Properties flag, independent of whether Cover Photo rendering (a separate
concern, `node_page.cljs:523`) is on. Now gated correctly.

### Context Menu system
`src/js/components/App/ContextMenuContext.tsx`

The beta.4 changelog's "context menus can combine" / "initial menu works"
work is done, not abandoned. One global provider (mounted once in
`views.cljs:54`), built on Chakra v3's `Menu.Root`/`Menu.Positioner`/`Menu.Content`,
used consistently by the main block context menu (`blocks/core.cljs:489-490,522-530,572-588`)
and every beta feature's own menus (Notifications, Taskbox, Comments,
KanbanBoard).

**Graduated.** `LocationIndicator.tsx`'s dropdown branch (no caller passed it
an `actions` prop, confirmed via `AppToolbar.tsx:251-254`) was already
written against the current v3 API, just never wired up. `app_toolbar.cljs`'s
`location-actions` now feeds it a small, deliberately starter set of page
actions (Show Local Graph, Open in Sidebar), sourced the same way
`node_page.cljs`'s own page-header menu is - a real, working, but
intentionally minimal starting point, expected to grow as more actions get
added. Its stale "v2's flat Menu API" comment is corrected. Wiring this up
also surfaced and fixed two latent bugs it had never been exercised enough
to hit: `mapActionsToMenuList`'s `fn` handler was spread onto `MenuItem`
instead of becoming its `onClick`, so no action ever fired; and the
toolbar's own title-fallback (`app_toolbar.cljs`) used `get-block-string`
(`:block/string`) instead of `get-page-title` (`:node/title`) for pages
reached by uid rather than by name - pages don't have `:block/string` - so
the whole location indicator was blank for any page not navigated to via a
`[[title]]` link, e.g. any freshly created page.

---

## Tier 2 — functional, with real blockers

### Comments
`src/cljs/athens/views/comments/{core,inline}.cljs`, `src/js/components/Comments/Comments.tsx`

Threading, "follow-up" grouping (consecutive comments from the same author
within 30 min), edit/delete own comment, reactions-on-comments, and real
notification-on-comment integration (auto-creates a subscriber's user
page/inbox if needed, `notifications/core.cljs:105-129`) — all genuinely
built, not mocked.

**The two blockers this entry used to lead with are already fixed** — both
landed as part of the separate identity-hardening work (`5fd0ac43` "adopt
real identity in mentions, comments, tasks, reactions", `79d5a511` "Harden
write-path authorization and identity resolution"), not this beta-completion
effort, which is why this entry was stale. `core.cljs:223-231`'s
`athens-users` now pulls `[[@DisplayName]]` for every real account from
`athens.events.users`' directory (`@(rf/subscribe [:users/directory])`), not
a hardcoded five-name list — mentioning a real teammate works. And
`current-user-is-author?` (`inline.cljs:65-72,92`) being client-side-only is
no longer the whole story: `datascript.clj`'s `comment-authorized?` (~line
53) now independently re-checks the sender against the comment's recorded
author server-side before allowing an edit/delete op through, the same
pattern `reaction-authorized?` uses.

**The multi-thread gap is closed.** `;; TODO Multiple threads` (the old
`core.cljs:90-91`) is resolved: `:comment/threads` is now a container
property whose children are real threads, instead of the property slot
directly being the one thread. Existing pre-change data (a thread sitting
straight in the property slot) reshapes on demand the first time a second
thread is requested, rather than a bulk migration — mirroring how Tasks'
own legacy `{{[[TODO]]}}` conversion works. UI renders threads as a
stacked, independently-expandable list with a "+ Start new thread" action,
reusing the existing compose-box flow via a client-generated stable thread
uid. Covered by `test/athens/views/comments/core_test.cljs` (including the
legacy-reshape path against a real fixture graph) and
`test/e2e/comments.spec.ts`.

A follow-up `/design-review` pass (a new Claude Code skill installed this
session, `Dammyjay93/interface-design` — 5.5k GitHub stars, actively
maintained) then audited the shipped UI against craft/hierarchy/
accessibility standards and found — then closed — 9 real gaps: collapsed
threads being indistinguishable from each other (a snippet preview now
fixed that), a comment-menu button wrongly announcing itself as "Block
anchor" to screen readers, a dead hover state on the disclosure toggle
(root-caused to Chakra's literal-prop-vs-CSS-layer behavior, not guessed
at), "1 comments" grammar, inconsistent thread-row borders, missing
expand/collapse motion (reduced-motion-aware), a dead "0 comments" header
on a fresh compose box, and two smaller dead-code/typo bugs.

**To graduate**: a product call — the flag can be turned on as-is.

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

**Fixed** — `popover.cljs:68-80,183,197,201` rebuild a notification's
displayed body/title by looking up the *live* block by stored UID. If that
block or thread was since deleted, the lookup returns `nil`, which used to
flow straight into `parse-and-render` with no nil guard anywhere in the call
chain, straight into the instaparse grammar. This was exactly the failure
shape behind beta.5's own same-release fix, "notification contents should
appear again" (commit `419c140`) — the underlying gap was patched around
there, not closed. `parse-and-render` (`parse_renderer.cljs:405-411`) now
renders nothing for a blank/missing string instead of throwing, closing the
whole class of callers (not just the one call site `419c140` patched).

Also found: `src/js/components/utils/useNotifications.tsx` is dead code —
never imported anywhere, and its `openItem` handler is a literal
`alert(...)` stub — sitting unused next to the real, working
`popover.cljs` implementation. There is no notification-preferences system
at all (no muting, no digest, nothing).

**Still to graduate**: (1) decide and document single-player delivery
behavior; (2) delete the dead `useNotifications.tsx` or wire it in properly;
(3) build minimal notification preferences; (4) tests.

### Tasks
`src/cljs/athens/types/tasks/`, `src/js/components/Block/Taskbox.tsx`, `src/cljs/athens/views/left_sidebar/tasks.cljs`

**Rebuilt a second time; automated-coverage bar now met (see below) - graduation
is a product call, not a code gap.** This section previously said "Graduated"
after an earlier round of work - that call was premature. Live use
immediately after that surfaced UX problems severe enough to trigger a
full redesign: creation was a buried right-click menu item with no
feature-flag gate on the action itself, converting a `{{[[TODO]]}}` block
copied its raw unparsed markup into the title, and Task/Todo were two
separate, never-reconciled pieces of machinery. That redesign (a
`/grill-with-docs` session, then implementation) landed: **Task and Todo
are now one concept** - every todo is a real `[[athens/task]]` entity
assigned to self with no due date, not a parallel data model; flag off
renders/behaves exactly like the old checkbox todo, flag on unlocks
assignee/tags/due-date/priority; `/task` and `/todo` trigger an inline
"madlibs" creation flow (Tab-sequenced fields, Enter submits with defaults,
Esc cancels) instead of the buried menu item; a new Tags field; a one-time
legacy `{{[[TODO]]}}`/`{{[[DONE]]}}` migration (left unassigned, not
guessed); and the raw-markup-copy bug is fixed.

Getting *that* rebuild working live then took a long, iterative hardening
pass - each of these was a real, separate bug found and fixed only through
manual live testing, not caught by REPL checks or `shadow-cljs compile`
being clean: backspace on an empty task title silently no-op'd instead of
deleting it (twice - two different generic-event guards both fold task
property-children in with real children); Enter after a saved task did
nothing instead of starting a sibling block (same underlying issue, a third
time); the title's focus registration used the wrong block uid, so
Tab/typing into a freshly-created task never landed anywhere; tags rendered
as empty chips (a shallow reactive-pull read `:block/string` off children
that were never fetched with it); the checkbox exposed the full status
dropdown regardless of the feature flag; the legacy migration would have
silently guessed an "owner" from whoever happened to be logged in when it
ran; a vestigial WS handshake password field produced a misleading "your
password ain't right" alert on ordinary session expiry, now replaced by one
consolidated auth guard instead of three independent dispatch sites; and,
last, two separate instances of a documented Chakra v3/framer-motion prop
collision silently dropped the "active field" outline's styling entirely
(root-caused, not just patched - see `TaskCreationField.tsx`,
`AnimatedTaskRow.tsx`, and the athens-clojure skill's write-up).

**Coverage bar now met.** At the time this line was written, none existed -
every fix above was verified by hand against a live instance, the same
process that let the *previous* "Graduated" call turn out to be wrong.
`test/e2e/tasks.spec.ts` now covers all four things this doc named as
required: the `/task` tab-through sequence (forward and Shift+Tab reverse),
Enter-anytime submission with defaults for unvisited fields, Esc-cancel
reverting to a plain block, and the legacy `{{[[TODO]]}}`/`{{[[DONE]]}}`
migration against a real fixture block (via the "Convert to Task"
context-menu entry point, plus a no-marker control case) - 26 tests total,
also covering flag-off legacy rendering, accessibility, and reduced-motion.
Graduating this line is now a product decision, not something blocked on
missing tests.

Everything below this point describes the *prior* round of Tasks work
(status/priority extensibility, the date-picker, description/creator/
created-date, keyboard-nav stub fixes) - still accurate, just superseded as
the reason for "Graduated" by the rebuild described above.

- **Status and priority are now user-extensible** (`TaskEnumPicker.tsx`, a
  shared Gmail-labels-style creatable combobox over Chakra's `Combobox`) -
  type an existing value or a new one; new values append a real
  `:property/enum` child (`shared/create-enum-value!`) that Kanban board
  columns pick up automatically, closing a gap a prior, abandoned attempt
  in `kanban.cljs` left open (it wrote to a key nothing ever read). The
  "Stalled vs. canonical list" mismatch this section used to flag is moot
  now - anyone can add whatever status label they want; the seed seed list
  stays the 5 originals.
- **Due date is a real date-picker** (`TaskDatePicker.tsx`, Chakra's
  `DatePicker`), storing ISO dates; legacy freeform values degrade
  gracefully via `shared/format-due-date-for-display` rather than breaking.
- **Description, creator, and created-date are all live** -
  `show-description?`/`show-creator?`/`show-created-date?` were hardcoded
  off despite the data already being computed; all flipped on, and
  description finally has a real editor.
- **Keyboard navigation actually works now.** Confirmed live before the
  fix: Enter in the inline title created a real, spurious child block -
  the title is a genuine block-editor instance under the hood. All three
  stub sites (`inline_task_title.cljs`, `view.cljs`'s `zoomed-in-view-el`,
  `generic_textarea.cljs`) now save and blur correctly. The
  `#_`-commented-out "more complete" version this section used to point at
  in `inline_task_title.cljs` turned out to be the identical unfinished
  stub with missing imports - not reusable, just dead reference material.
- Two crash bugs found and fixed along the way, invisible until the flag
  was actually turned on: `task-priority-view`/`task-assignee-view` used a
  raw Chakra `Select` (a compound object, not renderable directly - same
  bug class as the Checkbox/Switch fixes elsewhere in this doc), and
  `BlockFormInput` (shared with Query/Kanban) relied on a v1/v2-only `as`
  override that v3 doesn't support.
- Sidebar: the per-page task count now matches what's actually shown
  (was counting done/cancelled tasks the list itself excluded); the
  ref-click TODO was stale - already handled correctly by existing
  `stopPropagation`, verified live, no fix needed there.

Also surfaced and fixed, unrelated to Tasks specifically but found while
building this: clicking any autocomplete suggestion (`/`, `[[`, `#`, `::`,
`;;`) silently did nothing, anywhere in the editor - the click blurred the
target textarea before the handler's `document.querySelector` and
`execCommand`-based replace could act on it. Refactored off `execCommand`
entirely onto the block's own controlled-value update, the pattern this
codebase had already proven out elsewhere for the identical class of bug.

---

## Tier 3 — bigger calls to make

### Queries
`src/cljs/athens/types/query/{view,kanban,table}.cljs`, `src/js/components/Query/{Query,KanbanBoard,Table}.tsx`

The execution engine is real, not a demo: it runs genuine reactive DataScript
queries (`reactive/get-reactive-instances-of-key-value`), and the Kanban
board is a fully working drag-and-drop board (`@dnd-kit`) that writes status/
assignee changes straight back into the graph. This is not vaporware.

Its scope used to be much narrower than the Settings toggle implies, with a
hard usability gap on top - **fixed**: `/query` is now a real slash-command
creation entry point (`athens.types.query.handlers/convert-block-to-query!`),
covered by `test/e2e/queries.spec.ts`. Several bugs that entry point exposed
(only reachable once creation existed at all) are fixed too:
`DEFAULT-PROPS`' broken default entity type (used to default to the
never-built `"[[athens/comment-thread]]"`, now `"[[athens/task]]"`, the only
type that ever actually worked); the hardcoded five-name author-filter list
(now the real user directory); the literal `"TODO: Create title handler for
queries"` string that rendered as a live Kanban heading; an un-portaled
filter dropdown that got click-intercepted by the table's sticky headers;
and the dead `AuthorFilter`/`ThisPageFilter` stub components plus the
entirely-unused `Table.tsx` (confirmed zero references anywhere) were
removed outright.

Rather than resolve the "is this Queries or Task Boards" scope question by
picking one, a second, deliberately parallel type was built instead:
**`/board`** (`athens.types.board.*`, `test/e2e/board.spec.ts`) - same
creation-and-config shape as `/query`, but with nothing hardcoded to Task:
its entity-type picker is populated from whatever `:entity/type` values
actually exist in the graph, and its group-by/columns are computed from
whatever properties the live result set actually has. Both `/query` and
`/board` ship side by side now, sharing the `:queries` flag, so which model
(or whether both stay) can be decided from real usage rather than upfront.

**Still open**:
- The `"list"` layout is a real, enumerated option in both `/query` and
  `/board` that renders as an empty stub — not built for either.
- Kanban **column** editing (renaming/adding columns, as opposed to editing
  cards) was attempted and abandoned in `/query`'s own kanban.cljs — three
  whole functions are commented out with the explicit note "the kanban
  board doesn't trigger a re-render because it isn't aware of
  property/values yet". `/board`'s columns are derived live from data, so
  this gap doesn't apply there the same way, but `/board` has no
  column-editing story of its own yet either (its columns just are
  whatever the data says).
- A hidden-properties toggle is still `#_`-commented dead code containing
  `(js/alert "not implemented")` in `/query`'s view.cljs.
- The `/query` vs. `/board` question itself: pick one, keep both as
  permanently different tools, or let one supersede the other once there's
  enough real usage to judge by.

**To graduate, in order of impact**: (1) decide the `/query`/`/board`
question above; (2) finish or remove the `"list"` layout option on whichever
type(s) survive that decision; (3) decide column editing's scope for
whichever board-layout type(s) survive.

### REST API — GRADUATED (as `/api/v1`, `src/clj/athens/self_hosted/web/api.clj` removed)

This section originally found the feature-flagged, unreachable-by-default
`web/api.clj` (`POST /api/path/read`/`write`, shared-instance-password Basic
auth, no docs) described above and recommended a strategic choice: ship it
properly or leave it dormant. **Shipped**, not left dormant: `web/api.clj`
was deleted outright and replaced by `/api/v1`
(`src/clj/athens/self_hosted/web/api_v1.clj`, see `docs/API.md`) — always
on, no feature flag; per-user Personal Access Tokens (`web/tokens.clj`)
instead of a shared instance password; a generated OpenAPI spec + Swagger UI
at `/api/v1/openapi.json`/`/api/v1/docs`, using the `reitit`/`malli` tooling
this section noted was present but unused; and, unlike the old path-based
scheme, the *same* op vocabulary the WebSocket protocol speaks
(`POST /api/v1/ops`) rather than a second, independently-designed write
surface that could drift from it.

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

## Known bugs found along the way (not yet fixed)

Not tied to any single feature above — surfaced incidentally while removing
Sentry and wiring up `:event/id` correlation (see
`docs/adr/0007-event-id-as-correlation-id.md`), not fixed there since it was
out of scope for that change.

- **`events.cljs`'s `:resolve-transact-forward` dispatches a failure event
  that's never registered.** Its catch/invalid-event branches dispatch
  `:fail-resolve-forward-transact`, but only `:fail-resolve-transact-forward`
  (word order swapped) is `reg-event-fx`'d — and that one is never
  dispatched from anywhere. `wait-for-rft`'s async-flow rules do watch for
  the correctly-named `:fail-resolve-forward-transact`, so the async-flow
  itself still halts correctly on failure; the dead registration just means
  a plain re-frame dispatch to an unhandled event id fires on every local
  validation/exception failure, which is either silently swallowed or logs
  a re-frame warning depending on build config. Worth a closer look at
  whether the unhandled dispatch has any real side effect, and either
  renaming the dead handler to match or deleting it.

---

## Suggested order of work

1. ~~Ship the Tier 1 items essentially as-is~~ **Done** — Reactions, Cover
   Photo, Time Controls, Properties, and the Context Menu system are all
   graduated.
2. ~~Fix the Notifications nil-guard bug~~ **Done.**
3. ~~Fix the Comments mention list~~ **Already done**, turned out to be
   fixed by separate identity-hardening work (`5fd0ac43`, `79d5a511`) before
   this document caught up to it — Comments' remaining gap is now a genuine
   scope decision (multi-thread support), not a quick fix.
4. ~~Finish Tasks' keyboard navigation~~ **Done** — and expanded well beyond
   just keyboard nav (creatable status/priority, a real date-picker,
   description, keyboard nav, plus an unrelated editor-wide autocomplete-
   click bug found and fixed along the way).
5. ~~Build Queries' missing creation entry point~~ **Done** — `/query`
   shipped, plus a second, deliberately parallel, fully-generic `/board`
   type (any entity, any property as columns) built alongside it rather
   than resolving the scope question upfront. Several latent bugs the new
   entry point exposed (broken default entity type, hardcoded author list,
   a shipped TODO string, an un-portaled dropdown, dead stub components)
   fixed along the way. **Still open**: decide `/query` vs. `/board`
   (keep both, merge, or let one supersede), the unbuilt list layout, and
   Kanban column editing.
6. ~~Build Tasks' missing automated coverage~~ **Done** — tab sequence,
   Enter-anytime, Esc-cancel, and the legacy `{{[[TODO]]}}`/`{{[[DONE]]}}`
   migration (via "Convert to Task", the entry point that exercises it)
   are all covered now. Graduating Tasks is a product call away, not
   blocked on tests.
7. ~~Decide REST API and Remote Backups as product calls~~ **Both resolved.**
   REST API shipped as `/api/v1` (always-on, PAT auth, OpenAPI docs) across
   two rounds of unification work; Remote Backups was formally cut (removed,
   no paid tier to justify it).
8. ~~Decide and build Comments' multi-thread support~~ **Done** —
   `:comment/threads` is a real container of independent threads now, with
   an on-demand legacy-data reshape (not a bulk migration), a stacked
   independently-expandable UI, and a `/design-review` pass that found and
   closed 9 real craft/accessibility gaps in the shipped result.
9. **Next up**: the `/query` vs. `/board` scope decision (Queries' own
   biggest remaining open question), and Notifications' remaining three
   items (single-player delivery decision, dead `useNotifications.tsx`
   cleanup, minimal preferences).
