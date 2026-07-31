# Code Quality Findings

> Produced 2026-07-31 by running [`docs/CODE_QUALITY_GUIDE.md`](./CODE_QUALITY_GUIDE.md)
> as a checklist against Athens' current code — a **light, read-only audit**, not a
> rewrite. Every item below is flagged, not fixed; the file:line and the specific
> guide section it violates are given so a decision to act (or not) can be made
> per item. Backend/`.cljc` namespaces were read directly; the re-frame frontend
> layer was audited by a sub-agent instructed to use the same guide as its rubric.
> Findings are grouped by guide section, most-actionable first within each group.
> This document will go stale as the code changes — the guide it's checked
> against will not.

---

## Correctness bugs found while auditing (not style — actual defects)

**1. `src/cljs/athens/subs/inline_refs.cljs:36-39` — wrong path read.**
`::state-embed-id` reads `[:inline-refs uid :state :focus?]` instead of the
`:embed-id` key. Consumed at `src/cljs/athens/views/blocks/core.cljs:247,292,301`,
so every inline-ref embed is currently built using a boolean where a uuid is
expected. Guide §2's point about DRY-via-shared-shape cuts the other way here:
nine textually-identical `get-in` subs with no shared accessor is exactly the
kind of duplication that let a copy-paste error like this hide.

**2. `src/cljs/athens/events.cljs:101-106` — re-frame handler can return `nil`.**
`:athena/update-recent-items` wraps its `update` in a bare `when`; if the page
is already in recent items, the handler returns `nil`, and re-frame installs
`nil` as the entire app-db. This is the guide's §1 "single-branch `if`" warning
(Sierra) in its most damaging possible form — the false branch isn't just an
accidental `nil` return, it's an accidental `nil` **app state**.

**3. `src/cljs/athens/events/remote.cljs:243` vs `:187`/`:216` — key-type
mismatch.** `:remote/clear-server-event` calls `event-sync/remove` with the raw
`(:event/id event)` uuid, while `add-server-event!`/`remove-memory-event!` key
the same stage by `(utils/uuid->string id)`. Guide §4: "the same name should
mean the same thing everywhere in its scope" — `id` is a uuid in one call and a
string in the next, inside one namespace. As written, server events likely
never actually get cleared from this stage.

**4. `src/clj/athens/self_hosted/components/web.clj:128-132` —
`/health-check` doesn't check health.** Returns a static 200 `"ok"` regardless
of whether Fluree or DataScript are actually reachable/healthy. A health-check
whose name promises a check but performs none is a Tellman §4 "narrow naming"
violation as much as it's an operational bug. Already scoped to be fixed as
part of the Prometheus/observability pass (Part 2 of the parent plan), not
here.

---

## Domain clarity / complecting (Guide §3)

**5. `src/cljs/athens/db.cljs:329,412,497` — the graph data-access namespace
reaches into re-frame's reactive layer.** `deepest-child-block`,
`sibling-uids`, and `next-block-uid` each `deref` a re-frame subscription
(`@(rf/subscribe [:feature-flags/enabled? :properties])`) from inside a
DataScript query function. `athens.db`'s model is "the dsdb graph" — pulling in
app-db's reactive subscriptions braids *model* with *orchestration* (Hickey's
complecting test), and makes these functions impossible to test without a
running re-frame app (confirmed: `test/athens/db_test.cljs` only covers
`search-in-node-title` and persist migrations, nothing that touches the graph
functions themselves).

**6. `src/cljs/athens/events.cljs:1048-1187` — `enter` is ~140 lines and mixes
DOM reads into a decision function.** Guide §5 asks for ~10-line functions;
worse than length alone, lines 1059-1063 and 1072-1076 do
`js/document.querySelector`/`.closest` DOM traversal inside what is otherwise a
pure "which event should fire" decision. `backspace`
(`src/cljs/athens/events.cljs:657-716`) has the same shape. The decision logic
is a pure data transform and could take `root-embed?`/`is-parent-root-embed?`
as plain arguments instead of reading the DOM itself.

