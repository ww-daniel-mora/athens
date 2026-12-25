# Modernization learnings log

Companion to `DEPENDENCY_MODERNIZATION_PLAN.md`. One entry per phase, written
when the phase actually lands — what changed, what broke and the real root
cause (not just "reverted"), what was verified and how. Findings worth a
future session knowing before touching the same area again also get written
as a Serena project memory (`mcp__serena__write_memory`); this file is the
human-readable narrative, the memories are the structured/greppable index.

Started 2026-08-01, after diagnosing why the first modernization pass
(`MODERNIZATION_PLAN.md`) under-delivered against its own "inviolate"
dependency-currency goal — see `DEPENDENCY_MODERNIZATION_PLAN.md`'s Context
section for the full retrospective.

---

## Phase A — GitHub Actions (DONE, 2026-08-01)

All version numbers verified live against each action's GitHub releases API
(`curl https://api.github.com/repos/<owner>/<repo>/releases/latest`) at
execution time, not assumed from the plan doc — `gh` itself had stale/bad
local credentials in this environment, unauthenticated REST calls worked
fine for these public repos.

Bumped, one family per commit: `actions/checkout` v2→v7 (8 occurrences),
`actions/cache` v2→v6 (4 occurrences across `build.yml` + both
`custom-actions/*`), `actions/upload-artifact` v2→v7 +
`actions/download-artifact` v2→v8 (bumped **together**, deliberately — v4+
of both moved to a new storage backend and can't interoperate with
artifacts from v2/v3 in the same run), `docker/{build-push,login,metadata,
setup-buildx,setup-qemu}-action` to current majors, `amondnet/vercel-action`
v20→v42, `actions/setup-java` v2→v5, `DeLaGuardo/setup-clojure` 3.5→13.6.1
(plus its own `cli:` parameter, the Clojure CLI launcher itself —
1.10.3.986→1.12.5.1664, separate from `deps.edn`'s `org.clojure/clojure`
library version).

