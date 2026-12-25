# async-flow-fx: match by specific event, not bare event-name

`athens.events/transact-async-flow` (backs `:indent`, `:unindent`,
`:enter/split-block`, `:backspace/*`, and most other single-block editing
operations) used to build its `day8.re-frame/async-flow-fx` rules with
`:events :success-resolve-forward-transact` / `:fail-resolve-forward-transact`
- bare keywords. `day8.re-frame.forward-events-fx/as-callback-pred` treats a
bare keyword as "match *any* dispatch of this event name" - so if two
same-type operations were ever in flight at once (e.g. two
`:enter/split-block` calls from typing across two blocks quickly), the
first one's resolution satisfied *both* flows' rules, since the
`:id`/`:db-path` was also a static per-operation-type value shared by both.
This is the exact failure class as the *original* modernization pass's
boot-time async-flow-fx race (two overlapping flow instances corrupting
each other's tracking) - just triggered by rapid editing instead of a
concurrent boot dispatch.

**Confirmed as a real, severe bug** (not just theoretical) by querying
DataScript directly over the shadow-cljs nREPL bridge after a specific
repro sequence (create 4 blocks, indent, unindent, arrow-navigate) -
entities went missing or appeared duplicated with different
`:block/uid`/`:db/id`, depending on timing. Almost certainly pre-existing
(nothing about the trigger mechanism is React-19-specific), but React
19/Reagent 2.0's different effect timing changed how close together rapid
dispatches land, making it manifest far more often - see
`mem:modernization/plan-v2-overview` for the broader context.

**Fix** (commit `69a354eb`), two parts, both needed:
1. `:id`/`:db-path` now include the triggering event's own `:event/id`.
2. `wait-for-rft`'s rules match a **predicate function**
   (`matches-event-id?`) instead of a bare keyword -
   `as-callback-pred` supports `fn?` directly as a third option beyond
   "match by name" / "match the whole event vector" (see its own
   docstring). Match on `:event/id` specifically, NOT whole-event
   equality - `:resolve-transact-forward` mutates its local `event`
   binding via `common-events/add-presence` (merging in
   `:event/presence-id`) *before* dispatching the success/fail event, so
   the dispatched value is never `=` to the pre-presence event a flow was
   built from. Only `:event/id` survives that mutation. (Tried
   whole-event-vector matching first - it silently broke every block
   creation, since the success-dispatch, which includes focusing the new
   block, never fired. Caught by testing against a live isolated backend,
   not by compiling clean - a clean compile said nothing about this.)

**`:indent/multi`/`:unindent/multi` still use the old bare-keyword
matching** (`wait-for-rft-any-event`) - their `:first-dispatch`
(`:drop-multi/sibling`) builds its own `:op/atomic` event internally, so
the caller has no specific event to key on without threading the
atomic-op through from the caller (like every other `transact-async-flow`
caller already does). Narrower, less-hot path (multi-select drag), not
part of the confirmed repro - worth fixing the same way if it's ever
implicated in a similar bug.

**Also investigated and ruled out** for a related-looking but ultimately
separate symptom (a block's textarea staying stuck rendered after
`:up`/`:down` navigation moves `:editing/uid` away from it - cosmetic,
doesn't lose data, `:up`/`:down` never touch async-flow at all): the
`:editing/focus` raw-DOM-query timing (fixed anyway, see
`athens.effects`), a real `:db/id`-as-React-key bug (fixed anyway, see
`athens.views.blocks.core`), and React.memo via
`reagent.impl.util/*always-update*` (tested by forcing it globally
off - the stuck-textarea bug persisted unchanged). Root cause not found;
documented as a known, scoped, non-data-affecting issue in
`plans/archive/MODERNIZATION_LEARNINGS.md`'s Phase F entry for future investigation.
