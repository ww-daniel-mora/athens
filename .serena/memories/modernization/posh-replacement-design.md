# posh.reagent replacement - design and how to extend it

`src/cljs/athens/reactive.cljs` no longer uses `denistakeda/posh` (removed,
commit `5354584a`). Replaced with a ~15-line implementation on
`datascript.core/listen!` + `reagent.core/track` (commit `7f898ae3`) - see
the namespace's own docstring for the full rationale, this memory is the
condensed version plus things worth knowing before touching it again.

**Design**: one global `tx-report-count` ratom, bumped by a single
`d/listen!` callback on `db/dsdb` on every transaction. `pull`/`q` wrap
their computation in `reagent.core/track` (a real Reagent public API,
not hand-rolled) - the wrapped function derefs `tx-report-count` first,
so `track`'s own reactive-context tracking picks it up as a dependency.
`track` internally caches by `[f args]` identity (`f` must be a *stable*
top-level function reference, not a fresh closure per call - Reagent's
`cached-reaction` stores the cache map as a mutable property *on* `f`
itself), which is why `pull*`/`q*` are `defn-`, not inline lambdas.

**Deliberately not replicated from posh**: datom-level diffing (posh only
recomputed the specific ratoms whose pull pattern actually overlapped
changed datoms; this always recomputes every active pull/query on every
tx). Accepted tradeoff at this app's single-conn scale - Reagent's own
rendering only touches the DOM for components whose *output* actually
changed, so a cheap recompute that returns the same value isn't a
wasted redraw, just wasted CPU on the recompute itself. Revisit only if
a real perf problem shows up (many simultaneous reactive derefs + high
tx frequency), not preemptively.

**Verification methodology worth reusing** if this file (or anything
else reactive/timing-sensitive) is touched again: full `test/e2e` isn't
enough on its own on this shared, resource-contended machine - a lone
failure needs isolated re-runs (per the plan's guardrail 6), but for
something specifically timing-sensitive like undo/redo, go one step
further: write a standalone Playwright script (not a `test/e2e` spec)
that drives the exact interaction against a *fresh, unique page* each
run (avoid state bleeding across runs - an early version of this
investigation's own script reused one page title across runs and
produced a false "multiple elements matched" failure that was purely a
script bug, not an app bug) and polls with a generous timeout (30s, well
past any test's default) to distinguish "never happens" from "happens,
just slower than the test's default timeout under load." 5/5 clean runs
at 600-800ms each confirmed the rewrite's reactivity is genuinely
correct, not just "usually fast enough" - this is the standard to apply
before accepting "it's just flaky" as an answer for anything reactive.

**A tried-and-rejected approach**: tried to A/B this against the
original posh implementation as a control (checked out the pre-rewrite
`reactive.cljs` + restored `denistakeda/posh`/`datascript-transit` in
`deps.edn`, kept everything else - shadow-cljs 3.4.11, clojurescript
1.12.145 - at today's bumped versions). This is NOT a valid control:
`denistakeda/posh` simply doesn't build/run correctly against today's
toolchain at all (the backend/webServer failed to boot cleanly,
`bootstrap`/`login` 404'd immediately - never even reached the
undo-specific code path). Confirms posh was already effectively dead
weight before this rewrite, but means there's no valid way to A/B test
"posh vs. this rewrite" on the current toolchain - don't waste time
trying again.

See `plans/archive/MODERNIZATION_LEARNINGS.md`'s Phase E entry and
`mem:modernization/plan-v2-overview`.