**Real, previously-unflagged finding**: `custom-actions/node-env/action.yml`
used the `::set-output name=dir::...` workflow command, which GitHub fully
disabled for all workflows in mid-2023 (deprecated Oct 2022) unless a repo
opts back into `ACTIONS_ALLOW_UNSECURE_COMMANDS` (this one doesn't). This
step — the yarn-cache-dir lookup, feeding every job that uses `node-env`
(`test`, `e2e`, `build-app`, `release-server`) — has very likely been
silently erroring on every GitHub-hosted CI run for a long time. Fixed by
switching to the current `$GITHUB_OUTPUT` file mechanism; output name and
consumer (`steps.yarn-cache-dir-path.outputs.dir`) unchanged. This is
exactly the kind of thing `npm run clj:outdated`/`npm outdated` can't
surface at all — CI infra bugs don't show up in a dependency-outdated
report, only in actually reading the files.

**Deliberately left alone**: `ncipollo/release-action@v1` — already
tracking its current major (latest tag `v1.21.0`), no bump needed.
`DeLaGuardo/setup-clj-kondo@master` and its `version: '2022.03.09'`
parameter — left for Phase K, where the actual clj-kondo target version is
decided; pinning the action away from `@master` happens in the same phase
so both land together. `custom-actions/clojure-env`'s `java-version: '17'`
— left as-is; Phase D's shadow-cljs 3.4.11 needs Java 21 minimum, bumped
there when it's actually required rather than speculatively here.

**Verified**: `yq` (present on this machine) confirms all three touched
YAML files still parse correctly after every edit. No local script covers
GitHub Actions semantics (they only actually run on GitHub's own runners) —
this phase's real verification is a green run there, still pending since
these commits haven't been pushed yet.

8 commits, each independently revertable: checkout, cache, artifact pair,
docker family, vercel-action, setup-java+setup-clojure, the set-output
bugfix.

---

## Phase B — Backend JVM-only low-risk bumps (IN PROGRESS)

Batches landed so far, verified per guardrail 5 (JVM-only → `verify-backend.sh`
equivalent — `npm run server:test`; browser-reachable → full shadow-rebuild +
`playwright-boot-check.mjs` cycle):

- **`com.taoensso/sente` removed** (95b44b44) — the only grep hit was
  "repre**sente**d", a false positive. Athens implements its own WS protocol
  directly over http-kit; nothing depended on Sente. `clojure -Stree`
  confirmed no transitive need either.
- **`component` 1.0.0→1.2.0 + `component.repl` 0.2.0→1.0.0** (8ac28fca) —
  verified with a real `(go)`/`(reset)` cycle, not just the test suite
  (component's dev-loop behavior isn't exercised by `cognitect.test-runner`).
  Found and isolated an unrelated pre-existing bug while doing this: `(go)`
  crashes with a `NoSuchMethodError` on `sun.misc.Unsafe.ensureClassInitialized`
  while loading `nextjournal.clerk.hashing` — reproduced identically on both
  old and new `component`/`component.repl` versions via a controlled
  revert-and-retest, so it's a GraalVM-Truffle/clerk incompatibility in this
  sandboxed JVM, unrelated to this bump. See Serena memory
  `modernization/dev-repl-clerk-truffle-broken`.
- **`http-kit` 2.5.3→2.8.1 + `ring/ring-core` 1.9.5→1.15.5** (cde51fd7) —
  verified against a real socket (Java `HttpClient`/`WebSocket`), not a mocked
  channel: a garbage-input test and a full valid `:presence/hello` handshake.
  Positive side effect observed: http-kit 2.8.1 runs connection handling on
  real Java virtual threads (`[virtual-N]` thread names in logs), vs. 2.5.3's
  traditional thread-pool model.
- **`logback-classic` 1.5.18→1.6.1** (d12f1d4c) — `clojure -Stree` confirmed
  `slf4j-api`'s transitive resolution is still sane.
- **`data.json` 2.5.1→2.5.2, `tools.cli` 1.1.230→1.4.256, `tools.logging`
  1.3.0→1.3.1, `cljc.java-time` 0.1.9→0.1.22** (7bfc334a) — also completed a
  rename the old modernization pass's plan claimed was already done but
  wasn't: `cljc.java-time/cljc.java-time` (Clojars now reports "RENAMED") →
  `com.widdindustries/cljc.java-time`. **This batch was mis-scoped**: it was
  bundled with three genuinely backend-only libs and treated as "low risk,"
  but `cljc.java-time` is actually browser-reachable (`athens.lib.dates.core` is
  `.cljc`, compiled into the `:app` bundle) and was never run through the
  required full shadow-rebuild+playwright cycle at the time. That gap was
  caught later, see below — a direct instance of the exact guardrail-5
  scenario the plan exists to prevent, and a reminder that "one JVM-only
  bump in a batch" doesn't make the whole batch JVM-only.
- **`flow-storm-{dbg,inst}` 3.0.231→3.7.5, `simpleclient_hotspot` 0.12.0→0.16.0**
  (497ebcb4) — flow-storm verified via `clojure -X:flowstorm`; it got past
  class-loading and JVM startup before failing on "Unable to open DISPLAY",
  a pre-existing headless-sandbox GUI limitation (JavaFX needs X11), not a
  bump regression. `iapetos` (which wraps the old `io.prometheus.client`
  API family, not the new `io.prometheus.metrics.*` rewrite) stays as-is;
  confirmed `simpleclient_hotspot` 0.16.0 is the final release of that old,
  compatible line via Maven Central's full version list, so it's genuinely
  current for this pass without needing a written exception.

**Real finding, caught during the final B.2 batch's required browser
verification**: bumping `cljc.java-time` to 0.1.22 (above) broke app boot
entirely — `java.time.js:51` (`OffsetTime.prototype` on `undefined`) and a
cascade of downstream failures in `tick.core`, `time_literals`, and
`athens.lib.dates.core`. Root cause, confirmed by inspecting the compiled shim and
the installed npm package directly: `cljc.java-time` 0.1.22 expects
`OffsetDateTime`/`OffsetTime` from `@js-joda/core`, but `package.json` still
pinned `@js-joda/core` at `1.12.0` — those classes don't exist until much
later js-joda majors (npm's current latest is `6.1.0`). This is the *same*
failure mode the plan's Context section already diagnosed for shadow-cljs
(a Maven-side bump landing without its required npm-side peer bump), just
hitting a different library pair. Confirmed via a controlled
revert-and-retest (reverting only `cljc.java-time` to 0.1.9 with everything
else held constant made the errors disappear) before touching anything,
per this session's own established practice for isolating root causes.

Fix: bumped `@js-joda/core` 1.12.0→6.1.0 and `@js-joda/timezone` 2.2.0→2.25.2
(commit c6c5a206). `@js-joda/locale_en-us` was **deliberately left at its
original `3.1.1`**, after two dead ends worth recording so Phase J doesn't
re-walk them:

- Tried `5.2.0` first (npm's latest) — that major split `Locale` out into a
  separate `@js-joda/locale` peer package; `@js-joda/locale_en-us`'s own
  module becomes side-effect-only (empty exports), so `tick.locale-en-us`'s
  `(js/goog.exportSymbol "JSJodaLocale" js-joda-locale)` no longer carries a
  `Locale` property, and `tick.core/formatter`'s default-locale lookup fails
  with `"Locale is nil"`. `tick/tick` is at `1.0.1` on Clojars — confirmed
  that *is* current, no upstream tick fix exists for the new shape. Chasing
  this further would have meant pulling in `@js-joda/locale` +its own peers
  `cldrjs`/`cldr-data` (neither previously a dependency, ~300MB of CLDR JSON
  fetched from GitHub, and flaky in this sandbox's network - one attempt hit
  `ETIMEDOUT` mid-download).
- Tried `4.15.3` next (the last release before the `Locale`-split, confirmed
  via `npm view @js-joda/locale_en-us@<version> peerDependencies` across the
  version range) — avoids the split, `Locale.US` resolves fine in a plain
  Node `require()` check, but shadow-cljs 2.28.23's npm/JS interop doesn't
  survive this build's bundled Cldr shim intact: `TypeError: Cldr.load is
  not a function` at runtime, even though the same code works in Node
  directly. Real toolchain limitation (shadow-cljs's CommonJS-interop
  handling of this particular UMD bundle), not a version-picking mistake -
  worth re-testing once Phase D lands shadow-cljs 3.4.11, since that's a
  plausible fix for the same class of npm-interop issue ClojureScript hit
  (see below).
- `3.1.1` (unchanged) needs neither split package: confirmed compatible with
  `@js-joda/core` 6.1.0 by a clean 3x `playwright-boot-check.mjs` run
  matching the pre-existing error baseline exactly. This is the one that
  shipped.

This turned into pulling forward a small piece of Phase J's `@js-joda/*`
item (only `core`+`timezone`, not `locale_en-us`) because it was a hard
prerequisite for the Phase B Maven bump, not a nice-to-have — noted here so
Phase J's own pass doesn't duplicate this investigation.

Also landed in this batch, each its own commit and each independently
verified with the same full cycle (backend suite, shadow rebuild, 3x
playwright boot-check against the established baseline):
`org.clojure/clojure` 1.11.1→1.12.5 (d4bbe6eb), `instaparse/instaparse`
1.4.10→1.5.0 (52cef823), `com.rpl/specter` 1.1.3→1.1.6 (e799a363).
`org.clojure/clojurescript` was **not** bumped alongside `clojure` as
originally planned — see the `clojurescript`/shadow-cljs finding below.
No manual interactive UI pass was possible for any of these: the isolated
backend's login screen never gets past auth in this environment (a
pre-existing condition, not investigated as part of this batch), so
`playwright-boot-check.mjs`'s console/page-error comparison against the
established baseline is the verification that was actually done.

**Second real finding, same batch**: attempting `org.clojure/clojurescript`
1.11.60→1.12.145 alongside the `clojure` bump broke `shadow-cljs watch`
immediately, before any app code compiled -
`NoSuchFieldError: com.google.javascript.rhino.Node$Prop PARSE_RESULTS`.
`clojure -Stree | grep -i closure` showed why: ClojureScript 1.12.145 pulls
a newer `google-closure-library` → `com.google.javascript/closure-compiler
v20250820`, colliding on the classpath with `thheller/shadow-cljs`
2.28.23's own pinned `closure-compiler-unshaded v20240317` - two Closure
Compiler builds, ~14 months apart, both defining the same class. This is
exactly why the plan sequences Phase D (shadow-cljs → 3.4.11) before any
ClojureScript version change; found here a phase earlier than planned, via
a real crash instead of foresight, which confirms the ordering was right.
Reverted `clojurescript` back to `1.11.60`; it now moves to land together
with Phase D. See Serena memory
`modernization/clojurescript-needs-shadow-cljs-3x`.

Phase B is now **done** — every item planned for it has landed with its
required verification. Next up: Phase D (shadow-cljs 3.4.11), which also
picks up the deferred ClojureScript bump and the parked Phase C (nrepl)
work depends on.

---

## Phase D — shadow-cljs 2.28.23 → 3.4.11, ClojureScript → 1.12.145 (DONE, 2026-08-01)

Fixed the exact half-applied npm/JVM pairing the plan's Context section
already named as a first-pass failure mode: `deps.edn`'s Maven coordinate
had reached `2.28.23` but `package.json`'s npm `"shadow-cljs"` was still
`2.19.5` — 9 minor versions behind, frozen since the original 2022-era
pass. Bumped together in one commit (e22240f9), along with the
ClojureScript bump deferred from Phase B (its Closure Compiler classpath
collision with shadow-cljs 2.28.23 is exactly what Phase D exists to fix —
`clojure -Stree | grep -i closure` now resolves to a single version,
`v20250820`, confirming it).

Prerequisites checked before touching anything: Java version (shadow-cljs
3.x's Closure Compiler bump needs 21+; this machine runs 25, fine) and
`shadow-cljs.edn`'s config against the full 2.28→3.4 changelog span
(fetched from the project's own `CHANGELOG.md`, not assumed) — already
uses `:npm-deps {:install false}` (manual install), so v3.4.1's removal of
automatic npm-deps installation doesn't apply here; `:http-root`/
`:http-port` under `:devtools` are stable public API across v3.4.0's
internal undertow→shadow-http swap.

Verified: backend suite green, full rebuild clean (1892 files; 3 new but
benign `:undeclared-var` warnings confined to ClojureScript's own
`cljs/analyzer/api.cljc`, not Athens source), 3x `playwright-boot-check.mjs`
matching the established baseline exactly, and — critically for unblocking
Phase C — shadow-cljs's own embedded nREPL confirmed with an actual live
eval over a raw bencode socket (`(+ 1 2 3)` → `6`), not just "port is
open."

**Real, separate finding surfaced while attempting the plan's "full
test/e2e suite" verification step**: the e2e boot test has nothing to do
with this bump and fails for an unrelated, pre-existing reason. The
password-login feature (`AUTH_DESIGN.md` Stages 2–5, all landed on this
branch *before* any modernization-plan work started —
`e3508bba`..`90b9e020`) changed app boot to require an authenticated user
session. Neither `test/e2e`'s Playwright fixtures nor this session's own
`isolated-backend.sh`-based verification flow create or log in a user, so
the nav selector (`[aria-label="Show navigation"]`) never appears — every
`playwright-boot-check.mjs` run throughout Phase B and D hit this same
401-then-no-nav pattern, confirmed unchanged across every dependency
combination tested (including a fully-reverted baseline). The `e2e` job in
`.github/workflows/build.yml` is currently enabled, not commented out, so
this has very likely been silently red on every CI push since Stage 5
(`0e47e627`) landed. Out of scope to fix as part of dependency
modernization, but a real, user-facing gap worth separate attention — see
Serena memory `modernization/e2e-broken-since-auth-feature`.

Given that, **the practical verification bar used for this phase (and
going forward until the e2e/auth gap is addressed) is "zero new
console/page errors vs. the established pre-existing baseline,"** not the
plan's literal "nav appears" bar — the latter is currently unreachable for
*any* commit on this branch, not just ones touched by this pass.

**Update, same session: fixed, not just documented** (35c58d9c). Asked to
actually fix the test flow rather than leave it as a written exception.
Both `test/e2e/utils.ts`'s `waitForBoot` and
`scripts/playwright-boot-check.mjs` now call `POST /auth/bootstrap` (fresh
backend) or `POST /auth/login` (a backend already bootstrapped by an
earlier spec/run) via `page.request` before navigating — sets the session
cookie ahead of time so the boot-time `/auth/session` check succeeds
immediately, rather than driving the login form's UI (this is test setup,
not the thing under test). Full `test/e2e` suite now genuinely green (11
passed, 1 flaky-but-passed-on-retry — a pre-existing resource-contention
timing issue already documented in `playwright.config.ts`'s own comments,
unrelated to auth), and `playwright-boot-check.mjs` reports `navAppeared:
true` for real across repeated runs. **The plan's literal verification bar
is reachable again from here on — no more error-count-vs-baseline
workaround needed for Phase E onward.** See Serena memory
`modernization/e2e-broken-since-auth-feature` (updated in place to reflect
the fix).

---

## Phase C — nrepl / cider-nrepl root-cause (DONE, 2026-08-01)

Re-attempted the exact bump the old pass tried and reverted:
`nrepl/nrepl` 1.3.1→1.7.0, `cider/cider-nrepl` 0.50.2→0.62.2 (both current
latest, re-verified via Clojars at execution time) — this time against
shadow-cljs 3.4.11 instead of 2.28.23, per the plan's working hypothesis
that shadow-cljs's own vendored nREPL-adjacent code was the actual site
of the old incompatibility.

**The old crash (`ArityException: wrap-describe`) is gone.** Confirmed via
a full `shadow-rebuild.sh` + a real live eval over a raw bencode socket
against shadow-cljs's embedded nREPL (port 8777): `(+ 1 2 3)` → `6`,
clean `status: done`. The hypothesis was right — whatever API shape
shadow-cljs 2.28.23's vendored nREPL/cider code assumed, 3.4.11 no longer
conflicts with current nrepl/cider-nrepl.

**New (harmless) finding**: cider-nrepl 0.62.2 logs a block of `WARNING:
Middleware #'cider.piggieback/wrap-cljs-repl is required by ... but is
not present in middleware list` lines at nREPL startup — confirmed absent
at the old 0.50.2/1.3.1 pair via a controlled revert-and-retest, so this
is genuinely new middleware in 0.62.2 that assumes piggieback might be
present. shadow-cljs doesn't use piggieback at all (it bridges the CLJS
REPL its own way, via `(shadow/repl :app)`-style tooling, not
`cider.piggieback/wrap-cljs-repl`), so this is an informational mismatch
between cider-nrepl's generic assumptions and shadow-cljs's own approach
— not a functional regression; the live eval above proves the basic
protocol still works fully. Left as-is rather than chased further, since
there's no piggieback dependency to add here (shadow-cljs's whole point is
not needing it) and no error, just log noise on connect.

Verified: shadow-cljs's own embedded nREPL (above) and the backend's
separate, optional nREPL component (`isolated-backend.sh`'s
`CONFIG_EDN`-driven `:nrepl {:port ...}`, `src/clj/athens/self_hosted/
components/nrepl.clj`) both confirmed reachable with the new versions.

One commit. Phase C is done — the two phases the old pass never actually
resolved (shadow-cljs staying stale, nrepl/cider-nrepl reverted after one
failed attempt) are both genuinely fixed now, in the right order.

---

## Phase E — replace posh, bump datascript (DONE, 2026-08-01)

The other hard item the old plan flagged and never actually did (unlike
Fluree's documented-with-reasons deferral, posh had no such write-up —
it was just quietly never touched). `denistakeda/posh`: 3 versions ever
published, last release 2020, antq can't resolve a version tag —
confirmed dead. Exactly one file used it, `src/cljs/athens/reactive.cljs`
(its own docstring already said no other namespace should import it
directly) — a 4-function surface (`p/posh!`, `p/get-posh-atom`, `p/pull`,
`p/q`).

**Replacement**: `datascript.core/listen!` (one global tx-report-count
ratom, bumped on every transaction) + `reagent.core/track` (a real
Reagent public API — args-keyed caching via a stable function reference,
reactive when deref'd inside a render context, auto-disposed when
unreferenced) instead of hand-rolling a cache. Full design and rationale
in the file's own docstring and Serena memory
`modernization/posh-replacement-design`. `pull`/`q` kept the exact same
call signatures posh's `p/pull`/`p/q` had, so every one of the file's own
~13 call sites only needed a namespace-local rename, no logic changes.

**Verification, in increasing order of rigor**: backend suite + clean
shadow-cljs rebuild first (cheap, fast signal). Then the full `test/e2e`
suite — real coverage here since it already exercises page/block
creation, indent/outdent, undo/redo, context menu, and left sidebar, all
of which render through `reactive.cljs`. Hit real flakiness across
several full-suite runs (`delete-doesnt-merge`, `left-sidebar`,
`undo-input`, `block-context-menu`, `athena-navigation` each failed at
least once, never the same set twice) — every single one passed cleanly
on isolated re-run (3-5x each), and the *set* of failing tests changing
randomly between runs is itself diagnostic of this shared, heavily-loaded
machine's resource contention (confirmed via `free -h`: swap
chronically near-exhausted, k3s/prometheus/gnome-shell/a separate Fluree
JVM all competing for the same 31GB), not a logic regression — exactly
the caveat `playwright.config.ts`'s own comments already document.

**Went one step further for undo specifically**, since guardrail 6's
"re-run in isolation" bar felt too easy to satisfy for something this
timing-sensitive (add-then-remove is exactly the class of bug the old
pass's datascript/posh incident was). Wrote a standalone Playwright
script driving the exact undo interaction against a fresh, uniquely-titled
page each run (an early version reused one page title across runs and
produced a false "multiple elements matched" failure that was a bug in
*that script*, not the app — worth remembering), polling up to 30s
instead of trusting the test's default timeout. 5/5 clean runs, removal
reflected in 600-800ms every time. This is a materially stronger claim
than "passed in isolation" — it confirms the rewrite's reactivity is
genuinely correct under real load, not just usually-fast-enough.

**A rejected verification approach, worth recording so it isn't retried**:
tried to A/B this rewrite against real posh as a control (restored the
pre-rewrite `reactive.cljs` and `denistakeda/posh`/`datascript-transit`
in `deps.edn`, kept shadow-cljs 3.4.11/clojurescript 1.12.145 as-is).
Invalid control — posh doesn't build/run against today's toolchain at
all (the backend never even came up, `/auth/bootstrap` 404'd
immediately, never reaching the undo code path). Confirms posh was
already fully dead weight independent of this rewrite; there's no valid
way to A/B against it on the current toolchain.

Bumped `datascript/datascript` 1.3.10 → 1.7.8 last, once the rewrite was
independently verified on the old version (isolates which change is
responsible for what, per this session's established practice). The two
prior tx-validation fixes the old plan's notes mention
(`atomic.cljc`/`position.cljc`'s nil-parent-uid guard) are still present
in the code and remain valid — nothing about the bump required touching
them.

Three commits, matching the plan's own suggested split: the rewrite
alone (`7f898ae3`), the `posh`/`datascript-transit` removal
(`5354584a`), the `datascript` bump (`e9f5989c`).

---

## Phase F — React 18→19, Reagent 1.3→2.0 (DONE modulo one known cosmetic issue, 2026-08-01)

The hardest phase so far, and the one that most validated the plan's own
warning ("createRoot's batching/flushSync differences change exactly the
class of timing assumption bug" the old pass's boot-race lived in). Six
commits, roughly in the order things were found:

1. **`49a7f6fb`** — React 19.2.8, Reagent 2.0.1, `day8.re-frame/re-frame-10x`
   1.5.0→1.12.3 (pulled forward as a hard prerequisite — its vendored old
   Reagent build called legacy `react-dom.render`, removed in React 19,
   crashing on boot until bumped). `metosin/komponentit` removed.
2. **`e6f55b12`** — `core.cljs`'s `reagent.dom/render` → `reagent.dom.client`'s
   `create-root`/`render` (Reagent 2.0's documented migration path).
3. **`57831d9e`** — `graph.cljs`'s `reagent.dom/dom-node` (wraps
   `findDOMNode`, removed entirely in React 19) replaced with a plain
   `:ref` callback on a wrapping `:div`.
4. **`a76f8089`** — `komponentit.autosize/textarea` (called `findDOMNode`
   internally, same removal) replaced with the actively-maintained npm
   `react-textarea-autosize` (8.5.9, explicit React 19 support) via a new
   `athens.autosize` wrapper — checked upstream first per explicit
   instruction before reimplementing (no fork/patch of komponentit
   exists; a hand-rolled local copy was tried and worked, but depending
   on a maintained library is less surface for this codebase to own).
5. **`749720aa`** — a real, independent bug found along the way: several
   `for` loops rendering block-el lists keyed on `(:db/id child)`, but
   the pull patterns feeding them never request `:db/id` — every
   sibling's key was `nil`. Switched to `:block/uid`.
6. **`2f1f41ae`** + **`69a354eb`** — see below.

**The real story of this phase**: after the above, `playwright-boot-check.mjs`
was clean (0 errors, `navAppeared: true`, 3/3) — better than the
established baseline, since React 19 doesn't emit the old React-18
`createRoot`-deprecation console warnings. But the full `test/e2e` suite
kept hitting a genuinely reproducible failure in `delete-doesnt-merge.spec.ts`
(a click landing on the wrong element because a stale textarea was still
in the DOM). Chased three plausible, well-reasoned hypotheses in turn —
each investigated properly, each a real independent improvement, **none
of which was the actual root cause**:

- **`:editing/focus`'s timing** (`2f1f41ae`) — raw `document.querySelector`
  wrapped in a blind 100ms `setTimeout`, replaced with a synchronous
  lookup against a registry of mounted textareas (in `athens.autosize`,
  populated by each one's own `:ref`), retrying on `requestAnimationFrame`
  only if genuinely not yet mounted. More correct regardless — but the
  stuck-textarea symptom persisted unchanged.
- **The `:db/id` key bug** (`749720aa`, above) — confirmed real via
  Reagent's own "Every element in a seq should have a unique :key"
  warning with the exact offending vectors logged, and fixing it *did*
  eliminate that warning — but the stuck-textarea symptom still
  persisted unchanged.
- **React.memo bailing out `:f>` components** — tested directly by
  forcing `reagent.impl.util/*always-update*` to `true` globally (a real,
  if unofficial, escape hatch in Reagent's own source). Symptom
  persisted unchanged (and introduced its own new breakage). Ruled out
  definitively, not just deprioritized.

Each hypothesis was tested by actually reproducing the bug (a standalone
Playwright script driving the exact `delete-doesnt-merge.spec.ts` sequence
against an isolated backend, not just re-running the full suite), which
is what made "unchanged" a confident conclusion each time rather than a
guess.

**What actually broke it**: querying DataScript directly over the
shadow-cljs nREPL bridge (not just watching the DOM) after the repro
sequence showed the real problem was one level down — *DataScript itself*
had duplicate or missing entities for the same intended block, not just a
stale render. Root cause: `athens.events/transact-async-flow` (backing
`:indent`, `:unindent`, `:enter/split-block`, and most single-block
editing operations) built its `async-flow-fx` rules matching
`:success-resolve-forward-transact`/`:fail-resolve-forward-transact` by
*bare event name*, with a *static, per-operation-type* `:id`/`:db-path`.
Two same-type operations in flight together (e.g. typing across two
blocks quickly) shared both the flow-tracking slot and the "am I done"
predicate, so the first one's resolution satisfied *both* flows — the
exact failure class as the *original* modernization pass's boot-time
async-flow-fx race, just triggered by rapid editing instead of a
concurrent boot dispatch, and almost certainly pre-existing (nothing
about the trigger is React-19-specific) but exposed as a frequent,
reproducible bug here because React 19/Reagent 2.0's different effect
timing changed how close together rapid dispatches land in practice.

Fixed (`69a354eb`) by giving each flow instance a unique `:id`/`:db-path`
keyed on the triggering event's own `:event/id`, and matching resolution
via a predicate function (`day8.re-frame.forward-events-fx/as-callback-pred`
supports this directly) on `:event/id` specifically — not whole-event
equality, which was tried first and *silently broke every block
creation* (the success-dispatch, which includes focusing the new block,
never fired) because `:resolve-transact-forward` mutates its `event`
binding via `add-presence` before dispatching success/fail, so the
dispatched value is never `=` to the pre-mutation event a flow was built
from. Only `:event/id` survives that mutation — caught by testing
against a live backend, not by a clean compile, which said nothing about
this.

**Verified**: backend suite green; direct DataScript query after the full
repro sequence now shows exactly 4 unique entities for 4 intended blocks
— zero loss, zero duplication; full `test/e2e` suite green modulo this
machine's already-documented resource-contention flakiness (isolated
re-runs clean, per guardrail 6).

**One known issue remains, deliberately not blocking this phase**: after
`:up`/`:down` block-to-block navigation specifically (which dispatches
`:editing/uid` directly and never touches `async-flow` at all — a
structurally different code path from everything above), a block's
textarea can be observed staying rendered instead of reverting to a span,
even though `:editing/uid` itself is correct and no data is affected —
purely cosmetic, not the severe bug this phase's real fix addresses. Root
cause not found despite the investigation above ruling out three strong
candidates. Documented in Serena memory
`modernization/async-flow-fx-event-name-matching` for whoever picks this
up next.

`:indent/multi`/`:unindent/multi` still use the old bare-keyword
matching (`wait-for-rft-any-event`) — their `:first-dispatch`
(`:drop-multi/sibling`) builds its own event internally, so there's
nothing to key on without threading the atomic-op through from the
caller. Narrower, less-hot path (multi-select drag), not part of the
confirmed repro.

---

## Phase G: Chakra UI v2 → v3 (in progress)

Scoping (an earlier pass in this same phase) found the codemod useless
for Athens's real usage (60 transforms, only `menu` matched anything,
and that threw), confirmed v3 needs no Panda-CSS build step for basic
runtime operation (`createSystem`/`defineConfig` are pure JS, no
codegen required), and estimated the component-recipe conversion alone
at ~720 lines. User chose to proceed in-session anyway rather than
deferring to a dedicated session. This entry covers everything from
that decision through to a clean boot.

**Sequencing that actually worked**: theme.js rewrite first (token
shape change, `createSystem`/`defineConfig` replacing `extendTheme`,
component recipes explicitly deferred — see the comment block at the
top of `theme.js`), then `views.cljs`/`util.cljs` for the app shell
(`ChakraProvider`'s `theme`→`value` prop, the toast API), then a build
→ boot-check → fix-next-crash loop repeated roughly twenty times until
`scripts/playwright-boot-check.mjs <url> 5` came back clean. Each crash
surfaced exactly one more component tree that was previously reachable
without visiting a v3-incompatible code path — the loop only terminates
when nothing left in the *default, unauthenticated-free, feature-flags-off*
boot path is broken; anything gated behind a feature flag that defaults
off (`:tasks`, `:properties`, `:cover-photo`) or behind user interaction
(right-click menus, popovers) is **not** exercised by this and is called
out explicitly below as still using v2 APIs.

### Real, non-obvious build blockers (not just API renames)

1. **Closure Compiler can't transpile private class fields** — a
   transitive dep of Chakra v3 itself: `@ark-ui/react` (pulled in for
   every Chakra v3 install, whether or not date/calendar components are
   used) depends on `@internationalized/date`, whose
   `dist/private/CalendarDate.cjs` declares `#type;` — a bare, never-read
   private class field used purely as a TypeScript nominal-typing brand
   (see the class's own comment: "prevents TypeScript from allowing other
   types with the same fields to match"). Google Closure Compiler
   (bundled with shadow-cljs 3.4.11) has a known, long-standing gap in
   private-class-field down-leveling support and fails with
   "Transpilation of 'private class properties' is not yet implemented."
   Confirmed the field is functionally inert (never referenced via
   `this.#type` anywhere in the file) and patched it out — same fix in
   both `.cjs` and `.mjs` — via `patch-package` (`patches/@internationalized+date+3.12.2.patch`,
   `postinstall: patch-package` added to `package.json`), so the fix
   survives `yarn install`. Not an Athens-code problem at all; purely a
   toolchain gap hit by one specific upstream file.

2. **`babel-plugin-styled-components`'s `cssProp` feature collides with
   Chakra v3's own `css` prop.** Renaming every `sx=` prop to `css=`
   across `src/js/components` (v3 dropped `sx` entirely, `css` is its
   replacement — Panda-CSS's escape hatch) triggered a *new* build
   failure: `required JS dependency "styled-components" is not
   available`. Root cause: `babel-plugin-styled-components` ships a
   `cssProp` transform (on by default) that intercepts *any* `css={...}`
   JSX prop on *any* element — not just its own `styled(...)` components
   — and rewrites it into a `styled-components` import. `styled-components`
   was never a real dependency here (the plugin is kept only for its
   `displayName`/`componentId` debug output); fixed by passing
   `{cssProp: false}` in `babel.config.js`. This would have been
   invisible before the `sx`→`css` rename since `sx` isn't a name the
   plugin recognizes.

3. **A pure re-export of an imported binding crashes Closure Compiler
   outright** (not a warning, a hard `IllegalStateException` inside
   `Es6RewriteModules.createExportsObject`, unrelated to Athens's own
   code path). Triggered by `export { rawSemanticColors } from
   '...'`-shaped code (a local `const` assigned to an imported name, then
   `export`ed) in `theme.js`. Worked around by not doing that — moved
   the actual raw-token data to a new shared file
   (`src/js/components/theme/rawSemanticTokens.ts`) that both `theme.js`
   and any TSX consumer import directly, rather than round-tripping
   through a re-export. Also incidentally the fix for the next item.

4. **A TSX file cannot `import` anything outside `src/js/components/`,
   even via a correct relative path.** `EmojiPicker.tsx` needed the raw
   `{default, _dark}` color/shadow data from `theme.js`
   (`src/js/theme/theme.js`), which sits *outside* the directory Babel's
   `yarn components` step compiles (`babel ./src/js/components/
   --out-dir ./src/gen/components/`). Babel does not rewrite relative
   import paths for the directory shift between source and output tree,
   so a source-tree-correct `../../theme/theme` import resolves to the
   wrong location once compiled (`shadow-cljs` then reports `Module not
   provided: module$theme$theme`). No existing TSX file had ever needed
   to reach outside `src/js/components/` before Phase G, so this had no
   precedent in the codebase. Fixed structurally, not with a path hack:
   moved the shared raw-token data into
   `src/js/components/theme/rawSemanticTokens.ts` (inside the tree Babel
   actually compiles), and had `theme.js` import *from* there instead of
   defining it inline — reversing which file is the "owner" of the data.
   Any future TSX component that needs theme data reaches into the same
   file; `theme.js` re-derives its `{value: ...}`-wrapped v3 tokens from
   it as before.

### The systematic v2→v3 API surface (what actually broke, file by file)

Confirmed via runtime introspection each time, not docs (`node -e
"const c = require('@chakra-ui/react'); console.log(typeof c.X,
c.X?.$$typeof)"` — a plain object with no `$$typeof` is a compound
*namespace*, not a renderable component; `Symbol(react.forward_ref)` or
`typeof === 'function'` is real and usable directly):

- **Flat multi-part components became `Namespace.Part` compound APIs**:
  `Modal`→`Dialog.Root/.Backdrop/.Positioner/.Content/.Header/.Body/.Footer/.CloseTrigger`;
  `AlertDialog`→`Dialog` with `role="alertdialog"` (folded into the same
  component, `leastDestructiveRef` (a ref object) →`initialFocusEl` (a
  `() => element` getter, see `@zag-js/dialog`'s `DialogProps`));
  `Menu`→`Menu.Root/.Trigger/.Positioner/.Content/.Item/.ItemGroup/.ItemGroupLabel/.Separator`
  (v2's render-prop `<Menu>{({isOpen}) => ...}</Menu>` form for reading
  open state has no replacement — dropped, trigger just uses its default
  appearance); `Popover`→`PopoverRoot/PopoverPositioner` (but
  `PopoverTrigger`/`PopoverContent`/`PopoverBody`/etc. are *still* real
  standalone exports, only the root+positioner moved);
  `Tooltip`→`Tooltip.Root/.Trigger/.Positioner/.Content/.Arrow`;
  `Avatar`→`Avatar.Root/.Fallback/.Image/.Icon` (`AvatarGroup` alone is
  unchanged); `FormControl`/`FormLabel`/`FormHelperText`/`FormErrorMessage`→`Field.Root/.Label/.HelperText/.ErrorText`;
  `Collapse`→`Collapsible.Root/.Content`.
- **Some flat names are namespace-broken but their *sibling* legacy
  exports still work standalone** — a real trap, not a consistent rule:
  `Breadcrumb` (root) is a broken namespace but `BreadcrumbItem`/`BreadcrumbLink`
  are still real components (only `Breadcrumb`→`BreadcrumbRoot` needed);
  same for `Alert`→`Alert.Root` while `AlertTitle`/`AlertDescription`
  work standalone (v3 actually made these compound too, see
  `Container.tsx`); `MenuItem` is still a real standalone export even
  though `Menu`/`MenuButton`/`MenuList`/`MenuGroup`/`MenuDivider` are not.
- **Renamed, not restructured**: `Divider`→`Separator`;
  `useMergeRefs`→`mergeRefs` (no longer a hook, a plain function —
  harmless to call every render since ref identities are stable);
  `colorScheme`→`colorPalette`; `isActive`/`isDisabled`/`isRequired`/`isOpen`
  boolean props →`data-active` (styling only — the `active` CSS
  condition is defined as `&:is(:active, [data-active])`, so
  `data-active` is a real, not just cosmetic, substitute) /`disabled`/`required`/`open`;
  `spacing`→`gap` on `Stack`/`VStack`/`HStack`; `leftIcon`/`rightIcon`/`icon`
  props → pass the icon as a JSX child instead; `sx`→`css`.
- **Removed outright, no direct replacement**: `useColorMode` (see
  below), `useToast`/`createStandaloneToast` (see below),
  `useOutsideClick` (replaced inline in `Autocomplete.tsx` with a plain
  `document.addEventListener('mousedown', ...)` effect — same logic the
  old hook ran internally), `useTheme` (no more render-time hook access
  to the full resolved theme object — use `useToken(scale, [token])`
  for specific values instead, or the raw-shape data files above for
  values needed entirely outside Chakra's render/style-prop system).

### `useColorMode` removal: how dark/light actually resolves now

v3 has no Chakra-internal color-mode React state or context at all.
`_dark`/`_light` semantic-token conditions resolve from a **plain CSS
class**, not JS: `defaultConfig.conditions.dark` is literally `".dark
&, .dark .chakra-theme:not(.light) &"` and `.light` is `":root &, .light
&"` (confirmed by reading the resolved `defaultConfig` object directly,
not docs). Athens already had its own independent dark/light source of
truth (`athens.util/app-classes` and `switch-body-classes`, toggling
`is-theme-dark`/`is-theme-light` on `document.body`) — fixed by having
those same two functions *also* toggle Chakra's expected `.dark`/`.light`
classes on the same element, via a small
`theme-class->color-mode-class` lookup, rather than replacing Athens's
own class system. `AppToolbar.tsx`'s old `useEffect` that called
`toggleColorMode()` to keep Chakra's internal state in sync with
Athens's is now dead code (there's no Chakra state left to sync) and was
deleted outright, not ported. `EmojiPicker.tsx`'s color-mode read (for
manually setting `<emoji-picker>` CSS custom properties — a real DOM
custom element outside Chakra's styling system entirely) now reads
`document.body.classList.contains('dark')` directly at render time —
not reactive to a live theme toggle without some other re-render
triggering it, an accepted minor gap given the picker is never open
during a toggle in practice.

### Toast: `createStandaloneToast()` → `createToaster()` + `<Toaster>`

v3 splits what was one call (`createStandaloneToast()`, returning a
`{ToastContainer, toast}` pair) into a persistent store
(`createToaster(options)`, holding `placement` etc.) plus a separate
`<Toaster toaster={store}/>` component that actually renders it — and
critically, **the `<Toaster>` component needs a `ChakraProvider`
ancestor** (it reads Chakra's system context internally for its
recipe), unlike v2 where `ToastContainer` was deliberately rendered
*outside* `ChakraProvider` in `views.cljs` so toasts worked even before
the provider tree mounted. Moved `[ToastContainer]` inside
`ChakraProvider` in `views.cljs`; the "works before mount" property is
preserved anyway because the *store* (`athens.util/toaster`, now
sourced from the new shared `src/js/components/utils/toaster.ts` so
both the CLJS layer and any TSX component — `AppToolbar.tsx`'s "Comments
hidden/shown" message — can dispatch to the exact same instance) is a
plain JS object independent of React; only the *rendering* needs the
provider. Field rename `status`→`type` on individual toast options
(kept as a compatibility shim in `athens.util/toast` so none of the ~10
existing call sites needed touching) plus a real semantic loss: v3's
toast `Options` has no per-toast `position` override (`placement` is
fixed once, at `createToaster` construction) — `AppToolbar.tsx`'s
"Comments hidden/shown" toast used to appear top-right specifically and
now appears wherever the shared toaster is configured (bottom); a real,
accepted, minor visual regression, not a bug.

### Two new shared wrapper components (not deferred, needed for boot)

Both follow the same shape as the toast shim above — preserve the old
v2 call site so existing/future call sites don't need their own
compound-API rewrite:

- **`src/js/components/utils/SimpleTooltip.tsx`**: `<SimpleTooltip
  label={...} isOpen? hasArrow? placement?>{child}</SimpleTooltip>`,
  built on `Tooltip.Root/.Trigger(asChild)/.Positioner/.Content/.Arrow`.
  Used everywhere the old flat `<Tooltip label=...>` was (7 files).
- **`src/js/components/utils/SimpleAvatar.tsx`**: `<SimpleAvatar
  name={...} bg={...} .../>`, built on `Avatar.Root >
  Avatar.Fallback name={name}`. Every real usage in this codebase only
  ever passed `name`/`bg`/`size` (initials-only, no image `src`
  anywhere), so this is a safe universal substitute — imported directly
  in CLJS call sites, or aliased `import { SimpleAvatar as Avatar }`
  in TSX files that already had many `<Avatar>` call sites, to keep
  the diff minimal.

### Verification

`scripts/shadow-rebuild.sh app 240` clean (3211 files compiled, 3
pre-existing unrelated nREPL middleware warnings only), then
`scripts/playwright-boot-check.mjs <url> 5` against a real (non-mocked)
`scripts/isolated-backend.sh` instance, fresh-bootstrapped account, 5/5
clean runs (a `net::ERR_NETWORK_CHANGED` on one earlier run reproduced
as a one-off and did not recur across 5 fresh attempts — an environment
flake, not a regression, per guardrail 6). Debugging technique worth
keeping: Playwright's `msg.text()` on a React error `console.error`
returns literal `%o`/`%s` format-string placeholders, not the
substituted values — the actual component name is genuinely not
recoverable that way for these specific error calls. What did work:
reading `document.body.innerText`/a full-page screenshot after boot to
see *which* `ErrorBoundary` fallback rendered (Chakra's own recipe
default styling made e.g. `Page.tsx`'s literal `"I broke"` fallback text
directly greppable in the page content, pinpointing the fallback
boundary — and from there, which page-level component was still
unconditionally instantiating a v2 API) — more reliable than trying to
resolve React's internal fiber-reconciler stack traces, which never
name the actual failing component past a generic `ForwardRef`/`<div>`.

### Explicitly deferred, not part of this boot-clean pass

Documented rather than silently dropped — real, known gaps:

1. **The ~720-line `components` (recipes/slotRecipes) theme config was
   never ported.** `theme.js`'s header comment covers this in full.
   Components render with Chakra v3's own default recipe styling, not
   Athens's old custom look. A visual, not functional, regression.
2. **Every Menu instance reachable only via user interaction, not the
   default boot path, still uses v2's flat `Menu`/`MenuButton`/`MenuList`/`MenuGroup`/`MenuDivider`
   API** and will crash on first open: `ContextMenuContext.tsx`'s
   composed-in menu *content* builders (`KanbanBoard.tsx`'s `KanbanCard`
   context menu, `athens.views.blocks.core`'s block context menu, all of
   `mapActionsToMenuList.tsx`/`mapActionsToButtons.tsx`), plus
   `LocationIndicator.tsx`'s breadcrumb-actions menu (currently
   unreachable — no caller passes `actions`),
   `athens.views.left-sidebar.tasks`'s widget-settings popover+`FormControl`
   (feature-flagged off by default), `Query.tsx`, `Taskbox.tsx`,
   `Block/Actions.tsx`. `ContextMenuContext.tsx` itself (the actual
   `Menu.Root`/anchor-positioning wrapper all of these render *into*) is
   already fixed — only the leaf `Menu.Item`/`MenuGroup`-shaped content
   built by each of these call sites is not. Each has a `TODO(Phase G
   follow-up)` comment at its site.
3. **The ~38 real Chakra boolean-prop renames were fixed only where
   actually hit during the boot-clean loop above**, not swept
   exhaustively across the whole codebase — some may remain in files
   never touched this pass (silently ignored as unknown props, not a
   crash, so not caught by the boot-check).

### Follow-up pass: the reachable-but-interaction-gated Menu instances

Went back through the "deferred" list above and fixed each one *after
first confirming it has a real caller* — a genuine dead-code trap bit
this pass: the first attempt fixed `mapActionsToMenuList.tsx` and
`mapActionsToButtons.tsx` before checking that literally nothing calls
either with real data (`mapActionsToButtons` has zero callers anywhere;
`mapActionsToMenuList`'s only two consumers are `mapActionsToButtons`
itself and `LocationIndicator.tsx`'s `actions` branch, which no caller
ever populates) — pure wasted effort, left in place since undoing it
would waste more. Confirmed-real and fixed: `blocks/core.cljs`'s block
right-click menu (`block-menu`) and `blocks/reactions.cljs`'s reaction
picker (both composed into `ContextMenuContext.tsx`'s already-fixed
`Menu.Root`), `KanbanBoard.tsx`'s card menu, `Query.tsx`'s
`QueryRadioMenu` (`MenuOptionGroup`/`MenuItemOption` → v3's
`MenuRadioItemGroup`/`MenuRadioItem`, which need externally-controlled
`value`/`onValueChange` — v2's uncontrolled `defaultValue` convenience
has no v3 equivalent), `Taskbox.tsx` (same + a `Switch`→compound
mapping), `left_sidebar/tasks.cljs`'s widget-settings popover, and
`notifications/popover.cljs` (real given `:notifications` is
user-togglable via Settings, same as `:tasks` — not actually dead).
Confirmed-dead and left alone: `Block/Actions.tsx` (zero callers,
verified via grep before touching anything).

**A second `Switch` compound rewrite, and a real reusable-value lesson**:
`Switch`→`Switch.Root/.HiddenInput/.Control/.Label` (`SwitchControl`
already renders `SwitchThumb` internally by default — don't add it
again). `checked`/`onCheckedChange` (details `{checked}`), not
`isChecked`/`onChange` with a raw event. Built
`src/js/components/utils/SimpleSwitch.tsx` keeping the old
`<Switch isChecked={} onChange={fn}>{label}</Switch>` call shape (9 call
sites in `settings.cljs` alone) — `onChange` here receives a plain
boolean now, not a DOM event, which required updating the one place
(`settings.cljs`'s `page` function) that used to read
`(.. e -target -checked)` off that event.

**Also found while fixing `settings.cljs` (the actual Settings modal,
reachable from the toolbar, not previously covered by the boot-check at
all since it needs a real click to open)**: `FormControl`/`FormLabel`
→`Field.Root`/`Field.Label` (9 uses), `Select`→`NativeSelectRoot`/
`NativeSelectField` (native-select behavior preserved exactly, v3's
other `Select` export is a fully custom Ark listbox needing a collection
API — wrong tool for a plain `<option>`-children native select),
`isTruncated`→`truncate` (confirmed via `defaultConfig.utilities`, not
docs), `Modal`→`Dialog` (same pattern as everywhere else). Verified live
via Playwright: opened Settings, read "Experimental Feature Flags"/
"Tasks" text back from the real DOM, clicked the Tasks switch, closed
the dialog, and confirmed the Tasks widget then actually appeared in the
left sidebar with its own working popover — an interaction chain the
plain boot-check can't exercise, deliberately tested end-to-end instead
of trusting "the build compiles."

**A real bug this interaction test caught, not just an API-availability
check**: `left_sidebar/tasks.cljs`'s `PopoverTrigger` was still wrapping
a raw `<IconButton>` without `asChild` — Chrome logged "`<button>`
cannot be a descendant of `<button>`" (`PopoverTrigger` renders its own
`<button>` by default; v2's trigger implicitly cloned onto its child,
v3's doesn't unless told to). Every *other* `Trigger` usage from this
whole phase already had `asChild` set — this one was missed purely by
hand, and only a live DOM inspection surfaced it; static
component-existence checks (the `$$typeof` technique from earlier) are
blind to this whole class of bug since `PopoverTrigger` itself is a
perfectly valid component either way. Swept every remaining
`*Trigger`/`.Trigger` usage in the codebase afterward to confirm this
was the only occurrence.

Two React dev-only warnings surfaced during the Settings modal test
(`<p>` nested inside `<p>`, `value=null` on an `<input>`) were confirmed
**pre-existing** by diffing against the pre-Phase-G committed source —
not a regression, out of scope for this pass.

### `graph.cljs` (the graph view — a core, always-available page, not
feature-flagged): `Accordion`/`FormControl`/`FormLabel`/`Switch` fixed,
plus a real pre-existing bug found (and left) along the way

`FormControl`/`FormLabel`→`Field.Root`/`Field.Label`,
`Switch`→`SimpleSwitch` as everywhere else. `Accordion` initially ported
1:1 to v3's `AccordionRoot`/`AccordionItem`(needs a `value`)/
`AccordionItemTrigger`/`AccordionItemContent`/`AccordionItemBody`
(`allowToggle`→`collapsible`, `allowMultiple`→`multiple`) — compiled
clean, passed `get_diagnostics_for_file`, but **expanding any section
threw a continuous React "Maximum update depth exceeded" loop**, caught
only by live Playwright interaction (a boot-check alone never opens
this panel). Isolated the cause methodically rather than guessing:
swapping `Accordion`→`Collapsible` (already proven stable elsewhere,
e.g. `Widget.tsx`) reproduced the *identical* loop, and — the
conclusive test — removing the whole controls panel from the page
`(page)` function entirely, leaving only `graph-root`/`ForceGraph2D`,
reproduced the loop with *more* errors, not fewer. **The loop is
entirely pre-existing in `graph-root`, unrelated to this migration or
to either disclosure component** — most likely `react-force-graph-2d`'s
continuous d3-simulation re-renders interacting with something under
React 19 (a real, independent bug worth its own investigation, flagged
to the user rather than silently absorbed into this phase's scope).
Kept the `Collapsible` rewrite anyway (equally correct, smaller API
surface than `Accordion`), and independently fixed one real, if
unrelated, correctness issue noticed along the way: `graph-root`'s
`ForceGraph2D` `:ref` callback was an inline lambda recreated on every
`:reagent-render` call — React re-invokes a `:ref` callback whenever its
*identity* changes even if the underlying instance hasn't, so this was
swapping `graph-ref-map` (a reactive `r/atom` `graph-controls` derefs)
on every single render; moved to a stable `force-graph-ref` binding
defined once per component instance. Confirmed via testing this does
**not** explain the loop by itself.

A real implementation bug also surfaced only through interaction
testing, not a clean compile: the first `Collapsible` attempt wrapped
`Collapsible.Trigger asChild` around an `HStack` given `:as "button"` —
two different polymorphic-child mechanisms (Ark's `asChild` cloning and
Chakra's own `as` prop) stacked on each other, and the click silently
never toggled `data-state` (stayed `"closed"` after every click,
confirmed via direct DOM inspection, not just visual guessing). Fixed
by letting `CollapsibleTrigger` render its own default `<button>`
directly (dropping `asChild` and the inner `:as "button"` entirely,
keeping only a plain `HStack` as its child for layout) and switching to
the explicit controlled pattern (`:open`/`:onOpenChange`) used
everywhere else in this migration, rather than a manual `:onClick`
toggling local state independently of the component's own controlled
prop — the same "controlled state needs `onOpenChange`, not a
side-channel `onClick`" mistake is worth checking for in any other
disclosure component built this pass.

**Debugging note for future `force: true` Playwright clicks**: an
earlier attempt to verify the fix showed `data-state` never changing
even after the trigger fix landed — a false negative caused by
Playwright's `.click({force: true})`, which skips the auto-scroll-into-
view step that a normal `.click()` performs, and can land on stale
coordinates. Switched to `element.click()` via `page.evaluate` (a real
DOM click, still fires React's synthetic event system correctly) and
got a true reading. Worth remembering before trusting a `force: true`
click result as ground truth.

### Remaining real-usage sweep: comments menu, notifications, login page

`comments/inline.cljs`'s comment right-click menu (`MenuGroup`/
`MenuDivider`→`MenuItemGroup`/`MenuSeparator`, composed into
`ContextMenuContext.tsx`'s already-fixed `Menu.Root`, same pattern as
the block context menu) and `NotificationItem.tsx` (same Menu fix, plus
the `useTheme`→`useToken` pattern from `Block/Container.tsx` again for
`lineHeights.base`→`moderate`). `pages/auth.cljs` — the actual login/
bootstrap page, reachable for any genuinely unauthenticated visitor —
had never been rendered by any test in this pass (the boot-check
credential setup always logs in via the API first); fixed
`FormControl`/`FormLabel`→`Field`, `Stack`'s `spacing`→`gap`,
`colorScheme`→`colorPalette`, then verified for real by visiting fresh
(no bootstrap/login API call first) against a brand-new backend with no
account yet — confirmed the actual bootstrap form renders correctly
with zero errors (the one console entry, a 401 on the initial session
check, is the expected behavior for an anonymous visitor, not a bug).

Two more grep hits investigated and confirmed **not** real, reinforcing
the "verify reachability before fixing" lesson from the previous
entry — this time by checking *dead code* more carefully than a plain
grep can: `generic_textarea.cljs`'s `FormHelperText` reference is inside
a `#_` reader-discarded form (never evaluated). More subtly,
`inline_task_title.cljs`'s real (non-discarded) `inline-task-title`
function *itself* has its entire `FormControl`/`FormLabel`/
`FormErrorMessage`/`FormHelperText` block behind a `#_` on just that one
inner form — confirmed by reading the actual compiled JS output
(`resources/public/js/compiled/cljs-runtime/...inline_task_title.js`),
which contains no trace of those symbols at all, exactly as a discarded
form would produce. `grep` alone can't tell a live form from a
discarded one; when a hit's status is ambiguous, checking the compiled
output is a fast, definitive tiebreaker.

Two genuine, previously-undiscovered crash bugs turned up as a
side-effect of checking `Table`'s v3 availability before writing its
recipe, not from any earlier boot-check sweep (neither file is on the
default boot path): `AllPagesTable.tsx` and `Query/Table.tsx` both still
imported v2's flat `Thead`/`Tbody`/`Tr`/`Th`/`Td`/`Tfoot`, all fully
removed in v3 (`Table` is a compound API now: `Table.Root/.Header/
.Body/.Row/.ColumnHeader/.Cell/.Footer`) — both views crashed outright.
Fixed by destructuring `Table`'s compound members into the old flat
names at the top of each file (`const { Root: TableRoot, Header: Thead,
... } = Table`), the smallest possible diff against call sites that
already used the old names throughout. Verified live: All Pages now
renders real page rows with zero errors.

### The component-recipes theme conversion (v2's ~720-line `components`
### block → v3 `recipes`/`slotRecipes`), and a real Emotion/Playwright
### rabbit hole along the way

Ported the remaining v2 `components` overrides (Accordion, Breadcrumb,
Button, Divider→`separator`, FormLabel→`field`'s `label` slot, Menu,
Modal→`dialog`, Popover, Spinner, Switch, Table, Tooltip, Alert, plus a
new `toast` slotRecipe) into `theme.js` using `defineRecipe`/
`defineSlotRecipe`. `Tabs` skipped entirely — confirmed zero usages
anywhere in the codebase (dead). `Page` and `Empty` need no entry — both
were already ported as static style objects directly in their own TSX
files earlier in this migration, not through the recipe system.

**Confirmed by direct testing, not assumed**: a custom `recipes`/
`slotRecipes` entry registered via `defineConfig` **deep-merges into**
Chakra's own default recipe of the same key, recursively, at every
nesting level (verified by registering `{variants: {variant: {solid:
{bg: 'x'}}}}` and finding Chakra's own `color: colorPalette.contrast`
from that same variant object still present alongside it) — so only the
*delta* from Chakra's defaults needs to be written, exactly like v2's
`baseStyle`/`variants` overrides worked against Chakra v2's own
defaults. This also means an override needs to explicitly neutralize
any default-layer value it doesn't want (e.g. Button's `solid` variant
needed an explicit `color: 'inherit'`, or v3's own `colorPalette.contrast`
default would silently persist through the merge).

**What v3's static recipes can't do that v2's `baseStyle` functions
could**: v2's Button `ghost` variant read `colorScheme === 'subtle'` at
render time; v3 has no theme-aware style functions. The fix is a
`compoundVariants` entry, but `colorPalette` isn't a variant axis by
default — it has to be declared (even with an empty style object) under
`variants.colorPalette` before a `compoundVariants` rule can match
against it. Confirmed via a real `system.css()` call in Node before
touching the actual theme file. Likewise v2's Avatar `baseStyle`
function (`makeAvatarColor`, an auto-contrast fallback via `readableColor`
from `polished` when only one of `bg`/`color` was passed) has no recipe
equivalent — moved directly into `SimpleAvatar.tsx` as a plain function
applied before forwarding props, since component-level JS can still be
prop-aware in a way a static recipe can't.

**Real Menu data-attribute bug caught only by reading zag-js source,
not guessing**: while writing Menu's `item` slot states, guessed
`&[data-active-item]` for a "pressed" state — this attribute doesn't
exist. Grepped `node_modules/@zag-js/menu/dist/menu.connect.mjs` for
every `data-*` string it actually sets and found the real set
(`data-highlighted`, `data-state`, `data-disabled`, etc.) — an item that
is itself a submenu trigger uses `data-state=open` while its submenu is
open, not a separate "active" attribute. Fixed to match the real
attributes rather than shipping a rule that silently never matches.

**The real rabbit hole**: after registering the recipes, a live
Playwright check of the right-click block menu showed its resolved
`background-color`/`backdrop-filter` as empty — looked exactly like the
new recipe wasn't being applied at all. Spent a long stretch ruling out
plausible-looking causes in order: (1) the merged recipe config itself
(verified correct via a direct Node `require` of `theme.js` — the
`content` slot had every expected key); (2) the compiled shadow-cljs
bundle (grepped the actual output file, `background.vibrancy` and
`interaction.surface` were present, unmangled, key names intact — no
Closure property-renaming involved at this build's optimization level);
(3) `theme.getSlotRecipeFn('menu')({})` called directly against the
built module in Node — produced the fully correct, populated style
object; (4) a stale/duplicate `@chakra-ui/react` or `@emotion/react`
install (checked, only one copy of each); (5) bumped `@emotion/react`
from a stale locked `11.8.2` (predates React 18 support work, let alone
React 19) to current `11.14.0` on a hunch — no change. Only checking the
browser's actual live CSSOM (`document.styleSheets`, then realizing
Emotion's "speedy" insertion mode writes via `sheet.insertRule()` and
never populates the `<style>` tag's `textContent`, so `.textContent`
searches silently find nothing) revealed the real signal: the two
`<style data-emotion="css-global">` sheets Chakra's `<Global>` component
creates had **zero** CSSOM rules. Manually replaying the exact
`@layer tokens{:root &, .light &{...}}` string (taken directly from
Emotion's own `serializeStyles` output) through `sheet.insertRule()` in
the *test* browser reproduced a hard parse failure — and doing the same
with a trivial `@layer` rule, with no custom content at all, failed
identically. **Root cause: `playwright`/`@playwright/test` were pinned
at `^1.17.1` (from late 2021, bundling Chromium 98) in `package.json`,
predating both CSS `@layer` (Chromium 99) and native CSS nesting
(`&`, much later) — two features Chakra v3's whole styling engine is
built on.** Every `insertRule()` call for anything Chakra v3 generates
(which is *all* of it — reset, base tokens, every recipe) was silently
failing in the test browser the entire time, well before this session's
recipe work even started. This was never a real app bug: `theme.js`'s
config, the compiled bundle, and the recipe resolution were all correct
throughout. It was purely a test-infrastructure blind spot, and it
means **every "verified live via Playwright" claim across this whole
Phase G effort could only ever have confirmed DOM structure/
interactivity (opens, ARIA roles, clicks land) — never actual visual
styling** (background colors, blur, shadows, spacing), since none of
Chakra v3's CSS was ever parseable by the test browser being used.

**Fix**: bumped `playwright`/`@playwright/test` from `^1.17.1` to
`^1.62.1` together (paired, like every other tool-pairing lesson in this
log) and ran `npx playwright install chromium` to fetch a current Chrome
for Testing build. Re-ran the exact same live check afterward: the
menu's `background-color` resolved to `rgba(255, 255, 255, 0.667)`
(matching `background.vibrancy`'s `#ffffffaa`, ~0.667 alpha) and
`border-radius` resolved to a real `4px` — confirmed the recipe work was
correct all along. This was originally slated for Phase J ("npm
long-tail... playwright... read breaking-change notes across the span
anyway") but pulling it forward was unavoidable — there was no way to
actually verify Phase G's own visual output without it. Full `test/e2e`
suite re-run against the new browser to check for API breakage across
the ~5-year version span (Phase J can absorb any follow-up cleanup this
surfaces, this pass's job was just confirming the jump doesn't break the
existing suite outright).

**Takeaway for future debugging in this repo**: if a Chakra v3 style
looks like it's silently not applying, check `document.styleSheets`
CSSOM rule counts (not `.textContent` — Emotion's speedy mode doesn't
populate it) *and* the Playwright browser's actual Chromium version
before assuming the theme config or compiled bundle is wrong. A stale
test browser produces exactly the same symptom as a real styling bug:
clean compile, zero console errors, component opens/closes correctly,
just visually unstyled.

### A real, pre-existing `test/e2e` flake surfaced by finally running the
### suite against a working browser (found, documented, NOT fixed here)

Running the full `test/e2e` suite for the first time with a real, modern
browser (previous runs this pass all relied on the custom boot-check +
scripted interaction checks, not the actual e2e suite) surfaced a
reproducible failure: `block-context-menu.spec.ts`'s tests time out in
their `afterEach` hook, inside `deleteCurrentPage`'s
`page.click('button:has-text("Find or Create a Page")')` (the left
sidebar's search-launcher button) — Playwright's own actionability log
shows `element is not stable` / `element was detached from the DOM,
retrying`, reproducing consistently across repeated isolated re-runs
(not a one-off flake per this repo's own re-run-before-blaming-it
convention).

**Root-caused as far as: not caused by this session's Chakra recipe
work, not caused by the playwright/emotion bumps, but a real pre-
existing race.** `test/e2e/utils.ts`'s `waitForBoot` returns as soon as
`[aria-label="Show navigation"]` appears — which happens right after
initial React mount, *before* the WS handshake / DataScript DB-dump
load finishes (see the boot console log: `WSClient Connecting` →
`Connected` → `db-dump` received → `presence/online`, all firing well
after the nav toggle is already in the DOM). The file's own existing
comment already flags this as suspicious ("isn't necessary on
production builds... not sure why") — this is a pre-existing test-
timing gap, not something introduced this pass. `left_sidebar/core.cljs`
and `athena.cljs` (the two files actually involved - the sidebar's
search-launcher button and the Athena search dialog it opens) were
never touched by any earlier Phase G pass either - both still use v2
props verbatim (`:spacing` instead of `:gap`, `:rightIcon`/`:isActive`
on `athena.cljs`'s `result-el` Button, both no-ops rather than crashes,
so they were invisible to the boot-clean loop) and the sidebar's search
button sits inside a `VStack` given `:as ButtonGroup` (v3's real `Group`
component, confirmed via `node_modules` source it's pure CSS attribute
selectors with no `ResizeObserver`/measurement loop, so it isn't itself
looping) - semantically odd for a vertical nav list (`ButtonGroup`
implies a horizontally-connected set) but not confirmed as the actual
cause of the instability.

**Left as a flagged, documented, NOT-fixed finding** (like the
`graph.cljs`/`ForceGraph2D` loop earlier in this same phase) rather than
chased to full root cause - this is an app/test-timing race orthogonal
to the actual Phase G deliverable (the recipe conversion), and the
recipe work itself was independently verified correct via the purpose-
built `playwright-boot-check.mjs` (5/5 clean) and targeted interaction
scripts (real computed-style assertions on Menu/Button/Tooltip) rather
than the e2e suite. Whoever picks this up next: start by giving
`waitForBoot` a real completion signal (e.g. wait for the WS `db-dump`
event or a data-driven DOM marker) instead of the nav toggle's mere
presence, then re-check whether `left_sidebar/core.cljs`'s `:as
ButtonGroup` on a vertical list is contributing or incidental. Also
worth porting `athena.cljs`'s remaining v2 props (`:spacing`→`:gap`,
`:rightIcon`/`:isActive`→children/`data-active` per the established
Menu-button icon pattern) while in there, since they're real, just
non-crashing gaps.

## Phase J — React Intersection Observer 8.32.1 → 11.0.0

The behavioral harness exposed an intermittent React 19
`Maximum update depth exceeded` error while returning to Daily Notes. Serena's
symbol/reference pass established the complete call surface: `useInView` is
used by Daily Notes, block rendering, and the two generated-layout source
components. The installed 8.32.1 package's published peer range stops at React
18, while 11.0.0 explicitly supports React 19 and preserves the `useInView`
API used here. No Athens component behavior needed to change.

Upgrading the package removed the failure in three independent, fresh,
release-style container runs. Every run covered core editing, undo/redo,
navigation/settings, the auth/admin lifecycle, two-client propagation, and a
forced disconnect/reconnect catch-up. A subsequent full run against the pinned
`b463a97a` oracle passed all semantic/rendered comparisons and the enforced
visual threshold. This is the important evidence: the dependency metadata
identified a plausible incompatibility, but repeat browser execution—not that
metadata or a successful compile—established the fix.

The same verification also caught a harness-ordering pitfall: the generic boot
check bootstraps an administrator, so a modern auth contract that expects a
fresh server must use a separate in-memory backend. Reusing that process
correctly produces a 403 from the second bootstrap and is not an application
regression.

## Phase H/J/K/L completion — runtime migrations, tooling, and dependency tail

The remaining dependency work reinforced that dependency metadata is only a
starting point. `re-frame` was upgraded as a version family, while Malli and
Reitit were upgraded together and verified through the full backend suite and a
fresh browser build. Current clj-kondo exposed real source issues (not just a
new warning baseline); those were fixed and the repository configuration was
updated only for library-provided macros. `cljstyle` and `carve` were upgraded
as development aliases rather than leaking tooling into production classpaths.

The browser tail required several real API/runtime migrations: Sentry's current
browser API, KaTeX's export shape, React Intersection Observer's React 19
support, and `react-force-graph-2d`'s ESM default export. The graph journey then
found a React 19 maximum-update loop that compile-time checks could not see.
Hover-only canvas highlight state is now imperative, and dimension reset is a
single state transition. Repeated modern-only and pinned-oracle journeys reached
Graph with no runtime, console, or page errors.

The final UI dependency tail moved dnd-kit to core 6.3.1/sortable 10 and
react-window to 2.3.0. All Pages was migrated from v1's `FixedSizeList` child
renderer/itemData interface to v2's `List` rowComponent/rowProps interface.
Sidebar drag cancellation now handles dnd-kit's nullable `over` result. A new
Playwright contract pointer-drags two shortcuts, verifies the order, reloads,
and verifies the persisted order. This matters because a synthetic reducer test
would not cover sensor activation, DOM ordering, remote acknowledgement, or
reload durability.

`@js-joda/locale_en-us` initially remained at 3.1.1+36.0.0 because tick's
global-locale shim could not consume the split 5.x packages and Shadow rejected
the optional `cldr-data` require. That was a temporary architecture constraint,
not a permanent exception; the Phase J follow-up below replaces the shim and
removes the pin.

## Phase C completion — isolate development middleware from runtime classpaths

Shadow-cljs automatically injects CIDER middleware when it sees CIDER on the
classpath. The apparently current configuration was still warning because an
unused `day8.re-frame/test` dependency pulled an old shadow-cljs/Piggieback edge
into every JVM. Usage/reference checks found no call sites, so it was removed;
shadow-cljs moved to the `:shadow-cljs` alias, CIDER moved to the REPL aliases,
and Piggieback ordering is explicit in `shadow-cljs.edn`. Both a shadow nREPL
and the isolated backend nREPL were tested with a raw eval returning `42`; both
started without missing/ordering middleware warnings. The backend suite also
runs without loading browser build tooling.

## Clojure dependency exceptions resolved

Fluree is no longer a dependency exception: the client and deployment target
are now 2.0.3, with the live service cutover kept behind its separate maintenance
boundary. Clerk's newer dependency graph does collide with Fluree's
`com.fluree/alphabase` artifact on a shared classpath, but notebooks now use an
isolated replacement classpath and current Clerk. Fresh `clj:outdated` output
is clean.

## Harness truthfulness and hermeticity

The generic boot check and differential harness now install the same no-op
PostHog seam so external analytics cannot manufacture a behavior failure. The
manifest was narrowed to scenarios the executable harness actually performs;
OIDC profile/PKCE and issuer-subject binding are named as backend contracts
instead of pretending the run contacts a real provider. Helm and the live
Fluree cutover are explicitly out of scope. Visual comparison is enforced with
ImageMagick (matching dimensions plus a 2% changed-pixel threshold at 3% fuzz),
and runtime errors, console errors, and page errors are fatal evidence in the
generated report.

## Phase J follow-up — make TypeScript diagnostics actionable again

The release browser build uses Babel/shadow-cljs, so its success had hidden an
independent editor/type-checking failure: `tsconfig.json` still advertised an
ES2015-only library even though the code and dependencies require modern DOM and
ES APIs. After moving the type-check surface to DOM + ES2020, the remaining
errors were valuable—they identified reachable Chakra v2 components that the
default boot route never mounted. Modal task/query inputs now use
`Popover.Root/Trigger/Anchor/Positioner/Content`; query controls and block
actions use compound Menu APIs; time controls use the v3 range-capable
`Slider.Root`; right-sidebar items use Collapsible and the shared compound
Tooltip wrapper. React 19's `React.JSX` namespace and current component prop
types were corrected at the same time. `npx tsc --noEmit` is now clean, followed
by a fresh 4,088-file browser compile and another full pinned-oracle PASS.

The full Docker context had also been copying hundreds of megabytes of local
LSP/linter/index state and could have copied the live `athens-data` directory.
`.dockerignore` now excludes those development caches, reports, generated
deployment output, and the data volume. This is both a faster behavioral gate
and a self-hosting safety property.

## Phase M completion — Fluree 2.0.3 and replay-first migration

The earlier assumption that Fluree 2.0.3 required replacing Athens' entire
FlureeQL integration was wrong for the published artifacts in use here. Both
1.0.5 and 2.0.3 expose the same 74 public `fluree.db.api` names. Actual runtime
testing—not API-name parity—then showed that client 2.0.3 is incompatible with
ledger 1.0.5 and must use the matching 2.0.3 server.

The matching pair exposed a subtler upstream defect. Remote JSON root data
deserializes `ecount` as `{:0 1000, ...}`, but Fluree's graph update path looks
up `(get ecount 0)`, producing a null arithmetic failure on the first schema
transaction. Athens now supplies a narrow `StorageSerializer` wrapper at every
connection boundary. It delegates all protocol operations and normalizes only
numeric `ecount` keys. A pure adapter test and real schema/event-log tests guard
both the representation and the behavior.

The migration contract is the ordered application event stream, not Fluree's
Raft files. A read-only export from the running beta17 ledger produced normal
and recovery artifacts with identical hashes. Replaying the normal export into
a fresh disposable 2.0.3 volume and exporting it again produced a byte-identical
stream. `scripts/rehearse-fluree-upgrade.sh` makes that proof repeatable without
using compose or `athens-data`; `scripts/verify-fluree.sh` similarly owns an
exact disposable integration-test container. The live stack was deliberately
left untouched pending the required maintenance-window approval.

The final browser gate caught an unrelated but important harness bug. The e2e
`waitForRemoteIdle` predicate could observe empty event-sync queues before
re-frame processed the keyboard event, so tests sometimes issued the next edit
against strings that existed only in the textarea, not DataScript. Save helpers
now wait for the typed value in the canonical graph snapshot before waiting for
remote acknowledgement. The failing delete/merge contract then passed three
isolated repetitions and the complete 13-test suite.

## Phase L follow-up — isolate Clerk instead of pinning it behind Fluree

The Clerk exception was real but the pin was not the only safe resolution.
Putting Clerk's current main SHA on Athens' normal classpath reproduces the
collision concretely: `multiformats/hash.cljc` fails to compile because
Fluree's `alphabase.bytes` wins resource resolution and does not provide the
`from-string` var required by Clerk's `mvxcvi/alphabase` graph. Reordering the
two incompatible implementations would merely transfer the risk to Fluree.

Serena's call-surface search found that Clerk is used only by
`dev/notebooks`; the application and backend do not call it. The notebook
commands now compose a `:notebooks-deps` alias whose `:replace-deps` and
`:replace-paths` create a minimal classpath containing current Clerk,
Instaparse, the shared parser source, and notebook source. A classpath probe
confirmed that it contains `mvxcvi/alphabase` and no Fluree artifacts. This
keeps the durable event log unchanged while allowing Clerk to advance to
`83248053c8a55234c64fa1899d4b1b55e65b0893`.

Current Clerk also made two stale notebook assumptions executable failures.
Custom viewer lists must extend Clerk's defaults with `add-viewers`, and client
render functions must be quoted forms; otherwise the static build either has
no viewer for the outer collection or rejects a JVM function as a browser
renderer. The notebook examples were migrated, and the deprecated
`build-static-app!` call was replaced with `build!`. The complete static
notebook build now succeeds. Verification also included 170 backend tests with
1,171 assertions, the zero-warning lint baseline, and a fresh
`npm run clj:outdated` reporting every Clojure dependency current.

## Phase J follow-up — current js-joda locale without full CLDR data

The final npm exception was architectural rather than a real browser
incompatibility. `@js-joda/locale_en-us` 5.2.0 is a side-effect data package;
`Locale` now comes from the separate `@js-joda/locale` 5.2.0 package. Athens no
longer relies on tick's obsolete `tick.locale-en-us` global export. The shared
date namespace imports the two current packages directly and passes
`Locale.US` (or `java.util.Locale/US` on the JVM) into all three formatters.
Serena confirmed that those formatters feed only daily-note generation,
parsing, and date display.

The prebuilt browser bundle already contains the imported US data, but retains
guarded CommonJS `require("cldr-data")` calls for users who install the full
CLDR dataset. Shadow resolves static requires before the bundle's `try/catch`
can run, so both application and Karma builds map only that module name to a
small throwing function. The library catches the error and uses its bundled
data. This avoids the roughly hundreds-of-megabytes full dataset while keeping
the upstream fallback contract intact. `cldrjs` 0.5.5 is installed explicitly
to satisfy the current locale package's declared peer.

The verification run caught a separate harness problem instead of waving it
away as a timeout: `karma-chrome-launcher` opened Chrome but never completed
Karma capture on this host. A direct Playwright capture ran all tests, proving
the bundle was healthy. `npm run client:test` now keeps Karma's protocol and
reporters but uses the already-pinned Playwright Chromium to capture it; the
obsolete launcher dependency is gone. The resulting suite reports 156/156
success, including the browser `athens.lib.dates.core-test` cases.

Runtime verification included the shared JVM date tests (3 tests, 8
assertions), a genuine cold 4,089-file application build, three clean boots
against an isolated in-memory backend, and a targeted Playwright assertion
that today's daily-note title matches an independent `Intl` US date formatter.
The full backend gate remained at 170 tests and 1,171 assertions with no
failures and no lint errors/warnings. Fresh `npm run clj:outdated` and
`npm outdated` runs are both clean, so no modernization dependency exceptions
remain.

## Phase J follow-up — closing the remaining npm long tail, and a real
## `npm update` vs `yarn.lock` incident

By 2026-08-14 `npm outdated` had shrunk to 5 packages. `yarn upgrade
@sentry/react highlight.js katex` closed the three in-range (`^`) ones
cleanly. `shadow-cljs` is pinned exactly (no `^`) in both `package.json` and
`deps.edn`'s `thheller/shadow-cljs` - bumped 3.4.11 → 3.4.12 in both files
together, same paired-bump discipline as the original 2.28.23 → 3.4.11 jump
(Phase D), confirmed against Clojars via the `clojars-deps` MCP tool before
editing `deps.edn` per this file's own standing rule.

**`framer-motion` 12.43.0 → 13.1.0 deliberately left alone.** It's a real
major version bump (semver, not just a `^`-range catch-up), used for actual
animation logic (`motion`/`AnimatePresence`) across 6 files spanning core
layout chrome (`Layout/MainContent.tsx`, `MainSidebar.tsx`,
`RightSidebar.tsx`, `AppToolbar.tsx`, `Query/KanbanBoard.tsx`,
`Block/Taskbox.tsx`) - exactly the shape of dependency this log's own
recurring lesson says needs a real verification pass (live browser
behavior, not just a clean compile) before landing, not a same-breath bundle
with three genuinely mechanical patch bumps. Left as a flagged, NOT-fixed
finding for whoever picks up the next dependency pass, same as other
deliberately-deferred items in this log.

**Real incident, caught before it landed**: `npm update` was tried first
(muscle memory from `npm outdated`/`npm run` being the tools already in
hand) and appeared to work - but this repo's actual package manager is
Yarn (`yarn.lock` is the tracked lockfile; a stray, untracked
`package-lock.json` npm generates on first run is not). `npm update`
silently rewrote **every** `resolved` URL in the existing 452KB `yarn.lock`
from `registry.yarnpkg.com` to `registry.npmjs.org` - a ~thousands-of-line
diff with zero real dependency changes, just registry-field churn npm and
Yarn disagree on. Caught by reviewing the diff before committing (`git diff
yarn.lock | grep registry.npmjs.org` is a fast way to detect this
specifically), reverted with `git checkout -- yarn.lock`, and redone with
`yarn upgrade`/`yarn install` instead - a clean, minimal diff with no
registry-URL noise. **Lesson: in a Yarn-lockfile repo, `npm install`/`npm
update` must never be run for real** - even though `npm run <script>` is
fine (it just reads `package.json`'s scripts, doesn't touch the lockfile),
any command that resolves/writes dependencies needs to be the `yarn`
equivalent, and the fast tell that this happened at all is an untracked
`package-lock.json` appearing in `git status`.

The final `npm run behavior:full` gate passed end to end, including its
upstream-main differential oracle. After making the boot assertion select the
first (today) daily-note title deterministically, the complete Playwright suite
also passed 13/13 without retries or flaky results.

## Fluree Stage 4 live cutover — 2026-08-04 (user-authorized maintenance window)

Full narrative and execution evidence in FLUREE_UPGRADE_PLAN.md's own
"Stage 4 execution evidence" section - this is the greppable index entry.
Executed the documented export-and-replay migration (never a raw volume
copy) against the real live personal instance: quiesced the writer,
exported and verified beta17's real data byte-for-byte, archived the
original volume untouched, replayed into a fresh Fluree 2.0.3 volume,
verified a byte-identical re-export, then cut the live Athens app over to
a newly-built image (the first redeploy of any kind this whole
modernization pass - the previously-running container was a 2022 release,
untouched by every earlier phase).

That first real deploy surfaced two genuine, previously-undiscovered
production-build bugs neither this session's earlier work nor any prior
verification had caught (nothing had exercised `athens.dockerfile`/the
uberjar path until this cutover): `openjdk:16` no longer exists on Docker
Hub, and the production uberjar crashed at JVM class-init because
`uberdeps` naively concatenates same-path resources across jars instead
of merging by key, and `flow-storm-inst`/`flow-storm-dbg` (dev-only,
previously sitting in base `:deps` so every classpath got them) both ship
an identical `data_readers.clj` - two copies concatenated into one map
literal produces a duplicate-key reader error. Fixed by moving flow-storm
out of base `:deps` into the `:shadow-cljs`/`:repl` aliases that actually
need its `#trace`/`#tap` reader tags. Separately (and confirmed
empirically, not assumed from the tooling alone): the same jar hangs
indefinitely creating a fresh Fluree 2.0.3 ledger under Java 25 but
completes normally under Java 17, matching `scripts/verify-fluree.sh`'s
pre-existing `JAVA17_HOME` override (cited there against
`fluree/db#163`) - both the AOT compile and the Docker base image are now
pinned to Java 17 specifically, not whatever's locally latest.

Also discovered, incidentally, while verifying real content survived the
migration: the live instance's admin account uses the exact hardcoded
email/password from `test/e2e/utils.ts`'s public test credentials -
confirmed pre-existing (bootstrap correctly 403'd, "account already
exists"), not created by this migration, and carried over faithfully from
beta17's own event log. Flagged prominently to the user; not fixed here -
changing another account's credentials is the user's call, not an
agent's to make unilaterally. See FLUREE_UPGRADE_PLAN.md for the full
writeup.

## Comprehensive UI regression sweep against the behavior harness — 2026-08-04

The user reported Graph and All Pages "still messed up" after the earlier
icon-sizing fixes, and asked why the existing `behavior/` test harness
hadn't already caught this. It hadn't, for a real, structural reason:
`run-differential.mjs`'s only screenshot was of a synthetic "Behavior
Oracle Core Editing" page, and Graph/All Pages navigation was checked as
"does `window.location.hash` change" only - the Graph control panel was
never opened, the All Pages table was never inspected, and no check
anywhere measured an element's bounding box. A stray icon rendering at
1000px+ or a panel overflowing the viewport edge was structurally
invisible to every check the harness ran.

Extended `run-differential.mjs` with `geometrySanity()` - two generic
checks applied at every navigated-to page/state (Daily Notes, All Pages
sorted, Graph collapsed and expanded, Settings, Notifications): every
`<svg>` must be `<= 64px` (new `manifest.json` `geometry.maxIconPx`,
tunable), and no element's bounding box may extend past the viewport
edge unless it's inside a recognized scrollable container. Both report
concrete violations (selector, page, measured size), not just a
boolean, and are gated only against the current target (not diffed
against the pre-migration upstream oracle, which has a structurally
different v2 UI - see the manifest's own `geometry.note`).

Running the deepened sweep found three real, previously-undiscovered
bugs, all now fixed and verified both in isolation and against the live
production instance:

1. **Graph control panel cutoff** (`graph.cljs`'s `graph-control-section`)
   - the collapse/expand `ChevronDownIcon` had no explicit size (v3's
   `Icon` recipe defaults to `size: "inherit"` - literally no styling at
   all, unlike v2's implicit `1em`), forcing the whole 14em-wide panel
   wider than intended and off the right edge of the viewport. Same root
   cause, same fix (`:width "1em" :height "1em"`), as the earlier Daily
   Notes overline icon - this is a general Chakra v3 migration hazard:
   any bare icon with no Button/IconButton ancestor providing its own
   implicit icon sizing is exposed to this, and grepping for icons alone
   doesn't distinguish safe (inside a real Button, confirmed via the
   RightSidebar/InlineReferences/Widget chevrons, all fine) from unsafe
   (bare, inside a plain span/HStack) - the geometry check now cheaply
   answers this for every page it visits going forward.

2. **All Pages table rows overflowing 76px past the viewport**
   (`AllPagesTable.tsx`) - a subtler CSS bug, not icon-related. The row
   used a fixed `width: 75rem` plus `marginLeft/marginRight: "auto"` for
   centering, but the row is `position: absolute` (react-window's own
   virtualization; only `left`/`width` were stripped from its inline
   style, not `position`) - `margin: auto` does not center an absolutely
   positioned element unless `left`/`right` are *both* explicitly set,
   so centering silently fell back to the row's static position (flush
   with the container's left edge) rather than actually centering. Not
   visible in earlier isolated testing because that instance had too few
   rows/short titles to push the fixed 75rem width past the real content
   area; production's real page list did. Separately, the `max-width`
   companion (`max(100vw - 4rem)`) measured the *whole window*, with no
   way to account for the left sidebar's width. Fixed by replacing both
   the width/max-width pair and the broken centering with a single
   `width: min(75rem, 100%)` - `100%` resolves against the actual DOM
   parent (correctly sidebar-aware), needs no explicit centering since it
   already matches the container, and the 75rem cap is preserved for wide
   screens.

3. **Graph canvas sizing to the wrong container** (`graph.cljs`'s
   `graph-root`) - found live, after the panel fix, by the same geometry
   check: the canvas itself (not just the control panel) extended ~150px
   past the viewport edge. Root cause: the global graph view (not a
   per-page local graph) measured `(.. dom-node (closest "#app")
   .-parentNode .-clientWidth)` - `#app` is the app's full-window React
   mount point, so its parent is essentially `<body>`, giving the canvas
   the *entire window's* width, sidebar included, rather than the actual
   space available next to it. `Layout/MainContent.tsx`'s `Flex` (the
   real sidebar-aware content container, `flex="1 1"` beside
   `left-sidebar`) had no stable selector to target directly - gave it
   one (`className="main-content"`) and pointed the global-graph
   measurement at that element's own `clientWidth`/`clientHeight`
   directly, dropping the extra (and here, wrong) `.parentNode` hop. The
   local-node-eid (embedded per-page graph) case was left exactly as it
   was - `.graph-page`'s parent already correctly reflects that
   embedded card's own available space, untested-but-unbroken, not worth
   touching without evidence.

**A real toolchain gotcha hit while redeploying**: running `yarn prod`
(the shadow-cljs release build) under `JAVA_HOME` pinned to Java 17 (the
version this whole session established as required for the *runtime*
Fluree 2.0.3 client, see the Stage 4 entry above) crashed with
`UnsupportedClassVersionError` - shadow-cljs 3.4.11's bundled Closure
Compiler needs Java 21+ to run at all, a completely different constraint
than what the *deployed jar* needs at runtime. These are two separate
JVM invocations (the build tool vs. the packaged app) with no reason to
share a JVM version - `yarn prod` now runs under the default (unpinned)
JVM, and only the AOT-compile/uberjar/Docker-image steps that produce
and run the final jar are pinned to Java 17.

Verified via two full `scripts/behavior-harness.sh full` runs (both
Docker images built fresh from source each time, so genuinely exercising
current code, not a cached artifact) - the first surfaced the Graph
panel and All Pages bugs (fixed after), the second (after also fixing
the graph canvas sizing found via live spot-check) passed clean across
all 15 comparisons including the new geometry check, zero violations.
Redeployed to the live instance and re-verified there directly - the
harness's own isolated fixture data is small enough that the All Pages
width bug in particular needed the live instance's real page list to
even manifest, a reminder that the harness's synthetic fixtures don't
substitute for a live spot-check on content-shape-dependent bugs.

## A dev build got deployed to production - the real cause of "still messed up"

After the fixes above, the user reported All Pages was *still* messed up
and the live page showed a persistent "shadow-cljs - Reconnecting..."
banner. Both were the same root cause, and it wasn't a code bug: the
deployed `resources/public/js/compiled/app.js` was **37MB** - a dev
watch build, not the `yarn prod` release build it was supposed to be.

What happened: `yarn prod` was run correctly and produced a genuine
release build. Immediately afterward, `scripts/behavior-harness.sh full`
was run for final verification - but its own `quick()` phase internally
calls `scripts/shadow-rebuild.sh`, a **dev watch build**, as a side
effect, which silently overwrote the clean release output in
`resources/public/js/compiled` with a dev build. The subsequent uberjar
build packaged that stale dev build without anyone checking - `yarn
prod`'s own success several steps earlier gave false confidence that the
final artifact was still a release build.

Confirmed via shadow-cljs's own source
(`shadow/build/targets/browser.clj`, `rewrite-modules`): the devtools
client (the code that establishes the `/api/remote-relay` WebSocket and
shows "Reconnecting...") is injected only when `(and enabled? (= :dev
mode) worker-info)` - structurally impossible in a real `:release`
build. Its presence was a reliable, unambiguous signal the wrong
artifact had been deployed, independent of anything about the app's own
code. (The All Pages/Graph geometry fixes themselves were *not* wrong -
CLJS/TSX source is the same regardless of build mode - but this was
hard to distinguish from "the fix didn't work" without checking bundle
provenance directly.)

Fixed by rebuilding clean (`rm -rf resources/public/js/compiled &&
yarn prod`, verified 7.5MB with zero `remote-relay` references) and
redeploying, with no shadow-cljs-touching step run afterward this time.
Added `scripts/verify-release-build.sh` - checks bundle size (<15MB)
and absence of `remote-relay` - wired into `npm run server:uberjar` so
this specific mistake fails loudly and immediately at build time instead
of silently shipping, verified against both a genuine release build
(pass) and a synthetic oversized fake (fail) before trusting it.

The general lesson: **verify the actual deployed artifact's provenance
directly** (bundle size, content fingerprint) rather than trusting that
an earlier successful build step's output is still what later steps
package - anything that runs shadow-cljs again in between (a harness
run, a boot-check, an unrelated rebuild) can silently invalidate that
assumption, and the failure mode (still looks broken, in a way that
resembles the original bug) is easy to misdiagnose as "the code fix
didn't work" rather than "the wrong build got shipped."

## No cache-control on the JS bundle - a second reason "still broken" can lie

After the dev-build fix above, the user reported All Pages was *still*
messed up. Direct re-verification (multiple viewport sizes, fresh
Playwright contexts, full-page screenshots) found the live, redeployed
instance rendering correctly every time - no geometry violations, no
visual issues. The rendered app was fine; what the user's actual browser
was showing wasn't necessarily the same thing.

`resources/public/js/compiled/app.js` has no content hash or version
query string in its URL - it's always `/js/compiled/app.js`, every
deploy. Checking its response headers (`curl -sI`) found only
`Last-Modified`, no `Cache-Control`, `ETag`, or `Expires` at all - Ring's
`wrap-resource` middleware doesn't set any by default. With no explicit
directive, browsers apply their own heuristic caching, which can mean a
tab open (or even freshly loaded) since before a deploy keeps serving
the old bundle indefinitely, completely independent of what's actually
running server-side. This is a second, distinct way "the fix didn't
work" can be reported after a genuinely successful deploy - not a
build/packaging mistake this time, but a client-side staleness problem
the server was never telling browsers to avoid.

Fixed with a small `wrap-no-cache` middleware in
`components/web.clj` around `web-client` (the `wrap-resource`-served
static routes and `index.html`), setting `Cache-Control: no-cache` on
every response from that route group. `no-cache` (not `no-store`) still
lets the browser keep a local copy - it just requires revalidating with
the server (a cheap conditional-GET, answered from the existing
`Last-Modified` support) before ever using it, so a new deploy is picked
up on the very next request instead of needing a hard refresh. Verified
live: `curl -sI http://localhost:3010/js/compiled/app.js` now shows
`Cache-Control: no-cache`.

## Chakra v3's `css` prop silently drops selectors missing `&` - the real All Pages bug

After the cache-control fix, the user reported All Pages was *still*
"really really obviously visually broken - especially compared to the
upstream main version." All prior automated checks (geometrySanity's
icon-size/overflow gate, light mode, dark mode) had come back clean -
correctly, because none of them check for *unused empty space*, only
elements sticking out. The actual defect only became obvious by
rendering the real upstream `ghcr.io/athensresearch/athens:latest`
image side by side with current and comparing screenshots directly: on
upstream, the All Pages table's row stripe fills the entire content
width edge-to-edge; on current, it stopped at roughly 60% of the
container width, leaving a large dead void on the right, with rows
rendered as disconnected rounded "pills" rather than a continuous table.

Root cause, confirmed empirically (not guessed, and corrected once
already - see below): `AllPagesTable.tsx` sized its columns via a `css`
prop on `Table.Root`:
```
css={{
  "[role=row] > *:nth-of-type(1)": { flex: "0 0 calc(100% - 39rem)" },
  "[role=row] > *:nth-of-type(2)": { flex: "0 0 7rem", color: "...", fontSize: "sm" },
  ...
}}
```
Inspecting `document.styleSheets` in a real browser against a running
instance found **no rule matching that selector existed anywhere**.

The first fix here shipped with an inaccurate explanation ("Panda CSS's
static extraction doesn't support this pattern") and, worse, a fix
(direct `flex`/`color`/`fontSize` props per cell) that abandoned the
original single-`css`-block design without understanding *why* it
failed - flagged as feeling like a hack in review, correctly. Reading
Chakra v3's actual source
(`node_modules/@chakra-ui/react/dist/esm/styled-system/conditions.js`)
found the real, precise mechanism: this project has no separate Panda
CSS build step at all (no `panda.config.*` anywhere) - Chakra v3's `css`
prop is processed entirely at **runtime** by a small engine
(`styled-system/css.js`), and that engine only treats an object key as a
selector/condition - as opposed to a literal CSS property name - if it
matches:
```js
const SPECIAL_KEY_REGEX = /^@|&|&$/;
function has(key) {
  return keys().includes(key) || SPECIAL_KEY_REGEX.test(key) || key.startsWith("_");
}
```
i.e. the key must start with `@` (media/container query), start with
`_` (Chakra's `_hover`/`_focus`/etc. pseudo shorthand), or contain `&`
*anywhere*. The broken key, `"[role=row] > *:nth-of-type(1)"`, contains
no `&` at all, so `has()` returns false and the whole entry is silently
treated as an unrecognized (no-op) style property - no build warning, no
runtime error. This is exactly the same mechanism Emotion/Panda use for
`&:hover` and `& > svg` elsewhere in this codebase, just missing its
anchor.

**The correct fix** (verified two ways - direct computed-style
inspection showing the rule present in `document.styleSheets` and
actually applied via `getComputedStyle`, and full visual re-comparison
against upstream) is to prefix the selector with `&`:
```
css={{
  "& [role=row] > *:nth-of-type(1)": { flex: "0 0 calc(100% - 39rem)" },
  ...
}}
```
This preserves the original single-block design instead of scattering
per-cell props - `columnWidthCss` in `AllPagesTable.tsx` is now the one
place column widths are defined, shared by both the header row
(`[role=columnheader]`) and every body row (`[role=cell]`) via the same
`*:nth-of-type(n)` selectors, with a second, more specific
`[role=cell]:nth-of-type(n)` selector layered on for the body-only
secondary text color/size (upstream keeps every header uniformly
bold/blue regardless of column, so that part must stay `[role=cell]`-
scoped, not `*`-scoped).

The same dead-code pattern was found in two more places by grepping for
`css={{` blocks with selector-like keys, both also missing `&`:
- `AllPagesTable.tsx`'s own `Tbody`'s `"> div > div": { justifyContent:
  "center" }` (a third instance in the *same file*, not previously
  caught) - fixed the same way, `"& > div > div"`.
- `RightSidebar.tsx`'s `"> *:last-child": { mb: 2 }` - here `pb={2}` on
  the container itself (not restoring the selector) turned out to
  actually be the *more* correct fix, not just a workaround: that
  `Collapsible.Content` only exists in the DOM while open
  (`Collapsible.Root`'s `unmountOnExit`), so padding on the container
  already gets the "only when open" behavior the original `:last-child`
  targeting was trying to achieve, with no selector needed at all.
- `ProfileSettingsDialog.tsx`'s `.react-colorful` sizing rules (likely
  also dead, not fully confirmed) - left as-is since the fallback (the
  color picker library's own default styling) renders acceptably, just
  not in the intended compact layout; lower priority than the
  confirmed-broken cases above.

**Takeaway for any future Chakra v3 work in this codebase**: this is a
*runtime* behavior of Chakra v3's `css` prop (`conditions.js`'s
`SPECIAL_KEY_REGEX`), not a Panda CSS static-extraction limitation -
there is no Panda build step in this project at all. Any nested/
descendant selector inside a `css={{}}` block **must** contain a literal
`&` character somewhere to be recognized; a key like `"[role=row] > *"`
or `"> *:last-child"` with no `&` is silently treated as an invalid
style property, not a selector - no error, no warning, zero CSS
generated. Verify any suspicious key against `document.styleSheets` in a
real browser rather than trusting it because it doesn't error. A grep
for `css={{` combined with selector-like string keys (containing `>`,
`:`, `[`, or a leading `.`) that do *not* also contain `&` is a fast way
to find candidates for this exact bug class.

## The harness's "lens" was too narrow - added row-fill geometry + pixel baselines

Direct user feedback after the fix above: "still broken - visually - for
a human... especially compared to the upstream main version... build a
better harness your lens sucks." Fair: every automated check run this
session (icon-size ceiling, viewport-overflow, light/dark mode) was
structurally incapable of catching the All Pages bug, because nothing was
oversized and nothing overflowed - content was simply too *small*,
leaving unstyled empty space. The bug was only found by rendering the
real upstream `ghcr.io/athensresearch/athens:latest` image side by side
and comparing screenshots by eye, which isn't a repeatable regression
gate.

Two additions to close this gap, at different levels:

1. **`geometrySanity()`'s new `row-content-underflow` check**
   (`behavior/run-differential.mjs`) - a targeted, low-false-positive rule
   for the exact shape of this bug: any `[role=row]` with 2+ `[role=cell]`/
   `[role=columnheader]` children whose last cell's right edge falls more
   than 40px short of the row's own right edge. Cheap, semantic, and would
   have failed loudly on the exact bug just fixed.

2. **`test/visual/visual.spec.ts`** - real pixel-diff baseline snapshot
   testing via Playwright's native `toHaveScreenshot()` (confirmed via
   research as the standard 2026 approach: committed baseline images,
   masked dynamic content, per-suite thresholds), covering All Pages
   (light+dark), the Graph control panel, Daily Notes, and Settings.
   Unlike geometry checks, this catches *anything* that changes pixels
   versus the last-known-good image - color, contrast, typography,
   spacing - with no bespoke rule needed per bug class. Runs against its
   own dedicated in-memory backend (`playwright.visual.config.ts`, port
   3001) rather than the shared one `test/e2e`'s specs use, so accumulated
   pages from other tests can't make a full-page screenshot
   non-deterministic.

   Getting this suite actually deterministic took real iteration, each
   round exposing a genuine (if minor) source of nondeterminism, worth
   recording since they'll recur in any similar suite against this app:
   - The All Pages list is a reactive query over synced state; screenshotting
     immediately after creating a page can race ahead of it appearing in
     the list. Fixed with `waitForRemoteIdle` after each page is touched.
   - Presence avatars (`PresenceDetails.tsx`) get a random color per
     session/connection, not a fixed one per user - masked unconditionally
     via a new `data-testid="presence-avatars"`.
   - The default sort (Modified-desc) is unstable by construction: this
     suite's own test pages get their Modified time bumped every run,
     which can flip their sort position and, transitively, shift every
     *other* row's rendered position too even though nothing about those
     rows changed.
   - Sorting by Created instead didn't fix it - the seed-fixture rows'
     Created/Modified timestamps turned out to be reset to "now" on every
     fresh backend boot rather than being fixed historical values, so
     sorting by either produced an effectively random row order per run.
   - The fix: sort by **Title** ascending. Plain string comparison has no
     timing dependency at all - this suite's pages are titled with a
     lowercase `zzz-` prefix so they sort last regardless of what the
     seed fixture's titles are, and their own row (whose Links/Modified/
     Created are still mutable within a run) is masked wholesale rather
     than cell-by-cell.

   Regenerate baselines after an intentional visual change with
   `yarn client:visual:update` and review the diffs like any other code
   change before committing them.

## "Did you diff the welcome page?" - three more missing-`&` regressions

Direct user question, after the All Pages fix above, about a page this
whole modernization pass had never specifically compared against
upstream. Doing exactly that (rendering upstream's Welcome page side by
side with current's) found three more real regressions, all the same
root cause as the All Pages bug (a `css` prop selector key missing a
literal `&`, see the entry above) - confirming this bug class was never
actually contained to one file, and that a page-by-page diff against
upstream is worth doing systematically, not just when something looks
obviously wrong:

1. **Linked References breadcrumbs ran together with no separator**
   ("How to Use AthensMarkup Features" instead of "How to Use Athens >
   Markup Features"). Root cause: `node_page.cljs` rendered
   `BreadcrumbItem`s with no `BreadcrumbSeparator` between them at all -
   unlike the missing-`&` bug class, this one wasn't about a dead CSS
   rule, it was a structurally incomplete v2→v3 migration.
   Chakra v3's Breadcrumb has no automatic CSS-inserted separator
   (confirmed by reading `node_modules/@chakra-ui/react`'s
   `breadcrumb.js`: `BreadcrumbSeparator` is a real, separate compound
   part that must be rendered explicitly) - v2 may have handled this
   differently, or it was simply never carried over. Fixed by wrapping
   items in `BreadcrumbList` and interposing `BreadcrumbSeparator`
   between them (built with `mapcat`/index-checked `cond->`, not
   `interpose`, so separator keys are stable across renders rather than
   regenerated every time).

2. **Hashtag rendering had a large, wrong gap** (`#  Welcome` instead of
   `#Welcome`). Root cause: `parse_renderer.cljs`'s `:hashtag` renders a
   `Button` with two children (a "#" `Text` and the tag title `span`) -
   Chakra v3's *default* Button recipe (not this codebase's theme
   override, Chakra's own built-in one, see
   `node_modules/@chakra-ui/react/dist/esm/theme/recipes/button.js`)
   applies `display: inline-flex` plus a sized `gap` meant for
   icon+label spacing. With two children instead of an icon+label pair,
   that default gap became a large unwanted space. Fixed with an
   explicit `:gap 0` on this specific Button usage.

3. **Collapsed blocks with children lost their hollow-ring bullet** -
   rendered as a small plain filled dot indistinguishable from a
   leaf block, instead of a larger hollow ring (upstream's actual
   visual language for "closed, has children"). Root cause, the worst
   instance of the missing-`&` bug class found so far: `Anchor.tsx` had
   THREE levels of object nesting -
   `"&.closed-with-children": { "svg path": { transform, stroke, fill } }`
   - and the inner `"svg path"` key had no `&`. This didn't just fail to
   generate CSS silently (the All Pages/RightSidebar pattern) - it
   generated three genuinely malformed, empty rules:
   `.css-xxx transform.closed-with-children { }`,
   `.css-xxx stroke.closed-with-children { }`,
   `.css-xxx fill.closed-with-children { }` (confirmed via
   `document.styleSheets`) - the leaf property names (`transform`,
   `stroke`, `fill`) ended up spliced into the *selector text itself*.
   Fixed by flattening to one level (`"&.closed-with-children svg
   path": { transform, stroke, fill }`) and adding `&` to the two
   sibling `"svg"`/`"svg path"` keys at the same level, which had the
   same underlying problem (silently dead, just not malformed-looking).
   Verified via computed style: `pathTransform` now reads
   `matrix(1.25, 0, 0, 1.25, 0, 0)` and `pathFill: "none"` on a real
   closed-with-children bullet, `"none"` transform and solid fill on a
   plain leaf bullet.

Added a `test/visual` Welcome page case covering all three (breadcrumbs,
hashtags, and nested-block bullets together) - the only one of this
suite's pages that exercises all three at once, which is exactly why it
had been the gap. Getting its baseline right took one more determinism
fix: the seed fixture actually ships *multiple* daily notes (e.g.
"August 03, 2026" alongside "August 04, 2026", not just "today"), and
the All Pages test's fixed-timeout wait could screenshot before the
reactive list had finished loading all of them, silently baking an
incomplete row set into the baseline and then flagging every later,
more-patient run as broken. Replaced the fixed wait with
`waitForAllPagesRowCountStable` - polling until the row count stops
changing across consecutive checks - and confirmed determinism across
multiple genuinely fresh-server runs (`CI=true`, which forces
`reuseExistingServer: false`) rather than trusting local runs that can
silently reuse a long-lived, state-accumulating dev server between
invocations.

**Broader takeaway**: found across two separate investigation sessions
now (All Pages, then Welcome), in five different files
(`AllPagesTable.tsx`, `RightSidebar.tsx`, `node_page.cljs`,
`parse_renderer.cljs`, `Anchor.tsx`) - this bug class is not rare. A
repo-wide grep for `css={{` combined with any nested key that doesn't
contain `&` (excluding intentional literal CSS custom properties like
`"--foo"`) would be worth running once, deliberately, rather than
finding the remaining instances one page at a time.

## Ran that repo-wide sweep - eleven more instances, same missing-`&` bug

Did exactly what the takeaway above suggested: `grep -rn '"[^"]+"\s*:\s*\{'`
across every `.tsx` file with a `css={{` prop, then manually classified
each match as a genuine selector (needs `&`) vs. a legitimate literal
key (CSS custom properties like `"--foo"`, or plain style-object maps
unrelated to any `css` prop, like Taskbox.tsx's `STATUS` lookup table).
Found and fixed eleven more instances of the same bug across ten files:

- **`Widget.tsx`** - the sidebar widget collapse chevron never animated
  its rotation between open/closed states (icon size itself was fine -
  `IconButton`'s own recipe already provides implicit icon sizing, same
  reason `Toggle.tsx` below wasn't a sizing bug either).
- **`Toggle.tsx`** - the same "never rotates" bug for the block
  expand/collapse triangle shown on every block with children in the
  whole outliner. Verified directly: `getComputedStyle(svg).transform`
  read `"none"` both before *and* after clicking to toggle a block open.
- **`PropertyName.tsx`** - the block-property marker icon (two-dot
  bullet), identical three-part structure to Anchor.tsx's bullet (icon
  sizing + circle fill/stroke styling), same missing-`&` bug.
- **`Taskbox.tsx`** - three separate instances: the animated
  status-icon's sizing (`svg`/`path` inside `STATUS_ICON_PROPS`), the
  status-menu's hover-dims-icon effect (compounded with the
  double-nesting mistake also found in Anchor.tsx - a nested key under
  an already-`&`-anchored parent still needs `&`, or must be flattened
  to one level), and the dropdown chevron's stroke width.
- **`Comments.tsx`** - the comment thread's anchor-icon hover/active
  color transitions never applied (both keys missing `&`, one also
  missing it as a bare `:hover` with no element to anchor to at all).
- **`AppToolbar.tsx`** - Electron-only: buttons/links inside the
  draggable title-bar region weren't actually excluded from the drag
  region (`WebkitAppRegion: "no-drag"` never applied). Verified fixed:
  `document.styleSheets` now shows
  `.css-xxx button, .css-xxx a { app-region: no-drag; }`.
- **`Query.tsx`** - two compounded bugs in one rule: missing `&`, *and*
  a missing `.` before `chakra-button__icon` (parsed as a nonexistent
  tag-name selector instead of a class selector).
- **`LocationIndicator.tsx`** - two more missing-`&` instances (text
  truncation and icon alignment in the toolbar's breadcrumb/location
  display).
- **`BlockFormInput.tsx`** - block-editing-mode layout overrides and
  presence-avatar positioning within an editing input, both dead.
- **`EmojiPicker.tsx`** - the largest single instance found: an entire
  ~35-property block theming the third-party `emoji-picker-element` web
  component (background, borders, button states, category headers, all
  keyed off Athens' actual light/dark semantic tokens) generated zero
  CSS. The emoji picker fell back to the library's own default styling,
  completely disconnected from Athens' theme - would have looked
  visually broken/inconsistent especially in dark mode.
- **`ProfileSettingsDialog.tsx`** - the profile color picker, already
  suspected but not confirmed in the entry above. Now confirmed and
  fixed: verified `.react-colorful`'s bounding box went from the
  library's default 200×200px square to the intended compact 136×48px
  horizontal strip.

Verified a representative sample directly (not just "no lint errors"):
Toggle's rotation transform actually changes on click now, AppToolbar's
rule appears correctly in `document.styleSheets`, and the color picker's
actual rendered dimensions match the intended compact layout. The rest
follow the identical, by-now-well-established mechanism and pattern.

Did **not** touch: `Content.tsx`, `Container.tsx`, `Page.tsx`, and
`NotificationItem.tsx`, all of which were already correctly `&`-anchored
throughout - useful confirmation that this bug came from individual
authors missing the convention on specific occasions, not from a
systemic misunderstanding of how the `css` prop works everywhere.

## The hashtag fix didn't fix the hashtag - a fourth bug on the same page

User feedback after redeploying the three fixes above, looking directly
at the live page: the bullet on "Links with..." sat at the top of the
"L" instead of centered, and "#Welcome" appeared to float above the
rest of the line. Asked directly: "does the diff cover these types of
differences" - a fair challenge, since neither the geometry checks nor
a whole-page screenshot review (eyeballed at normal zoom) had caught
either. They're baseline/line-height problems, not layout-fill or
overflow problems - a different failure shape than anything this
session's checks were built for.

Spun up the upstream oracle on a side port so the user could compare
directly themselves, and did the same: cropped, zoomed
(deviceScaleFactor 3) screenshots of the exact same line from both,
side by side. Immediately obvious once zoomed in far enough - not
subtle at all at the right zoom level, just invisible at normal
full-page screenshot review.

Root cause, confirmed via computed style before touching anything:
the `:hashtag` Button measured **40px tall with 16px horizontal
padding**, against a surrounding line-height of ~24px. `[[Welcome]]`
page-links, right next to it in the same sentence, render fine because
`render-page-link` uses a plain `<span>` (naturally inline, no box
model) - hashtags use a real Chakra `Button` for click handling, which
gets Chakra's default button *size* (md) regardless of `variant:
"link"` - padding and min-height meant for a real standalone clickable
control, not a word inside a sentence. That oversized, `vertical-align:
middle`-centered box is what visually "floats" above the line; the
bullet on the same row wasn't a separate bug at all, it was reacting to
the same inflated row height and appeared to move relative to it.

Fixed with `:padding 0 :height "auto" :minHeight "auto"` on the
hashtag Button (alongside the `:gap 0` from the earlier fix). Verified
directly: row height dropped from 40px to 26px (matching the
surrounding text), hashtag `padding` computed to `0px`, and a zoomed
screenshot comparison against upstream now matches almost exactly -
bullet centered, hashtag on-baseline, no gap.

**Takeaway**: a whole-page screenshot at normal zoom is not the same
verification as looking at one line closely. Line-height/baseline
mismatches are real, common, and easy to miss at a glance - if a user
reports something "looks off" on a page that already passed visual
review, don't re-trust the same review method; crop and zoom into the
specific area instead, and compare directly against upstream at the
same zoom rather than reasoning about it in the abstract.

## A second inline-button-height bug, and making this class of bug mechanical

User feedback, spotted directly on the live redeployed page: too much
vertical space between the bold "How to Use Athens > Markup Features" /
"FAQ" group headings and the bulleted content below them. User's own
framing of the ask: find it, but more importantly, make the harness
catch this *mechanically* going forward - not by an AI (or a human)
looking at a screenshot and reasoning about whether the spacing "looks
right."

Measured every row's `getBoundingClientRect()` in the Linked References
block on both current and upstream. The row-to-row gaps were nearly
identical - the real difference was one element's own height: the bold
"Welcome" group heading measured 40px tall on current against 19px on
upstream, and that difference cascaded downward through every row
after it. Root cause: `References.tsx`'s `ReferenceHeader` is a plain
`Button variant="link"` with no padding/height override - the *exact
same bug* as the hashtag fix two entries above (Chakra's default button
*size* token, 0 16px padding + ~40px min-height, leaking through
regardless of `variant="link"`), just on a second, independently-broken
component. Fixed the same way: explicit `padding={0} height="auto"
minHeight="auto"`.

**Making it mechanical.** The naive version of "flag buttons that are
too tall" - any transparent, text-bearing `.chakra-button` with a
height/font-size ratio above some threshold - was tested directly
against the live page's real button inventory and rejected: sidebar nav
items ("Daily Notes", "All Pages"...), the profile/shortcut list
buttons, and the Linked/Unlinked References disclosure toggles are
*all* transparent, text-bearing, and sit at the same ~2.5-2.9
height/font-size ratio as the two real bugs - they're just correctly
sized that way, since they're real standalone clickable rows, not text
pretending to be plain. A global ratio check on that signal alone would
have been mostly false positives.

The actual discriminating signal, tested and confirmed empirically: a
button that renders *inline, embedded in running prose* - a page-link,
hashtag, or url-link sitting inside a sentence - always has a genuine
plain-text DOM sibling (a text node, or a sibling leaf element with
text content) in its parent. No legitimate standalone button anywhere
in the app has one; sidebar/toolbar buttons are always alone in their
own container. Filtering `geometrySanity()`'s check on
`hasPlainTextSibling()` before applying the height-ratio ceiling
(1.8x font-size, generous headroom over normal line-height's ~1.2-1.6x)
eliminates the false positives entirely while still catching the
hashtag bug's exact shape.

That signal doesn't reach `ReferenceHeader`, though - it's a
standalone heading-styled button, not literally inline in a sentence,
so it has no text-node sibling to key off. For this shape (a button
*intentionally* styled to look like plain text/a heading, structurally
alone in its row), added a second, narrower mechanism instead: a fixed
selector allowlist (`compactTextButtonSelectors` in manifest.json,
currently `.hashtag` and `.reference-header`) checked against the same
height-ratio ceiling. Both fixed components already had (or, for
`reference-header`, now have) a stable className for exactly this kind
of targeting - the same convention the hashtag fix already established.
Extend the allowlist the same way `maxIconPx`/`rowUnderflowTolerancePx`
grew from single bugs: when a new instance of "button styled as
text/heading, structurally isolated" is found, add its selector here.

Also added a `geometrySweep()` stop for the Welcome page itself
(clicking the sidebar shortcut, expanding Linked References) - this is
the only page in the whole sweep that renders breadcrumbs, hashtags,
page-links, and a reference-group heading together, and neither of
these two bugs (nor the earlier three in the same investigation) would
ever have been exercised by any other stop.

**Verified the check has real discriminating power, not just "runs
without erroring"**: confirmed zero violations on the current, fixed
DOM, and confirmed - from data already captured while diagnosing both
bugs directly - that the pre-fix measurements (ratio 2.86 for
`ReferenceHeader`, 2.5 for the hashtag) both clear the 1.8 ceiling by a
wide margin, and that the full inventory of real buttons on the page
(sidebar nav, disclosure toggles, shortcuts) all fall outside the
`hasPlainTextSibling()` filter and are never evaluated against the
ratio at all.

## A fourth instance, and a real process question: did we read the migration guide?

User feedback, still looking at the live page after all four fixes
above: "Linked References" (the disclosure toggle text itself, not the
group headings inside it) was still visibly less bold than upstream.
Measured directly: current computed `fontWeight: 500, fontSize: 14px`;
upstream `fontWeight: 600, fontSize: 16px`. Root cause: unlike every
other bug in this file, this one isn't a dead `&`-less selector -
`PageReferences`'s disclosure-toggle `Button` in `References.tsx`
simply never had an explicit `fontSize`/`fontWeight` at all, so it fell
back to Chakra's plain default button typography instead of the
heading-like weight/size upstream's version deliberately has. Fixed
with explicit `fontSize="md" fontWeight="semibold"`.

The user then asked directly: why has this taken five rounds to find,
would tests have helped, and - pointedly - did this modernization pass
actually read the Chakra v3 migration guide. Worth answering honestly
and on the record, not just in conversation:

**Checked, and the answer is no, not systematically.** Chakra's own
migration guide (https://chakra-ui.com/docs/get-started/migration)
states, as a *headline* documented breaking change: "All nested
selectors require the use of the ampersand & prefix... implemented for
[...] faster style processing and better typings." That single sentence
would have predicted essentially every bug found across both the All
Pages and Welcome page investigations - 16+ instances across 12 files,
all the exact same rule violated. It was never an obscure edge case;
it's the first thing v3's own docs tell you changed about styling.

Checked why this wasn't caught at the time: this file's own Phase G
entry (above) describes the actual process used - "a build →
boot-check → fix-next-crash loop repeated roughly twenty times until
`playwright-boot-check.mjs` came back clean." That loop terminates the
moment nothing *crashes*. A silently-dropped CSS rule doesn't throw an
error, doesn't fail a boot check, and isn't caught by anything that only
asks "did it render without exploding" - which is structurally all that
process could ever have caught. The migration guide was cited as a
principle in `MODERNIZATION_PLAN.md`, but the execution that actually
ran was crash-driven, not guide-driven, and crash-driven verification
is categorically blind to this entire bug class.

**Would tests have helped - yes, but not the pixel-diff suite first.**
The visual regression baselines built earlier this session only catch
drift *from themselves* - they don't validate correctness against
upstream unless a human (or AI) deliberately puts them side by side,
which is exactly the blind spot that let every one of these bugs
through an already-"passing" visual review. The test that would
actually have caught all of this, cheaply, at the time the migration
happened: a **static** check with no browser and no build. Added one -
`scripts/check-css-prop-selectors.mjs`, an AST-based (`@babel/parser`)
scan of every `css={{...}}` prop for a nested selector key missing `&`,
wired into `yarn lint` and a new CI step in the `test` job (~0.3s
runtime; the existing `lint` CI job deliberately skips Node setup for
speed, so a Node-based check needed a different home).

Building this check surfaced its own lesson: a naive "flag any
selector-shaped key" heuristic produced ~200 false positives on
ordinary Chakra style props (`display`, `position`, `transform`,
`fill`, `stroke`, `content`, `background`, ...) - single lowercase
words that are also legitimate CSS property names, not selectors.
Narrowed to an explicit, bounded allowlist of actual HTML tag names
(`svg`, `path`, `circle`, `button`, ...) rather than "any lowercase
word," and deliberately excluded `p` from that allowlist despite being
a real tag - it collides with Chakra's extremely common `p` (padding)
shorthand, and the two false positives this produced were both
`p={0}`-shaped padding props, not paragraph-tag selectors. Verified
both directions before trusting it: a clean pass on the current
(already-fixed) codebase, and a temporary scratch file containing the
exact original AllPagesTable-shaped bug (`"[role=row] >
*:nth-of-type(1)"`, no `&`) correctly flagged and then removed.

**The honest summary**: five rounds of user-driven, one-page-at-a-time
discovery is the direct, measurable cost of not having checked the
documented breaking change against actual usage before calling the
migration done. That gap is closed now, going forward - not by
promising to look more carefully next time, but by a script that runs
in under a second and cannot be skipped by CI.

## Beta-completion research, monetization removal, and a visual-harness gap it exposed

With the modernization work itself essentially done, the user asked for
a proper accounting of the eight "Experimental Feature Flags" this repo
inherited from upstream (Comments, Tasks, Queries, Reactions,
Notifications, Properties, Cover Photo, Time Controls) plus the REST
API, context-menu system, and Remote Backups - none of which had ever
graduated out of "not ready for prime time" before upstream went dark
in 2022. Three parallel background `Explore` agents investigated
disjoint slices of this (Tasks/Queries; Notifications/Comments/
Reactions; REST API/context-menu/misc), each returning file:line-cited
findings independently, synthesized into `BETA_COMPLETION_ROADMAP.md`.
React 18 was explicitly excluded from that review - it's fully
superseded by this session's own Phase F (React 18->19) work, not a
leftover beta item.

That research turned up Remote Backups as pure vaporware: a permanently
`{:disabled true}` Settings section promising "Coming soon to paid
users and sponsors," wired to nothing. The user's response: "given the
self hosted shift we can remove the monetization idea. I don't want to
charge for anything." Removed `remote-backups-comp` outright, and while
doing so found a second, previously-unmentioned monetization surface in
the same file - `email-comp`, an OpenCollective donor-email
verification UI (Submit/Reset buttons) whose `handle-submit-email`
called an external AWS Lambda to verify a linked donor email and unlock
the "coming soon" messaging. Removed both together, along with the
requires that only existed to support them (`cljs-http.client`,
`cljs.core.async` + the `go` require-macro, `athens.util/toast`,
Chakra's `ButtonGroup`). Verified via `clj-kondo` (clean), the JVM test
suite (170 passing), a clean shadow-cljs build, and a direct Playwright
screenshot of the rendered Settings dialog.

**The harness gap**: regenerating the Settings visual-regression
baseline should have been routine, but along the way the *stale*
baseline (still showing the removed OpenCollective section) was
accidentally left in place for one `CI=true npx playwright test`
run - and it **passed**, twice, against a live page that had genuinely,
substantially changed. Diagnosed directly rather than assumed: dumped
both PNGs and compared them with ImageMagick outside of Playwright
entirely - `compare -metric AE -fuzz 20%` measured 17786 differing
pixels, `-fuzz 0%` measured 34253, against 624,000 total pixels in the
800x780 capture. That's ~2.85% to ~5.49% of the image, both clearly
over `playwright.visual.config.ts`'s configured
`maxDiffPixelRatio: 0.02` (2%) - yet Playwright's own `toHaveScreenshot`
comparator called it a match.

**Root-caused, not left open.** Reproduced deliberately and cleanly:
restored the old baseline against the live, genuinely-changed page and
confirmed the pass again, then forced Playwright itself to report its
internal pixel count by temporarily overriding the assertion's options.
At `threshold: 0` (strict per-pixel color equality, the value that
matches what ImageMagick's `-fuzz 0%` approximates) it reported **21784
pixels, ratio 0.0349** - a clean fail, matching the outside measurement.
At the *default* `threshold` (Playwright's own default is 0.2 - looser
than the `pixelmatch` library's own default of 0.1 - and
`playwright.visual.config.ts` had never overridden it, only
`maxDiffPixelRatio`) it reported **9855 pixels, ratio 0.0158** - under
the 2% bar, hence the silent pass. `threshold` and `maxDiffPixelRatio`
are two independent knobs: `threshold` decides, per pixel, whether a
color difference counts as "different" at all *before* any ratio is
computed; `maxDiffPixelRatio` then caps what fraction of already-counted
differences is tolerable. Leaving `threshold` at Playwright's lenient
default let more than half of this regression's real pixel differences
get discarded before the ratio check ever ran - the config's own
comment at the time even said the 0.02 setting was "generous relative
to the default (0.2)," conflating `maxDiffPixelRatio`'s default (unset,
i.e. unlimited) with `threshold`'s default (0.2, a different setting
entirely). That mix-up is the actual root cause.

**Fixed** by pinning `threshold: 0.1` (matching `pixelmatch`'s own
default rather than Playwright's looser override) in
`playwright.visual.config.ts`, alongside a corrected comment explaining
both knobs so the same conflation doesn't recur. Verified in both
directions: with the old baseline restored, the fix now correctly fails
the test (real regression caught); with the correct baseline restored,
two full clean runs of the 6-test suite pass with no false positives
from anti-aliasing/font-hinting noise (a third run, mid-investigation,
did show two unrelated All Pages failures that vanished both in
isolation and on immediate re-run - consistent with this suite's own
documented cross-test ordering/dynamic-content flakiness, not something
the threshold change introduced).

## Identity was bolted on, not co-designed - an evidence-based assessment, a mandatory-auth breaking change, and a live migration

While planning the Reactions permission model (previous segment), the
user pushed back on treating "some code paths reconcile identity, some
don't" as scattered bad patching rather than a real architectural gap,
and asked for an assessment using this repo's actual tooling (serena's
LSP reference-mapping, git history, full-repo greps) rather than
impressions - and, if the hypothesis held, a plan for doing it correctly
and its implications for every beta feature.

**The assessment, confirmed, not assumed.** Presence
(`athens.self_hosted.presence.*`, the WS `:presence/hello`/`:presence/update`
protocol, self-reported `:username`) was built 2021-05 through 2021-10 and
left untouched for almost five years. The entire accounts/admin/invite
system - data model, password login, OIDC, admin routes, WS identity
handoff, frontend UI - was designed and shipped in a single ~7-hour
session on 2026-07-31 (`git log`), staged against `docs/AUTH_DESIGN.md`,
a design doc written that same day and titled, verbatim: "scoping
only - not implemented this pass." Its own "Enforcement architecture"
section anticipated a role check being needed in the content-write path
(`atomic-op-handler`) - that check was never added; the doc predicted
its own gap and the code matched the prediction exactly.
`find_referencing_symbols` on `:auth/current-user`: 4 references total,
all internal to the auth namespace or the one Settings admin panel it
gates. `:presence/current-user`/`:presence/current-username`: broad and
load-bearing across block rendering, comment authorship, task "assigned
to me" filtering, and the identity stamped on every outgoing write event.
Every content feature checked (comments, tasks, notification routing,
block edit history) keyed off presence pseudo-identity or worse - a
hardcoded 5-name `@mention` list unrelated to real accounts, and a
*third*, independent identity mechanism for the REST API (arbitrary
HTTP-Basic username + shared instance password, no relation to
`:user/uid` at all). Most tellingly: even after the accounts feature
shipped, the server-side event-write path
(`common_events.cljc`'s `add-presence`) only ever stamped a bare
`:event/presence-id` *string* onto every event - never `:user/uid`, even
for a fully authenticated session. `:op/atomic` (every block edit) was
handled server-side with no `http-session` in scope at all, unlike
`:presence/hello`, confirmed by reading `web.clj`'s `valid-event-handler`
directly. This wasn't a matter of migrating old data onto an
already-correct system - the write path itself had never been fixed.

**The user's direction, once confirmed: no fallback, no nullable
identity - a breaking change, accepted.** Not "graceful migration with an
anonymous escape hatch." Two more research passes answered the concrete
questions this raised: (1) what does "mandatory auth" actually require
removing, and does the client-side gate/bootstrap/e2e test setup already
work the real-accounts way or need rebuilding (answer: already built
correctly - `:auth/status`'s state machine never dispatches
`:remote/connect!` on a failed session check, `/auth/bootstrap` is
independent of any shared secret, and `test/e2e/utils.ts`'s
`ensureLoggedIn` already logs in for real - the removal list was short
and precise: `presence.clj`'s shared-password fallback, `web/api.clj`'s
Basic-auth scheme, and the config/Helm-chart plumbing behind them); and
(2) can historical data even be migrated, given Fluree's event log is
genuinely immutable (`event_log_migrations.clj`'s `:immutable` spec -
confirmed: `event/data` can be set once per entity and never rewritten).
Answer: yes, by reusing the exact export -> transform -> replay pattern
already proven for the Fluree 1.x->2.0.3 cutover, since transformed data
only ever gets written into a *fresh* ledger, never mutated in place.
Asked the user how to attribute pre-existing content with no reliable
mapping to any real account (presence usernames can collide or be
reused, and nothing durable disambiguates them) - fuzzy-matching, a
self-service claim flow, and a clean-slate reset were all on the table;
the user picked the simplest, most honest option: attribute it all to
the bootstrap admin account, no heuristics.

**Implementation** (`feat(auth): make identity mandatory`, this
session): `presence.clj`'s `hello-handler` now requires a resolved,
active account outright. `web/api.clj`'s REST auth checks real accounts
(email + password via `web.auth/user-by` + the already-used
`buddy-hashers`) instead of a shared secret. Every `:op/atomic` event is
now stamped with the sender's real `:user/uid`, read from the
per-channel session `clients.clj` already cached at hello-time (no new
plumbing needed) and linked via a new `:event/user` ref
(`common_db.cljc`'s `v5-schema`) - deliberately kept separate from
`:event/auth`'s existing `:presence/id` entity, because `:user/uid` is
`:db.unique/identity`: asserting it as a bare attribute on a fresh
event-ref entity would have upsert-merged that entity into the real
account entity instead of referencing it, corrupting both. `process-event!`
moved from `web.api` to `web.datascript` to let `web.api` depend on
`web.auth` (for the real-account check) without a require cycle, since
`web.auth` already depended on `web.api` for that one function. All
now-dead shared-password plumbing removed outright, including the Helm
chart's `existingSecret`/`ATHENS_PASSWORD` wiring - leaving a
security-sounding config knob that silently no-ops is worse than
removing it. Verified: clj-kondo clean, 172 JVM tests (5 new), shadow-cljs
build clean, 13/13 e2e tests (already account-based, needed no changes),
9/9 Helm chart unit tests.

**The migration, and a real bug it caught before it reached the live
ledger.** `scripts/migrate_legacy_identity.clj` backfills `:event/user-uid`
onto historical events. First attempt: leave events that predate the
admin account's own creation unstamped, on the reasoning that there's
no honest identity to assign them. A replay dry-run (build a fresh
DataScript conn, replay the transformed export through it exactly like
`components/datascript.clj`'s real boot path, before touching the live
ledger) failed immediately: `Nothing found for entity id [:user/uid
"..."]`. The actual live ledger's very first two events were seed
content (the Welcome page paste) - created before the E2E test bootstrap
had run `:user/invite`. Stamping `:event/user-uid` on an event that
predates its own referenced account's existence produces an
unresolvable forward reference, because each event is transacted
individually in ledger order and a `:event/user` lookup-ref must resolve
against the db state *at that point*, not the final state. Reported this
to the user with the fix I'd already written (skip stamping pre-account
events, leave them genuinely unattributed) - the user wanted a cleaner
outcome instead: move the admin's `:user/invite`/`:user/complete-invite`
events to the front of replay order, so every other event, including the
seed content, can be honestly and technically-validly attributed. Verified
via the same dry-run harness before rerunning against the live ledger a
second time - clean replay, 640 datoms, Welcome page present, admin
account resolves, and the Welcome page's own `:block/create` event
correctly links `:event/user` back to the admin.

**The live cutover**, following the exact archival pattern from the
Fluree 1.x->2.0.3 cutover: stopped the athens app container (quiesce
writes), exported the live ledger and confirmed its hash matched an
earlier inspection export (proving no drift), transformed it, archived
the pre-migration Fluree volume untouched
(`athens-data/fluree-pre-identity-archive-20260806`) rather than
deleting it, stood up a fresh empty ledger, loaded the transformed
events, and confirmed the reload was a byte-for-byte-equivalent set (not
literal bytes - `pr-str` map key ordering isn't stable between separate
reads of structurally-identical data, confirmed directly rather than
treated as a red flag) to the transformed export. Rebuilt the uberjar
and Docker image with the mandatory-auth code (tag `fix15`) and started
the app against the migrated ledger: clean boot, all 16 events replayed
in the new order, internal knowledge-graph health check passed, and a
real HTTP login against the live instance returned the correct admin
identity - the full stack verified working end-to-end, not just
"container reports healthy."

**A process note, twice in one segment**: the JVM running `athens-cli`
(a host-side client talking to the Dockerized Fluree server over the
network, not something running inside Fluree's own container - worth
being precise about, since it wasn't obvious from the outside) needs
Java 17 for the same long-documented `fluree/db`-via-Netty reason as
this session's earlier Fluree work, but that requirement had never been
encoded anywhere `athens-cli` itself was invoked from - only in
one-off rehearsal/verification scripts. Rediscovering and manually
exporting `JAVA17_HOME` by hand each time it was needed was flagged
directly as wasted effort ("the java thing should be set by some
script"). Fixed for real: `scripts/athens-cli.sh` wraps the tool and
applies it automatically, wired into `package.json`'s
`cli:save`/`cli:load`/`cli:recover` so this is now automatic infrastructure,
not tribal knowledge. Separately, a cosmetic Netty/JPMS warning
(`PlatformDependent0` failing to reach `jdk.internal.misc.Unsafe`)
appeared under *both* JDK 17 and JDK 25 without affecting correctness -
checked Netty's own issue tracker before assuming a newer Netty would
fix it (it wouldn't: near-identical open reports span Java 9 through
Java 24, this is an ongoing JDK-vs-Netty tension with no resolved
version) and applied the maintainer-recommended fix
(`--add-opens java.base/jdk.internal.misc=ALL-UNNAMED`) globally in
`deps.edn` instead of chasing a dependency bump that wouldn't have
helped.

## Feature-level adoption of real identity - mentions, comments, tasks, reactions

Direct continuation of the identity-architecture work above. Mandatory
auth and the live migration closed the *foundation* - every write is now
durably attributed to a real account - but nothing yet *used* that for
anything: mentions still matched a hardcoded 5-name list, comments still
had no server-side authorization, task assignment was still free text
with no connection to any account, and Reactions still keyed on presence
usernames. The user's instruction, once the earlier assessment confirmed
the gap: "complete it."

**The blocking discovery that reshaped the plan**: mentions and task
assignment both need one user to reference *another* user by name. The
only existing way to list accounts, `/api/admin/users`, is admin-only
(`web/admin.clj`'s `wrap-require-admin`) - a regular member had no way to
even see the list of other members. Building the mention/assignee
features on top of that route would have meant either making them
admin-only (bad UX) or accidentally exposing admin-only data (email,
invite tokens, status) to every member. Fixed properly, not worked
around: a new, narrower `web/users.clj` route
(`GET /api/users`, `:user/uid` + `:user/display-name` only, active
accounts only) gated by a new `wrap-require-user` (any authenticated
account, not just admin) - factored `web.auth/active-session-user` out
of `web.admin`'s `current-admin` so this "resolve session -> look up ->
check :active" logic, duplicated before, now exists in exactly one
place, shared by both admin and non-admin gates.

**Mentions**: `comments/core.cljs`'s hardcoded `athens-users` list became
a `defn` reading the new directory reactively - `get-all-mentions` and
everything downstream (thread membership, notification routing) needed
no changes at all, since they already just consumed a vector of
`"[[@Name]]"` strings; only the *source* of that vector was ever broken.

**Comments got real, tested server-side authorization** - the first
actual enforcement this session's identity work made possible, not just
documented as an accepted gap. `web.datascript/authorized?` rejects a
`:block/save`/`:block/remove` targeting an existing comment whose
recorded author (`:block/create`'s `:event/user`) resolves to a
*different* account than the sender - looked up via the same
`common-db/get-entity-type` helper already used elsewhere for exactly
this "what kind of block is this" check, not new query machinery. Six
new tests, including two that matter more than they look: a different
account can freely edit an *ordinary* (non-comment) block, proving the
check doesn't overreach into a general ACL system, and a comment with no
recorded author at all (pre-migration/legacy content) stays editable by
anyone rather than retroactively locking out content the migration
couldn't attribute.

**Tasks**: `:task/assignee` moved from a raw textarea (anyone could type
any string, connected to no real account or even a real person) to a
picker against the directory, mirroring `task-priority-view`'s existing
`Select` pattern already sitting right next to it in the same file
rather than inventing a new UI idiom. Storage format is unchanged - still
a `[[@DisplayName]]` page-ref, the same convention `@mentions` already
use - only the input mechanism changed, so nothing downstream (task
list filtering, "assigned to me") needed touching.

**Reactions**: `toggle-reaction`'s `user-id` became the real `:user/uid`
(client reads it from `:auth/current-user` - which required a small,
easy-to-miss fix: `login-response`/`session-handler` in `web/auth.clj`
never actually put `:user/uid` in their response bodies, so the client
had no way to know its own account's uid at all until this). That
surfaced a real UX regression risk flagged back when Reactions was first
planned: `Reactions.tsx`'s tooltip renders `formatList(users)` directly -
switching the identity value from a readable presence username to an
opaque uid would have shown raw uid strings to viewers. Fixed by having
`reactions.cljs`'s `props->reactions` resolve each stored uid to a
display name via the same directory and pass a parallel `DisplayName[]`
array alongside the identity array, rather than only fixing the identity
and leaving the display broken.

**What's deliberately still open, precisely why documented in code, not
just here**: comments got real op-level authorization because a comment
op is a plain top-level `:block/save`/`:block/remove` targeting a block
tagged `:entity/type "[[athens/comment]]"` - cheap to detect. Reactions
don't have either property: `toggle-reaction` dispatches through
`:graph/update-in`, which wraps the actual save/remove inside a
`:composite/consequence`, so `authorized?`'s current top-level-only check
never sees it, and a reaction leaf node carries no `:entity/type` marker
to recognize by content-type at all - it would need to be recognized by
*path shape* (`:reactions -> emoji -> user-id`) instead. Real, separate
work (unwrapping composite ops generally, or a path-shape-aware check),
not attempted here - `reactions.cljs`'s permission-model comment and
`REACTIONS_GRADUATION_PLAN.md` both spell out the exact reason so it
isn't mistaken for an oversight later.

Verified: clj-kondo clean across `src`+`test`, 174 JVM tests (6 new),
`tsc --noEmit` clean, shadow-cljs build clean, 13/13 e2e.

---

## A single, unbypassable path for identity claims - closing the gap the previous entry left open on purpose

Prompted by a much narrower ask - "plan out the work required for the last
part of reactions" (server-side authorization for removing someone else's
reaction, the gap the previous entry documented and deliberately deferred).
Scoping that plan surfaced the user's real concern: *"This means there is a
second path for writing user id - this means the last plan is not
complete... use the tools and audit the code again and draft a plan to
actually complete the identity work so that there is a 'SINGLE' way to claim
identity."* Two full audits (every client-embedded identity value app-wide;
every server-side write entry point) turned up findings well beyond
reactions - two of them critical enough to undermine the mandatory-auth
foundation from the previous entry outright.

**What was actually broken, worse than "reactions can't check removal
authorship":**

1. **A WS client could forge its own server-side identity outright.**
   `presence.clj`'s `:presence/update` handler did
   `(swap! clients/clients update channel merge args)` with no field
   whitelist - a client could send `:user/uid "<victim-uid>"` in the same
   payload as a legitimate color change, and `atomic-op-handler` would then
   stamp *every subsequent event* from that connection with the forged uid.
   The REST path was unaffected (Basic-Auth re-verified fresh every
   request), but this defeated mandatory-auth for WebSocket connections
   specifically - the exact mechanism the previous entry's migration was
   built to guarantee.
2. **`authorized?` (comment authorship) only ran on one of six write
   paths.** `/api/path/write`, `/api/admin/*`, `/auth/*`, `/oidc/complete`
   all called `process-event!` directly, which had zero authorization -
   concretely provable: a non-admin account authenticated only via
   Basic-Auth could overwrite any other user's comment through
   `/api/path/write`.
3. **Composite-wrapped ops bypassed `authorized?` even on the WS path.**
   The check only ever inspected the top-level `:op/type`. Since
   `graph-ops/build-block-save-op` itself composite-wraps a save whenever
   the new text introduces a `[[page link]]` to a not-yet-existing page,
   an entirely ordinary comment edit could already slip past the check
   that exists specifically to protect comments.

**The fix, in the shape the user asked for**: not three patches, but one
function - `athens.self-hosted.auth/active-session-user` - made the *only*
place in the codebase allowed to resolve a trusted identity, with every
write path routed through it, live, on every operation. Concretely:
`presence.clj`'s `resolve-session-user` turned out to be a byte-for-byte
duplicate of `web/auth.clj`'s `active-session-user` (built during the prior
migration specifically to be the one shared place - `presence.clj` was
just never migrated to call it), which was itself confirmation of the
user's diagnosis. `active-session-user` was moved to the low-level
`athens.self-hosted.auth` namespace (not `web/auth.clj`, which depends on
`web/datascript.clj` for `process-event!` - the reverse dependency would
have been a cycle) so `web.datascript/atomic-op-handler` could call it
fresh against the live db on every op, instead of trusting
`clients/get-client-session`'s mutable, WS-writable cache. `authorized?`
itself moved into `exec!` - the one function every write path (WS and
REST/admin/auth/OIDC alike) already funnels through - and now flattens the
incoming op via the already-existing, already-proven
`graph-ops/extract-atomics` before checking, so a `:composite/consequence`
can no longer hide a save/remove from the check regardless of why it got
wrapped.

**Reactions, finished last, closed both directions at once.** The user's
own framing - *"any api that allows a user id claim other than the
authenticated path would obviously wrong"* - applies symmetrically to
forged adds, not just forged removals, so both were closed in the same
pass rather than deferring add. The mechanism: a reaction leaf is
recognized by path shape (`:reactions -> emoji -> user-id`, via
`common-db/property-key`/`get-parent-eid` ancestry) rather than by an
`:entity/type` marker it doesn't have. The genuinely fiddly part was adds:
`authorized?` runs *before* the composite transacts, so a brand-new
reaction's path segments don't exist in db yet at check time - the fix
reads the claimed user-id from the sibling `:block/new` op in the same
flattened event instead (its `:block/position :relation :page/title` is
exactly the key that op is about to create), unifying "does this leaf
already exist" and "is this leaf about to be created" into one ancestry
walk that works either way. Removing a whole emoji-node or the entire
`:reactions` container at once required the extra step of walking back
*down* via `:block/_property-of` to confirm every descendant leaf's
claimed id belongs to the remover - otherwise removing a shared group
would have been a side-channel for deleting just one other person's
reaction.

**Verification asked for something more specific than "tests pass":**
proving the *root* fix, not the defense-in-depth patch on top of it - a
new test seeds a WS connection's cached session with a deliberately
*wrong* `:user/uid` (simulating what `:presence/update` could previously
force) and confirms the durably-stamped identity still comes from the
live `active-session-user` resolution against `http-session`, never the
cache. A second new test calls `process-event!` directly (bypassing
`atomic-op-handler`/the WS path entirely, matching exactly how
`/api/path/write` reaches it) to prove the REST-shaped bypass is closed
independent of which route mounted it. A third builds a hand-assembled
composite (an unrelated page-creation op sitting next to a comment-hijack
`:block/save`) to prove the flattening closes the composite bypass, not
just the reactions case it was motivated by.

Live exploit smoke test, not just unit tests, since this touches the
live-deployed write path directly: built and deployed a new image, created
two throwaway accounts via the real admin API, and drove the *actual*
`:op/atomic` WS protocol (a small standalone Clojure script using
`java.net.http`'s WebSocket client plus the project's own
`common-events/serialize`/`deserialize` and op-builder functions, since the
wire format is transit, not JSON) against the running server. All eight
scenarios matched expectation: page/comment creation accepted, a direct
comment hijack rejected, the same hijack wrapped in an unrelated composite
rejected, a forged reaction claim rejected, an honestly-claimed reaction
accepted (proving the check isn't a blanket reject), and a third-party-id
reaction claim rejected. One real bug surfaced only by scripting the *real*
wire protocol rather than calling functions directly: a property key
(`:relation {:page/title k}`) must reference an existing page node, or the
resolver throws "Nothing found for entity id" - the high-level
`graph-ops/build-block-new-op` helper auto-creates that page via
`build-location-op`, but this script's ops were built with the low-level
`atomic/make-block-new-op` directly (no client-side db to give the
high-level helper context), so the auto-created `:page/new` was missing.
Not a server bug - a reminder that Athens' "property key" is a real page
reference, not just an arbitrary string, which the production client-side
code (`graph-ops/build-path`) already handles correctly and unit tests
using the same high-level builders never would have caught missing.
Revoked both throwaway accounts after the smoke test; the handful of
clearly-labeled "WS Smoke Test" pages/blocks they created were left in
place as harmless.

Verified: clj-kondo clean on `src` (`npm run lint`'s actual scope, per
`package.json` - `clojure -M:clj-kondo --lint src`; linting `test` too
surfaces 28 pre-existing warnings unrelated to this session's files,
confirmed by lint clean on `src` in isolation), 180 JVM
tests (10 new: WS-cache-vs-live-session, REST-path-bypass,
composite-flattening, and a reaction add/remove/forgery/control suite),
shadow-cljs release build clean, live 8/8 exploit smoke test against a
freshly deployed image with two real throwaway accounts.

## Unified `/api/v1` (reitit + malli + OpenAPI) and two harness bugs it surfaced

Built a versioned external API (`web/api_v1.clj`) around one deliberate
design decision: `POST /api/v1/ops` accepts the *same* op/composite-op JSON
the WS protocol speaks (the existing `graph-schema/atomic-op` schema,
reused directly), not a second, independently-designed REST resource
vocabulary that could drift from it. Personal Access Tokens
(`self-hosted/auth.clj`, salted SHA-256 - tokens are high-entropy and
re-verified every request, so Argon2id's deliberate slowness would be pure
latency cost) authenticate it; a new `op-type-role-authorized?` gate closes
a self-promotion hole the generic op-submission endpoint would otherwise
open (a `:member` token submitting `:user/update-role` targeting itself).
A generated OpenAPI spec + Swagger UI at `/api/v1/openapi.json`/`/docs`
(both unauthenticated by design - they describe the API's shape, not any
account's data). The legacy, feature-flagged, Basic-Auth `web/api.clj`
(`/api/path/*`) was removed outright rather than kept alongside it.

**Real bug found while wiring reitit middleware**: router-level `:data
:middleware` (the second arg to `ring/router`) is OUTERMOST relative to a
route's own `:middleware` vector - verified directly via a throwaway
two-middleware experiment. Coercion was originally registered at the
router level, meaning it ran *before* `wrap-bearer-auth` for every /api/v1
route: an unauthenticated `POST /api/v1/ops` with a malformed body got a
400 (with a leaked malli schema-validation error) instead of a 401,
established here as the actual root cause not it. Fixed by moving the
coercion middleware into the authenticated subtree's own `:middleware`
vector, ordered *after* the auth check.

**Two more real bugs found running the behavioral differential harness
against this work** (`scripts/behavior-harness.sh full` / `behavior/run-
differential.mjs`), neither caused by the API work itself, both dormant
because the harness had apparently not been run end-to-end since they were
introduced:

1. **`/auth/bootstrap`'s `bootstrap-token` requirement** (added earlier
   this session's identity work) was never wired into the harness's own
   test credentials. Three independent call sites -
   `scripts/playwright-boot-check.mjs`, `behavior/run-differential.mjs`,
   `test/e2e/utils.ts` - construct a bootstrap payload with no
   `bootstrap-token` field, so every one of them always got 403 ("Invalid
   or missing bootstrap token") on a truly fresh instance, never reaching
   the `any-users?` check their own comments assumed was the only gate.
   Diagnosed by bypassing Playwright entirely and hitting `/auth/bootstrap`
   directly with `curl` against a freshly started isolated backend - same
   403, ruling out anything Playwright-specific. Fixed by pinning a fixed,
   known, test-only token (`e2e-test-bootstrap-token-not-for-real-use`)
   in every backend config the harness starts (`scripts/isolated-
   backend.sh`, `behavior/docker/current.Dockerfile`, `package.json`'s
   `client:e2e:server`) and adding the matching field to all three
   credential payloads. The oracle container (built from an older, pinned
   commit predating the bootstrap-token requirement) needs no change - an
   extra, unrecognized body-params key is simply ignored there.

2. **`geometrySanity()`'s `inline-button-height-inflation` check** flagged
   two real, correctly-styled Settings-page buttons ("Log out", "Revoke")
   as false positives once the harness could finally reach that page. The
   check's original heuristic ("has any plain-text DOM sibling in the same
   parent") was too coarse: it was written to catch a Button rendered
   *inline within running prose* (a hashtag between two words in a
   sentence) but also matched the completely unrelated, common, legitimate
   pattern of a label `Text` sitting next to an action `Button` in a
   toolbar row or above/below it in a form - true for "Log out" (a
   separate, block-stacked `Text` paragraph above it in a plain `Box`) and
   "Revoke" (a `Text` label beside it in a `Flex align="center"` row).
   Neither is "text the button interrupts." Fixed by requiring BOTH
   conditions the check's own intent already implied but never encoded:
   the shared parent must be in normal document flow (not `display:
   flex`/`grid` - excludes the Flex-row "Revoke" case) AND the candidate
   text sibling's box must vertically overlap the button's (i.e. actually
   share a text line - excludes the block-stacked "Log out" case, since a
   full-width paragraph above a button never overlaps it vertically even
   though a naive "shares a parent" check can't tell the difference).
   Verified the fix doesn't regress the check's actual purpose by
   confirming it still requires genuine same-line overlap in a non-flex
   parent, exactly the hashtag-in-a-sentence shape the two already-fixed
   real bugs this check exists to catch (`parse_renderer.cljs`,
   `References.tsx`) have.

Verified: full JVM suite (202 tests, clean except the pre-existing,
deliberately-permanent `AUTH_SURFACE.edn` sign-off gate - not a real
failure, see its own test docstring), `npm run lint` clean, `npm run
client:dev-build` clean, and - after both harness fixes - a complete,
clean `behavior:full` run: shadow-cljs rebuild, 3/3 clean Playwright boot
checks, 13/13 e2e specs (1 flaky retry, the project's own documented,
non-regression flake pattern), and a full oracle-vs-current differential
with all 15 comparisons (functional scenarios, visual pixel-diff at 1.06%
against a 2% threshold, and geometry sanity) reporting `equal: true` /
overall `status: PASS` - direct, concrete evidence the API work changed no
UI behavior, not just an assertion that it shouldn't have.

## SecureStore graph/account split and transactional invitation delivery

Moved account, profile, role, status, password/OIDC credential, invitation,
PAT, and email-delivery state out of Fluree/DataScript into one SQLite-owned
SecureStore. The resolved backend stack is Xerial SQLite JDBC 3.53.2.0,
next.jdbc 1.3.1118, HugSQL core + next.jdbc adapter 0.5.3, Flyway 12.8.1 with
the SQLite database module, Angus Mail 2.0.4, and Resilience4j Retry 2.4.0.
All artifacts resolve together on the real application classpath. HugSQL is a
good fit only behind a domain boundary: generated functions and datasource
access stay in a private namespace while authorization-sensitive workflows own
their complete SQLite transaction in `secure-store.clj`.

Flyway 12's `validate` must not be called as a separate precondition on a fresh
database: an explicit pre-migrate validation reports the necessarily-pending
V001 migration as failure. `validateOnMigrate=true`, then `migrate`, then an
explicit post-migrate `validate` preserves checksum validation for applied
migrations and correctly admits a fresh schema. `mixed=false`, disabled clean,
versioned immutable SQL, and synchronous component startup make migration
failure a process-startup failure before HTTP can bind.

SQLite's connection invariants need to be datasource configuration, not
migration statements: foreign keys on every connection, WAL mode, a bounded
busy timeout, and IMMEDIATE transaction mode. The one-time invitation claim is
a conditional `UPDATE ... RETURNING`; account insertion and final consumption
are in the same transaction, so a uniqueness/credential failure rolls the
reservation back and concurrent claimants have exactly one winner.

Two SMTP details were worth testing directly. Angus' `MailConnectException`
lives in `org.eclipse.angus.mail.util`, not the SMTP package, and membership
lookup with a Clojure set returns the matched scheme string rather than a Java
boolean unless wrapped with `contains?`/`boolean`. Retry classification now
admits only network exceptions and SMTP 4xx responses, rejects authentication
and SMTP 5xx responses, and lets programming exceptions escape. Email invite
responses never expose their raw URL; expected delivery failure atomically
records a sanitized code and revokes, while an unexpected code defect leaves a
visible pending row for token-rotating administrator resend.

The final graph-surface audit also found a separate ingress path outside the
schema and operation registries: the legacy Roam JSON parser still translated
`email`, `create-email`, and `edit-email` keys into schema-less DataScript
attributes. DataScript accepts attributes that are absent from the declared
schema, so scanning only the schema/op vocabulary was insufficient. Those
identity-shaped import fields are now explicitly discarded, and the parser
actually omits mappings marked `nil` instead of transacting a `nil` key.

Verified: dependency resolution; fresh Flyway migration and post-validation;
216 JVM tests / 1,369 assertions with zero failures or errors (212 ordinary
tests plus the four real-socket listener tests); source clj-kondo clean; Helm
template/lint and 27/27 chart unit tests; a 3/3 clean Playwright boot check; and
a targeted Playwright SecureStore contract covering one-time link claim, no
email fallback, profile/directory state, PAT one-time disclosure, live role and
revocation checks, and last-admin protection. Both fresh development and
release ClojureScript builds completed; their four warnings remain in
third-party ClojureScript analyzer/spec-tools code.

## Chakra v3 context-menu positioning and icon geometry

The block context menu modernization compiled and remained semantically
clickable while being visually unusable: its box opened at viewport origin and
bare SVG icons expanded to roughly the menu width. The controlled
`anchorPoint` path did not populate positioner coordinates for the installed
Zag menu machine's programmatic-open path. It also reduced an element source's
full client rectangle to a point. The supported virtual-anchor seam now
provides the complete source rectangle to Floating UI, while pointer-backed
context clicks use a zero-size rectangle at the event coordinates.

The icon regression had a separate cause. The recipe used a bare `svg` key
instead of the nested `& svg` selector, and Chakra v3's inherited Icon recipe
does not supply the implicit one-em dimensions that v2 did. Menu SVGs now have
explicit one-em width and height.

The existing Playwright coverage missed both failures because it asserted only
semantic visibility and successfully clicked targets after Playwright
auto-scrolled them. Context-menu coverage now asserts viewport geometry for
both left- and right-click entry paths, bounds menu-row height, and bounds SVG
dimensions. This is the general modernization lesson: interaction tests for
floating or portalled UI need spatial invariants in addition to role/text
visibility. The CSS-selector linter still does not inspect theme recipe files,
so this regression is guarded by runtime geometry rather than static linting.

Verified: a fresh 4,090-file shadow-cljs build, all seven focused context-menu
and reaction Playwright tests, and three clean browser boots against the
isolated in-memory backend.

## Two more Chakra v3 crashes, invisible because Tasks defaults off

Found while live-spiking the Tasks feature (feature flag off by default,
same blind spot behind every other Chakra v2->v3 gap found this session):
enabling `tasks` and converting any block to a task crashed the entire block
the instant its popover fiber was created, with no build-time or lint signal.

Two independent causes, both patterns worth watching for elsewhere:

1. `athens.types.tasks.view/task-priority-view` and `task-assignee-view`
   rendered raw Chakra `Select` directly with `:option` children -
   `[:> Select {...} [:option ...]]`. Like `Checkbox`/`Switch` before it
   (see this file's Phase G entries), v3's `Select` is a compound
   Root/Trigger/Content/Item object, not a directly-renderable element -
   `[:> Select ...]` produces `React.createElement(<plain object>, ...)`,
   which throws "Element type is invalid... got: object" the moment React
   tries to build a fiber for it. Fixed by switching to
   `NativeSelectRoot`/`NativeSelectField`, the v3 API that actually keeps
   native `<select>`/`<option>` semantics - already used correctly
   elsewhere (`views/pages/settings.cljs`), just not followed here.
2. `BlockFormInput.tsx` (shared by Tasks' due-date field and Query/Kanban's
   table view - `types/query/{kanban,table}.cljs`) built its "input-styled
   container that can hold arbitrary children" by rendering Chakra's
   `Input`/`Textarea` with an `as={Box}` override, a v1/v2 idiom. v3's
   style-system components have no polymorphic `as` prop at all (confirmed
   absent from `Input`'s own type declarations) - the override silently did
   nothing, so the component always rendered a real `<input>`, a void
   element, and crashed the instant it was given children ("input is a void
   element tag and must neither have children"). Fixed by rendering a plain
   `Box` carrying the same visual chrome (border, radius, focus ring)
   instead of trying to coerce `Input`/`Textarea` into hosting children -
   this was never a real form input to begin with, just a styled wrapper
   around a nested `editor/block-editor` textarea.

Same root lesson as the context-menu and prop-leftover entries above: any
`[:> RawChakraComponent ...]` migrated mechanically during the Aug 1 pass
needs its actual v3 shape checked, not just its prop names - a component
that used to be a plain HTML-tag wrapper in v1/v2 may now be a compound
object, and a component that used to support `as` may not anymore. Neither
failure mode is caught by `check-chakra-v2-props.mjs` (it checks prop
*names*, not whether the target itself is renderable or supports the props
given) or by a build with the feature flag off, which is exactly how both
survived undetected since the migration.

Verified: fresh shadow-cljs build, clean lint (including
`check-chakra-v2-props.mjs`), 239 JVM tests, the 7 existing context-menu/
reactions Playwright tests re-run clean (regression check on
`BlockFormInput`'s other callers), and a live isolated-backend Playwright
walkthrough of the actual failure path: enable `tasks`, convert a block,
open its popover - confirmed crash-free and all three fields (priority,
assignee, due date) rendering.

## Clicking an autocomplete option did nothing - a patch, then the real fix

Reported live (a real user, not a test): type `/`, `[[`, `#`, `::`, or `;;`
in a block, click a suggestion with the mouse - nothing happens. No e2e
coverage existed for this at all, which is exactly how it went unnoticed.

**First pass (a real fix, but a patch on the existing mechanism)**: the
click handlers (`slash-item-click`, `inline-item-click`) resolved the
target textarea via a raw `document.querySelector` at click time. Clicking
blurs the textarea first (mousedown moves focus before click fires), and
that blur's `save-fn` can re-render the textarea before the click handler
runs - `querySelector` can then return null or a stale node, the exact race
`athens.autosize`'s own docstring already documents (it's why `:editing/
focus` moved off `querySelector` to a synchronous ref registry already).
Switched to `autosize/registered-node`. Second bug on top: even with the
right target, the actual text replacement used `document.execCommand
("insertText", ...)`, which only acts on the focused element - so without
also refocusing first, the selection set beforehand never got replaced.
Both fixed and verified live.

**Pushback: "not just a patch - what's the React 19 way?"** Grepping for
every `document.querySelector` in the codebase surfaced the real answer
already sitting in the same file: `handle-pair-char`'s docstring (bracket/
quote auto-pairing) explicitly says its own move away from `execCommand` +
`requestAnimationFrame` "is what actually fixes the cursor bugs" that
approach caused - because every block's textarea is already a **controlled
React input** (`editor.cljs`'s `autosize/textarea`, `:value @read-value`).
`execCommand` mutates the DOM directly and only works while focused - a
patch that makes a legacy mechanism function again, not the pattern this
codebase already proved out for exactly this class of problem elsewhere.

Refactored all five completion functions (`auto-complete-slash/-inline/
-hashtag/-template/-property`) off `set-selection` + `replace-selection-
with` (execCommand) onto a new shared `replace-range!`: splice the new text
into the current string in Clojure, call the block's own `update-fn` (the
same controlled-value path every real keystroke already goes through), and
place the cursor via `r/after-render` - Reagent's synchronous next-commit
hook, React's `useLayoutEffect` equivalent - so it can't race the
controlled re-render the way `execCommand`'s immediate DOM mutation could.
This needed `state-hooks` (carrying `update-fn`) threaded through two call
sites that didn't have it yet: `auto-complete-slash`'s keyboard arity (`handle-
enter`'s `:slash` case) and `slash-menu-el`/`slash-item-click`'s whole chain
down from `editor.cljs`. The registry-based target lookup from the first
pass stays - still needed to find the right node to read/splice/position -
but `execCommand`'s focus dependency, and the `.focus()` call written to
satisfy it, are no longer load-bearing for correctness (kept only so the
user can keep typing where they left off).

Verified live and in isolation (a temporary `js/console.log` inside
`replace-range!`, removed before commit): exactly one call per completion,
correct start/end/text, for both the keyboard path (`Enter`) and the mouse
path (click), across slash commands, page-ref, and hashtag completion - an
earlier multi-step verification script had appeared to show text being
inserted twice, which looked alarming, but turned out to be the test
script's own state bleeding across un-isolated sub-tests, not a real bug;
confirmed by isolating each case as its own clean page. Added permanent
regression coverage, `test/e2e/autocomplete_click.spec.ts` (no prior
coverage existed for this feature at all) - 2/2 passing, run twice clean.
