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
  but `cljc.java-time` is actually browser-reachable (`athens.dates.cljc` is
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
`athens.dates`. Root cause, confirmed by inspecting the compiled shim and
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