**7. `src/cljs/athens/events.cljs:175-231` vs `src/cljs/athens/events/selection.cljs`
— selection state has two owners.** `select-up`/`:selected/up`/`:selected/down`
write `[:selection :items]` directly; `athens.events.selection`'s
`::set-items`/`::add-item`/`::clear`/`::delete` own the same path. Tellman
(§2/§3): "all functions in a namespace should operate on a common data type
and/or data scope" — here two namespaces do.

**8. `src/cljs/athens/electron/boot.cljs:31-146` — one handler doing three
unrelated things.** Deciding which db to load (lines 52-86), building the
initial app-db (35-46), and declaring the full boot async-flow (93-146) are
one 115-line function. The db-selection `cond` (52-86) is a pure function of
`(all-dbs, selected-db, default-db)` and is the one piece worth extracting and
testing in isolation.

**9. `src/clj/athens/self_hosted/components/web.clj:28-64`
(`valid-event-handler`) complects protocol validation with dispatch.** The
function name says "handles valid events," but its own `cond` also produces
the two *rejection* cases (unintroduced client, presence-id mismatch) before
ever reaching dispatch — so it both validates and routes. Splitting into a
`validate-message` step (returns nil or a rejection) and a separate dispatch
step would make each piece match its own name (Tellman §4).

---

## DRY (Guide §2) — and one place DRY-ing would be wrong

**10. `src/cljs/athens/events.cljs:551-583` and `:586-619` — `:undo`/`:redo`
are ~30 near-identical lines**, differing only in `pop-undo`/`pop-redo`,
`push-redo`/`push-undo`, and the reporting keyword. This is knowledge
duplication by the guide's actual test (would change for the same reason in
both places) — worth a shared helper parameterized on direction.

**11. The reporting tail is duplicated 9× in `src/cljs/athens/events.cljs`**
(lines ~858-864, 933-938, 957-962, 1000-1007, 1265-1270, 1333-1338,
1459-1469, 1516-1521, 1535-1538) — the same `cond->` over `new-titles`/`add`/
`build-reporting-link-creation`. A single `(reporting-dispatches op source)`
helper changes for one reason instead of nine.

**12. `src/clj/athens/self_hosted/clients.clj:59-64` and `:72-78` — near-
duplicate "why we didn't send" log calls** inside `send!`'s two rejection
branches (invalid serialized event vs. invalid schema). Same knowledge (how to
report a rejected send), two call sites — a small `log-send-rejected!` helper
would satisfy Guide §2 without meaningfully changing the function's shape.

**Where extracting would be the wrong move (the guide's stated nuance,
applied for real, not just cited):**
- `src/cljs/athens/events.cljs:175-210` (`select-up`, walks the DataScript
  graph) and `src/cljs/athens/views/blocks/editor.cljs:33-106`
  (`find-selected-items`, walks `.block-container` DOM nodes) compute
  superficially similar selection vectors but operate on different data
  scopes (graph vs. DOM). Extracting a shared "selection algorithm" would
  couple the graph model to the DOM — exactly the failure mode Guide §2 calls
  out by name.
- `src/cljs/athens/views/blocks/core.cljs:80-110/113-122/171-201`
  (`block-drag-over`/`block-drag-leave`/`block-drop`) share a
  `preventDefault`/`stopPropagation`/`uid-and-embed-id` preamble across three
  different DOM event handlers with different contracts — text duplication,
  not knowledge duplication. Leave as-is.

---

## Naming (Guide §4)

**13. `src/cljs/athens/db.cljs:255-260` duplicates
`src/cljc/athens/common_db.cljc:530-535` verbatim**, and call sites mix the
two arbitrarily *within the same file* — `events.cljs:1064` uses
`db/uid-and-embed-id` while `events.cljs:674,1278` use
`common-db/uid-and-embed-id`; `core.cljs:159` vs. `core.cljs:428` likewise.
One should be deleted and all call sites pointed at the other.

**14. `src/cljs/athens/events.cljs:1197`
(`get-prev-block-uid-and-target-rel`) and `:1212`
(`block-save-block-move-composite-op`)** — retrieval functions should be
named for what they return, not enumerate mechanism (Tellman, §4);
`get-prev-block-uid-and-target-rel` also returns a positional pair both call
sites (`:1234`, `:1281`) have to destructure, compounding the naming issue
with a shape issue.

