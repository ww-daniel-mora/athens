# cljc.java-time / @js-joda npm pairing gotcha

`com.widdindustries/cljc.java-time` (Maven/Clojars, in `deps.edn`) is a thin
CLJS wrapper generated against a specific `@js-joda/core` (npm, in
`package.json`) API surface. These two halves can silently drift apart
exactly like `thheller/shadow-cljs` vs. `package.json`'s `"shadow-cljs"` did
in the original (failed) modernization pass — bumping one without the other
compiles clean but breaks at runtime.

**Confirmed failure**: bumping `cljc.java-time` 0.1.9 -> 0.1.22 alone (with
`@js-joda/core` left at the old `1.12.0`) broke app boot entirely.
`resources/public/js/compiled/cljs-runtime/java.time.js` does
`java.time.goog$module$goog$object.get(module, "OffsetTime")` etc. at load
time; `@js-joda/core@1.12.0` doesn't export `OffsetDateTime`/`OffsetTime` at
all (confirmed via `node -e "require('@js-joda/core')"`), so the result is
`undefined`, and the next line's `.prototype` access throws
`TypeError: Cannot read properties of undefined (reading 'prototype')` -
which then cascades into every consumer loaded after it in the same
`goog.globalEval` (`tick.core`, `time_literals`, `athens.lib.dates.core`), because
shadow-cljs's module eval order means one broken namespace's load-time
exception blocks everything queued after it, not just its own callers.

**Fix**: `@js-joda/core` needs a version that actually has
`OffsetDateTime`/`OffsetTime` (added well before the current npm latest,
`6.1.0` as of 2026-08 - didn't bisect the exact minimum, just went straight
to latest per the plan's true-latest bias). Bumping `@js-joda/core` alone
then cascades further peer-dependency requirements: `@js-joda/locale_en-us`
(used indirectly via `tick.locale-en-us`, required by `athens.lib.dates.core`)
needs a 5.x that itself peer-requires a *new, previously absent* package
`@js-joda/locale`, which in turn peer-requires `cldrjs` + `cldr-data` (also
previously absent). None of these show as hard `yarn install` failures -
they're all silent "unmet peer dependency" warnings, easy to miss unless
grepped for after every `@js-joda/*` touch.

**Rule for next time this area is touched (Phase J's own `@js-joda/*` pass,
or any future `cljc.java-time` bump)**: always bump `deps.edn`'s
`cljc.java-time` and `package.json`'s `@js-joda/core`
(+`locale`/`locale_en-us`/`timezone`) together, in the same verification
cycle, and read `yarn install`'s full output for new "unmet peer dependency"
lines every time - don't just check exit code 0.

See `mem:modernization/plan-v2-overview` for the broader plan this fits into,
and `plans/archive/MODERNIZATION_LEARNINGS.md`'s Phase B section for the full narrative.