**15. `src/cljs/athens/db.cljs:531` — `next-block-uid`'s 2-arity takes a bare
boolean (`selection?`) that switches to a completely different algorithm.**
`(next-block-uid uid true)` at the call site (`events.cljs:227`) is
unreadable without checking the definition — a named keyword arg or two
separate functions would satisfy Guide §4's "narrow naming" test.

---

## Function shape (Guide §5)

**16. `src/cljs/athens/views/blocks/core.cljs:369` — `block-menu` takes 11
positional parameters** (call site `core.cljs:488`). This is the single
clearest instance in the codebase of the guide's "3-4 positional args, then
switch to a map" rule.

---

## Solidity (Guide §1)

**17. `src/cljs/athens/db.cljs:546-550` — `(catch :default _)` with an empty
body** in `get-sorted-children` silently swallows every error and returns
`nil`, which `get-last-child-uid` (`:560`) then reads as "no children" — not
even a log line, let alone `ex-info` context. Guide §1 asks for structured
context on anything worth catching; this catches everything and discards it.

**18. `src/cljs/athens/events.cljs:580-583,616-619` — undo/redo catch
`:default` and unconditionally toast "Undo for this operation not supported
in Lan-Party, yet."** Any actual bug in `build-undo-event` is reported to the
user as a missing-feature message, not a bug.

**19. Lazy/eager effects (Guide §1, the specific risk this guide calls out
for this codebase) — one real site, one inconsistency:**
`src/cljs/athens/events.cljs:1481-1488` uses `mapv` purely for its side
effects (saving images, invoking a callback) and discards the returned
vector — works because `mapv` is eager, but should be `run!`/`doseq` so the
intent is unambiguous. Separately, `src/cljs/athens/views/blocks/core.cljs`
is inconsistent about wrapping side-effecting hiccup-producing `for` in
`doall` — present at lines 261,329,333,686,699,711, absent at
298,639,649,777,783. Both are currently safe under Reagent's own realization
behavior, but the inconsistency means neither form actually signals intent
to a reader.

**20. `src/cljs/athens/events/selection.cljs:35,41,50,54` use
`js/console.debug`/`console.error`/bare `println`** while every neighboring
namespace uses `athens.common.logging`. Line 54's `(println "delete" ops)`
is also a leftover debug line that forces the lazy `ops` sequence early.

**21. `src/clj/athens/self_hosted/event_log.clj:194-217` — three `#_`-commented-out
stub functions** (`events-since`, `subscribe`, `unsubscribe`) with `TODO`
docstrings sit unused in the file. Not a guide violation directly, but Sierra's
essays generally favor deleting over commenting-out; if this work is real,
it'd be better tracked as an issue than as dead code in the namespace.

---

## What's already good (worth naming, not just violations)

- `src/clj/athens/self_hosted/web/datascript.clj` is a strong example of
  Guide §3/§5 done right: `exec!` and `atomic-op-handler` each do one thing,
  the file is 69 lines total, and the single-writer lock's *invariant* is
  documented right above the code that enforces it.
- `src/clj/athens/self_hosted/event_log.clj`'s public functions
  (`events-page`, `event-id->order`, `last-event-id`, `events`,
  `recovered-events`, `double-write?`) are consistently and narrowly named
  per Guide §4, and `double-write?`'s docstring documents exactly the
  assumption (idempotent writes under reconnect) that Tellman's framing
  asks every namespace to be honest about.
- Namespace naming across the backend (`athens.self-hosted.web.datascript`,
  `athens.common-events.graph.atomic`) already follows the Style Guide's
  `domain.component-name` convention without exception.

---

## Not fixed here

This document flags; it doesn't fix. Findings #1-#3 (the correctness bugs)
are the ones worth triaging first regardless of any broader refactor
decision — they're live defects, not style preferences. Everything else is a
judgment call for a separate, explicitly-scoped follow-up.
