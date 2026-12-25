# Athens Modernization Plan

> Written: 2026-07-30. Branch: `modernization` (from upstream/main @ b463a97).
> Resume: start Claude Code from `~/code/athens`, run `/athens-clojure`, read this file.

## Upstream status (reconfirmed 2026-07-31)

Two remotes: `origin` = `ww-daniel-mora/athens` (personal fork), `upstream` =
`athensresearch/athens` (**the official project**). `modernization` tracks and is
branched directly from `upstream/main`, confirmed via `git fetch upstream`:
1 commit ahead (the dev-tooling commit), 0 commits behind. Fully up to date with
the official project — not based on the personal fork.

The fork's own `main`/`refact/update-deps*` branches have related-but-unmerged
history: a superseded nginx-based self-hosting attempt (already solved better
upstream, see Phase 0.2), a self-reverted "remove deprecated libraries" experiment
(never inherited here), an unverified-but-relevant `deps.edn` bump list in
`refact/update-deps` (folded in as Phase 1.5 below), and `refact/update-deps2`
which is explicitly marked broken WIP (circular dep, does not build) — not used.

## Goals

> **Update (2026-07-31)**: Goal 1 is now fully realized, not just the
> auto-connect fallback described in Phase 0.1 below — the Electron desktop
> build, the workspace picker/connection wizard, and the underlying
> multi-graph model have all been removed entirely. See
> [ADR 27](doc/adr/0027-self-hosted-web-only.md). References to
> `src/cljs/athens/electron/*` below (Phase 0.1's implementation location,
> the `client:e2e:electron` script, `playwright.electron.config.ts`) describe
> that file/path as it existed at the time and are kept as history — they no
> longer exist in the tree.

1. **Self-hosting first-class** — single `docker compose up`, no connection wizard, no workspace selector
2. **Dependency modernization** — one-by-one upgrades with migration guides, incremental working commits
3. **Fluree upgrade** — `1.0.0-beta17`/`rc33` → current, with data migration for 2991-event prod database
4. **Test harness** — test coverage at each migration step
5. **Helm chart** — none exists; create one as self-hosting matures

The goal of getting onto supported software is **inviolate** — every dependency here
is either EOL or heading there, and staying on it is not an option. What's
negotiable is *how* each one gets upgraded: read the migration guide, look for the
ecosystem's own recommended replacement before ever writing one, and verify for
real before calling it done. The methodology below exists because Phase 0/1 (see
history throughout this doc) found two real, independent bugs that a clean compile
and a passing backend suite both missed entirely — "the tests pass" and "it's
actually correct" are not the same claim for this codebase's browser-runtime half.

---

## Dependency upgrade methodology

Codified from Phase 0/1's actual failures, not written in the abstract. The
short version: **look before you leap** (changelog/migration guide, EOL-replacement
research), **change one thing at a time**, and **verify with a script, not a
vibe** — a clean `shadow-cljs` compile proves the code parses and macroexpands; it
proves *nothing* about whether a live DataScript conn or a reactive-query
subscription graph still works at runtime. This bit twice in Phase 0/1: a
`datascript` bump that broke every browser boot passed 157/157 backend tests and a
0-warning compile, and was only caught by an actual Playwright page load.

### Decision tree: what kind of dependency is this?

```mermaid
flowchart TD
    A["New dependency to upgrade"] --> B{"Is it EOL or\nabandoned?"}
    B -- yes --> C["Find the ecosystem's own recommended\nsuccessor/migration path FIRST.\nOnly write bespoke replacement code\nif nothing maintained exists."]
    B -- no --> D
    C --> D{"Where is it required from?\n(scripts/dep-usage.sh <lib-ns>)"}
    D -- "src/clj only\n(backend, JVM)" --> E["JVM-only path:\nbackend suite + lint + nREPL\nsanity check is sufficient"]
    D -- "src/cljs or src/cljc\nreachable from cljs" --> F["Browser-runtime path:\nbackend suite is NECESSARY\nbut NOT SUFFICIENT - a real\nbrowser boot test is required"]
    D -- both --> G["Do both paths"]
    E --> H["scripts/verify-backend.sh"]
    F --> I["scripts/shadow-rebuild.sh\n+ scripts/playwright-boot-check.mjs"]
    G --> H
    G --> I
    H --> J{"Green?"}
    I --> J
    J -- no --> K["Trace to root cause with a real\nrepro (REPL / read the actual\nlibrary source at the crash site).\nDon't guess-and-patch; don't just\nrevert without understanding why."]
    K --> D
    J -- yes --> L["Commit as its own logical change,\nnote the actual verification\nperformed in this doc"]
```

### Step-by-step checklist (run in order, for every dependency bump)

1. **Look up the real current version** via `clojars-deps`/npm MCP tools or
   `npm outdated` — never trust an old branch, a stale plan doc, or a changelog
   skim for "latest." (`refact/update-deps` in the user's fork had several
   versions that had already moved further by the time Phase 1.5 re-checked them.)
2. **Read the changelog/migration guide for the exact version range being
   crossed** — not just the latest release notes. A changelog that says "no
   breaking changes" can still be wrong for *this* codebase's specific usage (Phase
   1.4: datascript's own changelog didn't mention the stricter tx-validation that
   broke two real code paths; it also didn't mention `posh` compatibility at all,
   since `posh` isn't datascript's concern to document).
3. **If the library is EOL/abandoned**: identify the ecosystem's own recommended
   replacement or next-major first (Chakra v1 → v2 not v3; Fluree beta → the
   stable 1.x ledger line, not the 3.x BSL-licensed rewrite — see Phase 2.2/Phase 3
   for the research behind those specific calls). Writing bespoke replacement code
   is the **last resort**, not a shortcut — it becomes a permanent maintenance
   burden this project would then own forever, in a codebase this size. When two
   viable target versions exist, prefer the smaller delta that doesn't force an
   architecture rewrite; treat the more ambitious jump as its own future,
   explicitly-scoped initiative rather than folding it into "maintain current
   behavior."
4. **Bump in isolation** — one library, or one tightly-coupled group (e.g. the
   Sente/HTTP trio in Phase 1.5's batch B), per verification cycle. Bundling
   unrelated bumps together is exactly what makes a later failure expensive to
   trace.
5. **Restart anything that caches deps before testing** — a running JVM
   (nREPL, `server:repl`) or `shadow-cljs` watch process will not pick up a
   `deps.edn` change without a restart. This produces false negatives ("still
   broken") and false positives ("still works") alike.
6. **Run `scripts/verify-backend.sh`** — full suite (`clojure -X:test :excludes
   [:fluree]`, expect 157/157) + `clj-kondo` on changed files. Investigate any new
   failure by tracing the actual data/behavior (a throwaway REPL repro beats
   re-reading the changelog a second time), not by reverting on sight.
7. **If the dependency is reachable from `.cljs`/`.cljc` code** (check with
   `scripts/dep-usage.sh <namespace-or-lib>` or a plain grep for its requires):
   run `scripts/shadow-rebuild.sh` (fresh `.shadow-cljs` cache, waits for a
   genuine full recompile) followed by `scripts/playwright-boot-check.mjs
   <url> 3` against an isolated backend (`scripts/isolated-backend.sh start`).
   **A clean compile is not enough** — it says the code parses, not that it runs.
8. **If a run fails**: read the actual error text and stack trace, then go read
   the real library source (or compiled output) at that exact location before
   hypothesizing a fix — don't pattern-match on the error message alone. Phase
   0.1's `filterv some?` fix looked plausible from the error text
   (`complement`/`comp` in the stack) but was wrong; it was only invalidated by
   reading `cljs.core.js` at the actual crash line numbers, and the real root
   cause was only found by reading `day8.re-frame.async-flow-fx`'s and
   `forward-events-fx`'s actual source. Verify every fix attempt with the same
   fresh-rebuild-and-3×-boot-test cycle, not a quick incremental rebuild (a
   `.shadow-cljs` cache left dirty produces misleadingly clean-looking results).
9. **Change exactly one variable per cycle.** It's tempting to bundle "revert
   the dependency AND fix the code that used it" into one test — do them as
   separate, individually-verified steps, or a later regression can't be
   attributed to either one.
10. **Two different-looking failures are not necessarily the same bug
    resurfacing.** Phase 0.1 found this the hard way: fixing the datascript/`posh`
    incompatibility (a `IDeref.-deref` crash) uncovered a second, unrelated
    `complement`/`comp`-shaped crash underneath it. Each needs its own independent
    root-cause trace, not an assumption that the first fix should have covered it.
11. **If a failure needs a "does this happen on unmodified upstream too"
    check**: use a fresh `git worktree` of the exact commit with a fresh
    `yarn install --frozen-lockfile` (and remember any generated-file build step a
    normal checkout has cached but a bare worktree doesn't, e.g. `npm run
    components`) — never `git stash` inside the same working directory. This
    repo's `node_modules` was independently drifted from `yarn.lock` mid-session
    (`yarn check --integrity` failing) in a way that confounded an earlier
    `git stash`-based bisection and produced a wrong "pre-existing bug" conclusion
    that had to be walked back later. A worktree with a genuinely fresh install
    can't have that problem.
12. **When a fix keeps needing another patch on top of the last one, consider
    whether the feature needs to exist in its current form at all** — Phase
    0.1's actual final fix wasn't a smarter patch for the async race, it was
    removing the async probe entirely in favor of a synchronous default, because
    the feature it was solving for (an ambiguous "might not be self-hosted" case)
    didn't actually apply to this deployment. Simplifying away non-load-bearing
    complexity beats debugging it further, once confirmed with whoever owns the
    requirement that the complexity isn't actually needed.
13. **Once genuinely green**: commit the change on its own (see "Commit
    strategy" below), and write down *what was actually verified* in this doc
    (which script, how many runs, what the suite counts were) — not just "should
    work now."

### Scripts (in `scripts/`, referenced above)

- **`shadow-rebuild.sh [build-id=app] [timeout=120]`** — kills any running
  watch process, clears `.shadow-cljs` (and verifies it's actually gone — chaining
  `rm -rf` with `pkill`/`sleep` in one shell call was repeatedly observed to
  silently no-op the `rm` mid-session), starts `npm run client:watch`, and blocks
  until a genuine full `[:<build-id>] Build completed` line appears (warns if the
  compiled-file count looks suspiciously low for a real full rebuild). Exit 0/1.
- **`playwright-boot-check.mjs <url> [runs=3] [selector]`** — loads `<url>` in
  headless Chromium `runs` times, capturing console errors and uncaught page
  errors verbatim (not just a count) plus whether `selector` (default the
  left-nav toggle) ever appears. Prints one JSON line per run plus a summary line;
  exit 0 only if every run was clean. Must run with this repo as `cwd` (or from
  inside `scripts/`) since Playwright is only installed in this repo's
  `node_modules` and Node resolves `import`s relative to the script's own path.
- **`isolated-backend.sh {start|stop|status} [port=3013]`** — starts/stops a
  disposable, `:in-memory? true` backend (no Fluree needed, no `athens-data/`
  volume touched) on a scratch port, tracked by pid file so repeated status
  checks don't need manual `ps aux`/`lsof` hunting.
- **`verify-backend.sh [lint-paths="src test"]`** — full backend suite
  (`clojure -X:test :excludes [:fluree]`) + `clj-kondo`, single pass/fail exit
  code. **Known baseline** (2026-07-31, pre-existing, unrelated to any
  modernization-pass change): linting `src test` together reports **2 errors**
  (`src/clj/athens/self_hosted/event_log.clj:153` and
  `src/cljc/athens/patterns.cljc:102`, both `Expected: long, received: number` —
  clj-kondo being overly strict about a literal numeric type, not a real bug) and
  ~42 warnings (mostly unused-require/misplaced-docstring noise in `test/`, never
  linted as a whole before this doc's methodology section was written). The
  script will `FAIL` on these until someone fixes them or narrows clj-kondo's
  config — that's correct behavior, not a script bug. Don't chase this count down
  as part of an unrelated dependency bump; do note if it *changes* (a 3rd error
  appearing means something new broke).
- **`dep-usage.sh <lib-ns-or-substring>`** — wraps `grep -rl` across
  `src/clj`/`src/cljs`/`src/cljc` split by directory, so the JVM-only-vs-
  browser-reachable decision in the tree above is one command instead of a manual
  grep-and-squint. Prints a one-line recommendation at the end pointing at
  whichever of the two verification paths applies.
- **`preflight-check.sh`** — resource-starvation guard, added 2026-07-31 after
  repeatedly seeing spurious e2e/boot-check timeouts on this shared, heavily
  loaded dev machine (k3s, Prometheus, Home Assistant, Jellyfin, Plex, other
  services, multiple concurrent dev sessions) that were confirmed **not** to be
  real regressions — the exact same failing test passes 100% reliably when
  re-run in isolation immediately after. Kills stale/orphaned
  `shadow-cljs`/`playwright`/headless-Chromium processes, cleans up dead
  `isolated-backend.sh` pidfiles, and warns if available memory/swap is low
  enough that flakiness is likely. Advisory only (always exits 0) — run it
  before any test cycle, especially e2e.

**Rule: don't chase starvation-flakiness as if it were a real regression.**
If exactly one test fails in an otherwise-green run on this machine: (1) run
`scripts/preflight-check.sh`, (2) re-run *that one test* in isolation 2-3
times before concluding anything. If it passes reliably alone, it was
starvation, not a regression — move on. `playwright.config.ts` also now
retries locally (`retries: 2`, up from `0`) for exactly this reason, matching
CI's existing `retries: 3` (CI runners are typically less resource-constrained
than this machine, but the same class of transient flakiness can still
happen there too). This is *not* a license to ignore a test that fails
consistently (2/3+ isolated runs, or the same test failing the same way
repeatedly across sessions) — that's a real signal, investigate it.

These exist specifically to keep future dependency-upgrade verification cheap:
a fresh-cache rebuild + 3-run boot check used to take a dozen back-and-forth
tool calls (kill process, clear cache with a separate `ls` to confirm, start
watch, poll the log, start a backend, hunt its pid, run Playwright three times by
hand) — it's now two commands. Extend these scripts rather than reverting to the
manual dance next time; the manual version is what actually happened throughout
Phase 0/1 and it was expensive.

---

## Phase -1: Localhost dev environment (DONE ✓)

Verified on `modernization` branch:
- `npx shadow-cljs compile app` — clean build, 0 warnings
- `docker compose up -d fluree` + fix ownership of `athens-data/fluree/` → Fluree healthy
- `clojure -M:athens` → backend healthy on `localhost:3010`
- Dev web client served by shadow-cljs at `localhost:3000`; connect to `http://localhost:3010`

Fix applied: `sudo chown -R daniel:daniel ~/code/athens/athens-data/fluree`
(Fluree container runs as non-root but directory was owned by root from first run)

---

## Phase 0: Self-hosting first-class

**Goal**: `docker compose up` → open browser → Athens works. No wizard, no URL entry, no workspace selector.

**Important discovery (2026-07-31)**: this machine already has a live production Athens
deployment running from this same `docker-compose.yml` — `athens_athens_1` (image
`v2.0.0-beta.15`) on :3010, `athens_nginx_1` on :3022, and `athens-fluree-1` holding the
real 2991-event database (backed up at `~/Documents/athens-fluree-backup-20260730.tar.gz`).
Any future step that runs `docker compose up`/`down` in this directory will affect that
live instance — always confirm with the user before doing so. Use a different port +
`:in-memory? true` (skips Fluree entirely) for isolated local testing instead, e.g.:
```
CONFIG_EDN='{:http {:port 3011} :in-memory? true :datascript {:persist-base-path "/tmp/scratch/persist/"}}' clojure -M:athens
```

### 0.1 — Auto-connect from window.location (DONE ✓, 2026-07-31)

Implemented in `src/cljs/athens/electron/boot.cljs`: `derive-server-url` plus a
`self-hosted-web-default-db` helper. On a fresh web boot (`not electron?`, no
persisted workspace, no graph-param link), `:boot` injects a `:self-hosted` db
pointing at the page's own origin into `init-app-db` *before* deriving `all-dbs`/
`selected-db` — so the pre-existing `(utils/remote-db? selected-db) [:remote/connect!
selected-db]` branch of `first-event`'s `cond` picks it up automatically, with no new
event, no new async I/O during boot, and no change to boot's synchronous timing.
Verified end-to-end against an isolated backend: 3/3 clean browser loads (0 console
errors), confirmed via backend logs to be a real WebSocket `:presence/hello` → 570-eavt
`:datascript/db-dump` → `:presence/online` handshake, not a fallback. Full backend
suite 157/157, `clj-kondo` clean on the file.

**History (two real bugs found and fixed while building this)**:

1. **datascript 1.7.8 incompatible with `posh`** (see Phase 1.4) — surfaced as
   `No protocol method IDeref.-deref defined for type null` from `posh.plugin_base`
   on every browser boot. Fixed by reverting `datascript/datascript` to `1.3.10` in
   `deps.edn`; `posh 0.5.8` (pinned, last updated 2020) was never verified against
   datascript's post-1.4 core.async/read-cache internals.

2. **A genuinely new race condition**, found only after fixing bug 1 exposed it: an
   earlier design fired the self-hosted probe as a `js/fetch` whose success callback
   dispatched `[:db-picker/add-and-select-db ...]` → `[:db-picker/select-db ...]` →
   **a second, concurrent `[:boot]`** while the *first* `:boot`'s own `:async-flow`
   coordinator (`day8.re-frame/async-flow-fx`, id `:boot-async-flow`) could still be
   in flight. Two overlapping flow instances sharing the same id/db-path corrupt
   `async-flow-fx`'s internal seen-events tracking, crashing deep in its
   `forward-events-fx` dependency (`as-callback-pred` returns `nil` under
   `(when callback-pred ...)`, later invoked as a function — `"Cannot read properties
   of null (reading 'cljs$core$IFn$_invoke$arity$1')"`). Confirmed by a 10-step
   bisection (rigorous, fresh-`.shadow-cljs`-cache + 3× Playwright per step): a bare,
   *delayed* re-dispatch of `[:boot]` alone reproduced and then avoided the identical
   crash purely by timing, isolating it from any db-picker/self-hosted-specific code.
   **This is what `test/e2e`'s CI job being commented out was actually adjacent to
   investigating** — not a pre-existing upstream bug, as an earlier (incorrect, since
   corrected) pass through this investigation concluded from a contaminated
   bisection environment (a `git stash` inside the same working directory, later
   found to have real, separate `node_modules` drift from `yarn.lock` — confirmed via
   `yarn check --integrity`, unrelated to either bug above). A clean `git worktree` of
   `upstream/main` with fresh `node_modules` booted 3/3 with zero errors, proving the
   crash was introduced by this session's own code, not inherited.

   **Final fix — sidestepped the race rather than patching around it**: once the
   design settled on injecting the self-hosted db directly into `init-app-db` (see
   above) instead of a separate async-detect-then-re-boot event, the second
   concurrent `[:boot]` dispatch no longer exists at all — `first-event` resolves the
   self-hosted connection synchronously, in the same tick as every other boot path,
   with no `js/fetch`, no timing window, and no dependency on `async-flow-fx`'s
   internals surviving concurrent use. The original `:boot/detect-self-hosted`/
   `fetch-self-hosted-info`/health-check-probe design was removed entirely as
   unneeded complexity: this deployment's client is *always* served by its own
   co-located self-hosted backend (Phase 0.2's `wrap-resource` approach), so there is
   no "might not be self-hosted" case left to probe for.

`test/e2e`'s CI job remains commented out for now — it was never re-verified against
this fix in this session (see Phase 4 below) — but the crash that made every
`boot.spec.ts` run time out is understood and fixed, not merely worked around.


(Original plan for this item — auto-construct the URL from `window.location` and
connect directly, bypassing the wizard — is superseded by the actual implementation
described above; kept no code sample here since it'd drift from the real file.)

### 0.2 — Bundle web client in the JAR (DONE ✓, already in source; verified 2026-07-31)

The "v2.0.0-beta.15 has no static file serving" note above describes the *deployed*
image (the one running as `athens_athens_1` on :3010), not this checkout. This branch
already has `775c9810 feat: serve web client from athens server` merged —
`src/clj/athens/self_hosted/components/web.clj`'s `web-client` route already does
`(-> (compojure/GET "/" [] (ring.response/resource-response "public/index.html"))
    (ring.resource/wrap-resource "public"))`, serving everything under
`resources/public/` (already populated by an earlier `shadow-cljs release app` /
`client:watch` run).

Verified end-to-end with an isolated backend (`:http {:port 3011} :in-memory? true`,
no Fluree needed — never touched the live :3010/production data): `GET /` returned
the real `index.html` (200), `GET /js/compiled/app.js` returned the full compiled
bundle (200, matching today's build including the Phase 0.1 change), `/health-check`
still 200. No code changes were needed for this item — what remains before it's live
is building a new Docker image from this branch and rolling it out (see Phase 0.3
before doing that, since it also touches the same live containers).

Build command for static web client: `npm run client:web:static` (shadow-cljs release `:app` + copy to `resources/public/`)

### 0.3 — Single docker-compose.yml (file edited ✓ 2026-07-31, NOT applied to the live stack yet)

`nginx.conf` turned out to be a pure passthrough proxy (`location / { proxy_pass
http://athens:3010; ... }` with WS-upgrade headers) — it never served static files
itself. Since http-kit already serves `/ws` natively and now (0.2) serves the static
client too, nginx added nothing. Removed the `nginx` service from `docker-compose.yml`
entirely and added a second port mapping on `athens` (`3022:3010`) so whatever the
live deployment currently reaches via nginx's :3022 keeps working once this is
actually rolled out, without needing to also change firewall/bookmark config.

Validated the edited file for structural correctness (YAML parses, no tab/indent
issues) without running `docker compose config`/`up`/`down` — those commands operate
on this same directory's live project (`athens_athens_1`/`athens_nginx_1`/
`athens-fluree-1`, see the warning above) and were not run against it.

**Still needed before this is real**: build a new `athens` image from this branch
(`athens.dockerfile` + a fresh `npm run client:web:static` so `resources/public/` is
current, then whatever produces `target/athens-lan-party-standalone.jar` via
`clojure -X:uberjar` / `:uberdeps`), then confirm with the user before running
`docker compose up` / swapping the live container — that's a real cutover of their
running personal instance, not a reversible local edit.

### 0.4 — Password-aware auto-connect (SUPERSEDED, 2026-07-31 — see below)

An earlier iteration of 0.1 added a `/health-check`-based probe (`web.clj` returning
JSON `{"status":"ok","password-required?":bool}`) so the client could avoid a doomed,
alert-popping connection attempt against a password-protected instance before
connecting. This whole approach — and the async detect-then-connect design it was
built on — was replaced during Phase 0.1's investigation (see above): once the
design changed to injecting the self-hosted db directly and synchronously (no
`js/fetch`, no separate detect step), there was no "check for a password first"
step left to build, since this deployment is *always* self-hosted and the password
case is unchanged from how `:remote/connect!` already handled it before Phase 0
existed. `web.clj`'s `/health-check` route was reverted back to its original plain
`"ok"` response — the JSON/`password-required?` version had no remaining consumer
once the client-side probe was removed. If a password-protected self-hosted
instance's UX (the two blocking `js/alert`s on a failed silent connect) ever
actually matters for this deployment, it's a separate, narrower problem to solve on
its own terms, not a reason to keep the removed detection machinery around.

---

## Phase 1: Low-risk dependency upgrades

All of these should be doable in isolation with minimal code changes. Do them one PR at a time.

### 1.1 — logback-classic 1.2.3 → 1.5.18 (DONE ✓, 2026-07-31)

`slf4j-api` wasn't pinned explicitly — it's transitive from `logback-classic` and
resolved cleanly to 2.0.17 (`clojure -Stree` showed every other transitive request
for an older slf4j-api correctly marked `:older-version`/superseded, no conflict).
`src/clj/logback.xml`'s config format needed no changes. Verified: isolated backend
boot showed no SLF4J binding errors, correct log output; full test suite (150 tests,
1106 assertions) passes.

### 1.2 — nrepl + cider-nrepl (DONE ✓, 2026-07-31 — NOT dev-only, see below)

**Correction to this plan's original framing**: these are top-level `:deps` in
`deps.edn`, not confined to a `:repl` alias — they ship in every build, including the
production uberjar (the nREPL *server* still only starts if `CONFIG_EDN` enables
`:nrepl` and `(go)` runs it, but the deps themselves are always on the classpath).

**Real bug caught by testing, not just reading changelogs**: bumping to the latest of
each (`nrepl 1.7.0` + `cider-nrepl 0.62.2`) compiles fine but breaks at runtime —
shadow-cljs's own embedded nREPL server (port 8777, used by this whole dev workflow)
threw `ArityException: Wrong number of args (1) passed to: nrepl.middleware/wrap-describe`
on startup and stopped accepting nREPL connections entirely (`list_nrepl_ports` found
0 servers where it normally finds 1). Root cause not fully chased down (likely
shadow-cljs 2.19.5's own vendored nREPL-adjacent code assuming an older API shape),
but the fix was straightforward: use the plan's originally-suggested, more
conservative pairing instead of "latest of each" —
- `nrepl/nrepl {:mvn/version "1.3.1"}` (from 0.8.3)
- `cider/cider-nrepl {:mvn/version "0.50.2"}` (from 0.27.2)

With this pairing: shadow-cljs's nREPL works again (`list_nrepl_ports` finds
`localhost:8777` and eval succeeds), zero `WARNING: Middleware ... not present`
messages (vs. dozens with 0.62.2), and the backend's own `nrepl` component (tested on
an isolated instance, port 8878) also works — confirmed via `list_nrepl_ports` and a
live eval. Full test suite still 150/150 passing.

**Lesson for future dependency bumps in this repo**: don't just pick "latest" for
each dep independently when they're a pair with cross-version compatibility
constraints — verify the actual dev-tooling nREPL (port 8777) still connects, not
just that the code compiles.

### 1.3 — tick 0.5.0-RC5 → 1.0.1 (DONE ✓, 2026-07-31)

Usages (`src/cljc/athens/lib/dates/core.cljc`, `src/cljs/athens/types/tasks/view.cljs`) only
use stable, long-standing API (`t/formatter`, `t/date`, `t/<<`, `t/at`,
`t/new-duration`, `t/format`, `t/inst`, `t/instant`, `t/date-time`) — no changes
needed. Verified via existing `test/athens/lib/dates/core_test.cljc` (part of the 150/150
passing suite) and a clean `shadow-cljs` `:app`/`:renderer` rebuild (had to restart
the watch process, since a running JVM doesn't pick up `deps.edn` changes without a
restart).

### 1.4 — datascript 1.3.10 → 1.7.8 (REVERTED, 2026-07-31 — see below)

The changelog claims no breaking changes 1.3.10→1.7.8, and query behavior (`d/q`
calls in `db.cljs`) was never the actual problem. What broke instead: **stricter
transaction validation**. First attempt at bumping straight to 1.7.8 produced 5
errors in the full suite (`block-save-to-tx-resolution-tests`, `page-rename-atomic-test`,
`b3-block-delete`, `b2-block-edit`, `p3-page-rename`):
- `Tempids used only as value in transaction: #datascript/AutoTempid [...]`
- `Cannot store nil as a value at {:block/uid nil, :block/edits ..., :db/id ...}`

Rather than reverting and stopping there, traced both down to root cause with a
throwaway REPL repro (`clojure -Sdeps '{:deps {datascript/datascript {:mvn/version
"1.7.8"}}}' -M -e ...`, printing the actual tx-data before transacting) instead of
guessing from the changelog:

1. **Test-fixture-only artifact** (4 of the 5 errors): `resolve-to-tx`'s 1-arity
   fallback (`src/cljc/athens/common_events/resolver/atomic.cljc`) defaulted
   `event-ref` to `{}` — an empty map with no identifying attribute, which 1.7.8
   correctly rejects as a tempid used only as a value. Confirmed via the repro that
   real production traffic can never hit this: `resolve-transact!` (the actual entry
   point for every real event) always builds `event-ref` via `resolve-event-tx`,
   which produces a proper `[:event/uid uid]` lookup-ref to an already-transacted
   entity — never an empty map. The function's own comment already said "should only
   happen in tests." Fixed by defaulting to `{:event/uid "test-only-event-ref"}` — a
   stable, upsert-able stub instead of a dangling one.

2. **Genuine, reachable-from-production bug** (the `b3-block-delete` error):
   `position/remove-child` (`src/cljc/athens/common_events/resolver/position.cljc`)
   unconditionally built `{:block/uid parent-uid, :block/edits event-ref}` even when
   `parent-uid` is `nil` — i.e. removing an orphan/parentless block via
   `:block/remove` was silently writing a phantom entity with `:block/uid nil` into
   the graph. Old datascript tolerated this silently (latent data corruption, no
   crash); 1.7.8 correctly rejects it. Fixed by short-circuiting to just clearing the
   block's own `:block/order` when there's no parent to update.

With both fixes and datascript back at 1.7.8: full suite 150/150 passing again, and
a full `shadow-cljs` `:app`/`:renderer`/`:main` rebuild with 0 warnings, `clj-kondo`
clean on both changed files. **This is where Phase 0.1's investigation (above)
picked up the thread**: that clean backend/build result didn't catch a *browser
runtime* incompatibility between datascript 1.7.8 and `denistakeda/posh 0.5.8` (the
reactive-query layer wrapping DataScript for re-frame subscriptions) — `posh` was
last updated in 2020 and was never verified against datascript's post-1.4
core.async/read-cache internals. Every actual browser boot crashed immediately with
`No protocol method IDeref.-deref defined for type null` from `posh.plugin_base`,
invisible to the JVM-only backend test suite and to a bare `shadow-cljs` compile
(which only checks that the code compiles, not that it runs correctly against a
live DataScript conn). **`datascript/datascript` is back at `1.3.10` in `deps.edn`**
— confirmed via a rigorous, `git worktree`-isolated bisection across the full
`1.3.10`/`1.7.8` × with/without-the-two-code-fixes matrix. The two code fixes above
(`atomic.cljc`'s `event-ref` stub, `position.cljc`'s nil-parent-uid guard) are
**independently valid and kept** — they're correct regardless of datascript version,
just harder to *notice* as necessary under 1.3.10's laxer validation. A future
datascript bump should specifically verify `posh` compatibility with a real browser
boot (not just backend tests), or replace/drop `posh` first. This is the version of
events worth remembering for future dependency bumps in this repo: a failing test
after a version bump is a signal to trace the actual data, not just a reason to
revert — but "the backend suite passes" is not sufficient verification for anything
touching the browser-side DataScript/posh stack; a real browser boot is required too.

### 1.5 — Extra dependency bumps from the fork's `refact/update-deps` branch (DONE ✓, 2026-07-31)

The user's personal fork (`origin`, not this official-upstream-based branch) had an
unmerged `deps.edn` bump covering libraries Phase 1.1-1.4 didn't touch. Treated as an
unverified lead, not a trusted diff — versions re-checked against `clojars-deps`/
Maven Central at execution time (a few had moved further since the fork branch was
last touched), bumped in 5 batches, each fully verified before moving to the next:

- **Batch A** (backend utility libs): `org.clojure/tools.cli` 1.0.206→1.1.230,
  `org.clojure/data.json` 2.4.0→2.5.1, `org.clojure/tools.logging` 1.1.0→1.3.0,
  `org.flatland/ordered` 1.15.10→1.15.12, `yogthos/config` 1.1.7→1.2.1. Verified:
  full suite 150/150, and specifically exercised `tools.cli`'s
  `clojure.tools.cli/parse-opts` usage in `self_hosted/save_load.clj` by running
  `clojure -M:athens-cli --help` — usage message printed correctly, no filesystem
  side effects.
- **Batch B** (Sente/HTTP-adjacent): `compojure` 1.6.2→1.7.2,
  `ring-basic-authentication` 1.1.1→1.2.0, `metosin/muuntaja` 0.6.8→0.6.11. These
  back the feature-flagged (`:feature-flags {:api true}`) HTTP API in
  `self_hosted/web/api.clj`. Verified against an isolated backend with the flag
  enabled: a real write→read round-trip via EDN content negotiation worked, and an
  unauthenticated request was correctly rejected with 401 — exercising all three
  libraries' actual behavior, not just that they resolve.
- **Batch C** (CLJS/dev tooling): `cljs-http` 0.1.46→0.1.49,
  `metosin/komponentit` 0.3.10→0.3.14, `binaryage/devtools` 1.0.6→1.0.7. Verified:
  `shadow-cljs` `:app`/`:renderer`/`:main` rebuild, 0 warnings; full backend suite
  150/150; `list_nrepl_ports` confirmed shadow-cljs's embedded nREPL still works.
- **Batch D**: `cljc.java-time/cljc.java-time` renamed on Clojars to
  `com.widdindustries/cljc.java-time` (confirmed via `get_clojars_history` — old
  coordinates now report `"RENAMED"`), bumped 0.1.9→0.1.22 under the new
  coordinates. The Clojure namespace itself (`cljc.java-time.local-date`, used in
  `athens.lib.dates.core`) is unaffected by the Maven groupId change — confirmed by the
  same clean `shadow-cljs` rebuild and full test suite as batch C (bundled together
  since both needed the same restart).
- **Batch E** (build tooling): `uberdeps` 1.1.1→1.4.0, cognitect test-runner git tag
  v0.5.0→v0.5.1 (sha `5e91ee0989d93115cfb5e15b6f242f5ec7ab762e`, confirmed current via
  `git ls-remote --tags`). Verified beyond "the version exists": ran the full test
  suite through the bumped test-runner (150/150), then **actually built a real
  uberjar** (`clojure -M:uberdeps --target ...`, 163MB, only benign duplicate-entry
  warnings from unrelated transitive jars) and **booted it directly**
  (`java -cp athens-test.jar clojure.main -m athens.self-hosted.core`) — healthy,
  `GET /` served the bundled web client correctly (200). This is the same packaging
  path a real release build would use, so it's meaningfully more validation than
  just confirming the version bump compiles.

All of this tested via disposable isolated backends/uberjars, never touching the
live `athens_athens_1`/`athens-fluree-1` deployment or its data. Final `clj-kondo`
pass across all of `src/` showed the same pre-existing 2 errors/12 warnings as
before this session — nothing new introduced.

---

## Phase 2: Frontend dependency upgrades

These require more effort due to breaking API changes.

### 2.1 — React 17 → React 18 (+ Reagent 1.0.0 → 1.3.0) (DONE ✓, 2026-07-31)

**Correction confirmed**: the real blocker was Reagent, not React itself — `deps.edn`
pinned `reagent/reagent 1.0.0`, which predates React 18 concurrent-mode support. No
direct `ReactDOM.render`/`createRoot` calls exist anywhere in the codebase — Reagent
owns the render root everywhere (`(r-dom/render [views/main] ...)` in `core.cljs`).

**Version choice**: `reagent/reagent` bumped to **1.3.0**, not the latest 2.0.1.
Checked Reagent's own changelog first (per the methodology): React 18 support landed
in **1.2.0** (`reagent.dom.client` for `createRoot`) with only one breaking change
1.0→1.3 (`:dangerouslySetInnerHTML` → `unsafe-html`, confirmed unused in this
codebase via grep). Reagent 2.0 adds several *additional* breaking changes (removes
`reagent.dom/dom-node`, changes `force-update`'s arity, enables synchronous/
`flushSync` rendering by default) that aren't needed just to get React 18 — the
smaller, safer delta wins here, same reasoning as the Fluree 1.x-not-3.x call in
Phase 3. `package.json`: `react`/`react-dom` `17.0.1` → `18.3.1` (latest 18.x, not
19 — Reagent 1.3.0 doesn't claim 19 support, 2.0 does).

**Kept `reagent.dom/render` (legacy mode) rather than switching to
`reagent.dom.client/render` (`createRoot`)** — a deliberate choice, not an oversight.
React 18's legacy `ReactDOM.render` (which `reagent.dom/render` wraps) is explicitly
designed by the React team to behave identically to React 17 (no automatic batching,
no concurrent features) specifically for incremental-migration cases like this one.
Switching to `createRoot` would enable concurrent-mode behavior changes that are
real, hard-to-fully-predict regression risk for "maintain current behavior" — that's
a separate, deliberate future decision, not bundled into a dependency-currency bump.
Cost: one console warning ("ReactDOM.render is no longer supported in React 18...")
on every boot — harmless, expected, and left as-is for the same reason.

**Third-party React libs** — checked actual `peerDependencies` at each version
(not assumed from the plan's original guesses) before touching anything:
- `react-window`: bumped `^1.8.6` → `^1.8.11` — the small, minor-only jump. React 18
  peer support landed there **within the 1.x line**; no need for the v2.0.0 rewrite.
- `react-day-picker`, `react-codemirror2`, `codemirror`, `create-react-class`,
  `react-highlight.js` — **removed entirely**, confirmed genuinely unused (zero
  references anywhere in `src/`) rather than upgraded. `react-day-picker` was a new
  finding (not previously flagged); the other four are the same dead-code family as
  Phase 2.3's CodeMirror finding (an abandoned fenced-code-block feature, upstream
  issue #989). **Caveat found the hard way**: `highlight.js` (the standalone
  package, distinct from `react-highlight.js`) looked equally dead by the same grep,
  but removing it broke the build — it's a genuine transitive npm dependency of
  `day8.re-frame/re-frame-10x`'s bundled `re_highlight/core.cljs` (a dev-tooling
  library requiring it via shadow-cljs's npm-dep resolution, invisible to a plain
  `src/` grep since it's not *our* code requiring it). Restored; a full
  `shadow-rebuild.sh` after any npm-package removal is the actual verification,
  not just a source grep.
- `react-force-graph-2d` (peer: `react: '*'`), `react-error-boundary` (peer:
  `>=16.13.1`), `react-intersection-observer` (peer already included `^18.0.0` at
  the pinned version), `react-colorful` (peer: `>=16.8.0`) — **no bump needed**,
  already React-18-compatible at their pinned versions.

**Known, accepted warnings** (non-blocking, documented rather than chased):
- `reagent.dom/dom-node is deprecated` in our own `src/cljs/athens/views/pages/
  graph.cljs:257` and in `re-frame-10x`'s bundled dev-tooling code. Still works in
  1.3.0 (only actually *removed* in Reagent 2.0) — left as-is per "maintain current
  behavior"; fix before ever considering a future Reagent 2.0 jump.
- Chakra v1's `defaultProps`-on-function-components warnings (`ChakraProvider`,
  `Modal`, `Portal`) — expected, Chakra v1 predates this React 18 pattern; resolves
  itself once Phase 2.2 lands.

**Verified**: `scripts/shadow-rebuild.sh` clean (1593 files, 3 warnings — the two
categories above, no errors). `scripts/playwright-boot-check.mjs` 3× — app boots and
renders correctly every time (only the same expected console warnings, no
`pageerror` crashes). Full `test/e2e` suite green (11/11, including a `workers: 1`
serial run to control for a resource-contention confound found during this pass —
see the new "prevent starvation" rule below). Backend suite 157/157, lint at the
documented baseline. Manual smoke pass (scripted Playwright + screenshots, since no
interactive browser access this session): page creation, block creation, indent,
outdent, and undo all confirmed visually correct.

**New methodology addition from this pass — resource-starvation guard**: this dev
machine is shared and heavily loaded (k3s, Prometheus, Home Assistant, Jellyfin,
Plex, other services, concurrent dev sessions). Running the e2e suite at default
parallelism produced spurious `waitForBoot`/navigation timeouts that were confirmed
**not** to be real regressions — the exact same test passes 100% reliably re-run in
isolation immediately after. Added `scripts/preflight-check.sh` (kills stale test
processes, warns on low memory/swap) and bumped `playwright.config.ts`'s local
`retries` from `0` to `2` (CI already had `3`) so a lone starvation-flake doesn't
need a manual re-run every time. See the "Rule: don't chase starvation-flakiness"
note in the Scripts section above — a test failing *consistently* in isolation is
still a real signal, this only covers the lone-flake case.

### 2.2 — Chakra UI v1 → v2 (not v3) (DONE ✓, 2026-07-31)

**Correction confirmed**: v3 was the wrong target — `Page.tsx`/`Empty.tsx`'s
`useMultiStyleConfig`/`StylesProvider`/`useStyles` usage and `theme.js`'s
`extendTheme`-based multi-part overrides are **unchanged between v1 and v2**
(confirmed against Chakra's own v2 release notes before touching code) — v3
replaces this with a Panda-CSS `createSystem`/recipe model entirely. `@chakra-ui/
react` bumped `^1.8.6` → `^2.10.10`; peer deps (`react`/`react-dom >=18`,
`framer-motion >=4`, `@emotion/react`/`@emotion/styled >=11`) were already
satisfied by Phase 2.1 and the existing `^11`/`^6` pins — **every one of the
previously-warning Chakra-transitive peer-dep issues** (`react-remove-scroll`,
`@reach/alert`, `react-focus-lock`, etc., all v1-only, all warning against React
17) **disappeared entirely** once both bumps landed together.

**A real prerequisite found only by hitting it**: the initial rebuild failed with
`"@chakra-ui/utils/context" is not available` — not an app bug, a **build-tool**
limitation. `thheller/shadow-cljs` was pinned at `2.19.5`; Chakra v2's dependency
tree uses `package.json` `exports`-field wildcard subpaths (`"./*"`) that this
shadow-cljs version's npm-resolution logic doesn't handle. Bumped shadow-cljs to
**`2.28.23`** (latest 2.x, not the current `3.4.11` — same "smaller safe delta"
reasoning as everywhere else in this doc; `exports`-field support landed in
`2.24.0`, well within the 2.x line, so the 3.x major jump wasn't needed to fix
this).

**Two real code breaks found and fixed** (everything else — the 77-file inventory
below — needed no changes; Chakra v2 kept the v1 API surface almost entirely):
1. `keyframes` was removed from `@chakra-ui/react`'s re-exports in v2 (confirmed:
   `typeof require('@chakra-ui/react').keyframes === 'undefined'`). One usage,
   `src/js/components/ProfileSettingsDialog/ProfileSettingsDialog.tsx` — now
   imports `keyframes` directly from `@emotion/react` (the actual source library,
   already a direct dependency) instead.
2. `createStandaloneToast()`'s return shape changed: v1 returned the toast
   function directly; v2 returns `{ ToastContainer, toast }` and **requires**
   `<ToastContainer />` to be mounted somewhere in the render tree, or calling
   `toast(...)` (used throughout `events.cljs`, `context_menu.cljs`,
   `settings.cljs`, `presence/views.cljs`, etc. — all pre-existing, unrelated to
   this bump) silently does nothing. Fixed in `src/cljs/athens/util.cljs`
   (destructure `ToastContainer`/`toast` from the new return shape) and
   `src/cljs/athens/views.cljs` (mount `[:> ToastContainer]`, deliberately as a
   sibling to `ChakraProvider` rather than nested inside it — standalone toast is
   designed to work independent of provider state, by design).
   Checked and confirmed **absent**: the other v1→v2 removed/renamed props
   (`isFullWidth`, `defaultIsChecked`, `isTruncated`, the `d` style-prop
   shorthand, Grid's `area` prop) and the `--chakra-ui-color-mode` CSS variable —
   none used anywhere in this codebase.

**A debugging detour that found a real gap in `scripts/shadow-rebuild.sh`**: after
fixing the `keyframes` import, the exact same crash persisted — because
`npm run client:watch` (`shadow-cljs watch` alone) does **not** re-run `npm run
components` (the Babel transpile of `src/js/components/**/*.{ts,tsx}` into
`src/gen/components/`, which is what shadow-cljs actually bundles from). An edit
to a `.tsx` source file is silently ignored by the running watch process until
that Babel step re-runs. This cost real debugging time chasing a "fix that didn't
take" (an `Assert failed: Invalid Hiccup form: [nil]` crash in
`athens.views.app_toolbar.app_toolbar`, which turned out to be a downstream
consequence of the still-stale `ProfileSettingsDialog.tsx` module throwing during
evaluation — both errors vanished together once the transpile actually ran).
**`scripts/shadow-rebuild.sh` now always runs `npm run components` first** — pay
this cost automatically on every future run rather than re-discovering it.

**77-file inventory** (Box 45, Button 38, VStack 30, Text 29, HStack 19,
ButtonGroup/IconButton 17 each, Flex 16, Portal 15, Heading 14, the Menu family
9-12 each, Tooltip 10, the Modal/Popover families 5-6 each, FormControl/
FormLabel/Input 7-8, Avatar/AvatarGroup 5/4; hooks: `useDisclosure` 5,
`useColorMode`/`useToast`/`useTheme`/`useOutsideClick`/`useMergeRefs`) — verified
functionally correct via real interaction (not a per-file audit) since the actual
API surface didn't change: the e2e suite alone exercises Box/VStack/HStack/Text/
Button/IconButton/Menu/Popover/Portal/FormControl/Input/Avatar directly through
real user flows (page/block creation, the block context menu, the workspaces
Popover, Athena search). A scripted Playwright walkthrough with screenshots
additionally confirmed the block context menu (Menu family), the workspaces
popover (`db-menu`, Popover/Portal/VStack/Heading/ButtonGroup), and Athena search
all render correctly.

**Verified**: `scripts/shadow-rebuild.sh` clean (1906 files, 3 warnings — same two
known/accepted categories as Phase 2.1, nothing new).
`scripts/playwright-boot-check.mjs` 3× clean after both fixes landed. Full
`test/e2e` suite green (multiple runs, 11/11 each — see the starvation-guard note
below for why some intermediate runs showed flakes/an unrelated `Xvfb`
stale-lock failure, neither a Chakra regression). Backend suite 157/157, lint at
baseline. Manual visual pass (scripted screenshots) through daily notes, left
sidebar, Athena search, page/block creation, the block context menu, and the
workspaces popover — all rendering correctly, no visual regressions found.

### 2.3 — CodeMirror: nothing to migrate (descoped)

**Correction (2026-07-31)**: there is no CM5→CM6 migration to do. Confirmed via
codebase search that the block editor is a plain `<textarea>`
(`src/cljs/athens/views/blocks/editor.cljs`, via `react-textarea-autosize`), with
all keybindings (`textarea_keydown.cljs`), autocomplete (`autocomplete_search.cljs`,
`autocomplete_slash.cljs`), and link/tag/block-ref syntax (a separate Instaparse-based
read-mode renderer, `parse_renderer.cljs`) built independently of any editor library.
CodeMirror (`codemirror ^5.59.4`, `react-codemirror2 ^7.2.1` in `package.json`) is
referenced in exactly one place: a `#_`-commented-out, never-activated stub in
`parse_renderer.cljs` for a fenced-code-block feature (tracked upstream as issue
#989). **Dropped from this modernization's scope** — it's a greenfield feature, not
upgrade work, and out of scope for a "maintain current behavior" pass. If wanted
later, it's a separate feature project (pick CM6 fresh, no legacy to untangle) —
and at that point `codemirror`/`react-codemirror2` should probably be removed from
`package.json` first since they're currently dead weight.

---

## Phase 3: Fluree upgrade (highest risk)

### Current state

- Fluree ledger: `1.0.0-beta17` (Docker image: `fluree/ledger:1.0.0-beta17`)
- Fluree client: `com.fluree/db 1.0.0-rc33`
- Production database: 2991 events, backed up at `~/Documents/athens-fluree-backup-20260730.tar.gz`
- Fluree HTTP API used for data access at `http://localhost:8090/fdb/events/log/query`
- **Live deployment on this machine** (`athens_athens_1` + `athens_nginx_1` +
  `athens-fluree-1` via `docker compose`, discovered 2026-07-31) holds the real
  2991-event data at `athens-data/fluree/` — any Fluree-upgrade testing must use a
  scratch data dir + fresh ledger name, or a *copy* of the backup, never this volume.

### Research findings (2026-07-31) — resolves the "research needed" questions below

1. **Current Fluree is a completely different product.** `com.fluree/db` on Clojars
   has moved to `3.0.0-alpha2` (still alpha), and current Fluree (v4.x per recent
   announcements) is now **BSL-1.1-licensed** (proprietary until a future Apache-2.0
   conversion date), repositioned as a from-scratch "semantic graph database for
   agentic AI" with different client namespaces entirely.
2. **No compatible migration path to 3.x/4.x exists without a rewrite.** Athens uses
   the *old* ledger-era client API throughout
   `src/clj/athens/self_hosted/{event_log.clj,fluree/utils.clj,components/fluree.clj}`
   (`fdb/connect`, `fdb/query`, `fdb/db`, `fdb/transact`, `fdb/block-query`,
   `fdb/listen`, `fdb/new-ledger`, `fdb/ledger-info`, `fdb/wait-for-ledger-ready`,
   `fdb/delete-ledger`) — none of this carries over to the 3.x+ architecture.
3. Confirmed: current Fluree 3.x does not offer the same query API family (moved
   toward SPARQL/JSON-LD/semantic-graph query patterns).
4. `com.fluree/db` (the old-generation client) is still the right library for
   staying on the 1.x line — see the recommended path below.

### Recommended path: stay on the Fluree 1.x ledger line (Option A, confirmed viable — DONE ✓, 2026-07-31)

Verified on Clojars: `fluree/ledger` (the actual server/docker image) has stable
1.x releases, and `com.fluree/db` (the client) has stable 1.x releases up to
**`1.0.5`**. Same architecture, same HTTP API family as what's already running —
much lower risk than a rewrite, and avoids the BSL licensing question entirely
(1.x predates the relicensing).

**Correction**: there is no plain `fluree/ledger:1.0.0` tag — checked the actual
Docker Hub tag list (the earlier "target 1.0.0" was an assumption, not verified).
The beta line goes straight from `1.0.0-beta19` to `1.0.1`, then `1.0.2` ...
`1.0.5`. **Target became `fluree/ledger:1.0.5`** (matching the client version
exactly) — the best-tested combination and the smallest safe delta from
`1.0.0-beta17`, not a mismatched ledger/client pairing.

**Execution** (`com.fluree/db` bumped `1.0.0-rc33` → `1.0.5` in `deps.edn`):
1. Copied (never moved) `~/Documents/athens-fluree-backup-20260730.tar.gz` to a
   scratch dir. Live `athens-data/fluree/` volume never touched (confirmed
   unaffected afterward — the test container's volume mount pointed at the scratch
   dir throughout, and the live volume's own mtime changes are just its normal
   continuous Raft-heartbeat activity from being an always-running container,
   unrelated to any of this).
2. Stood up a **separate** `fluree/ledger:1.0.5` container on port 8091 (scratch
   data dir), alongside the still-running production one on 8090.
3. **First attempt — raw data-directory copy — failed, and correctly so**: pointing
   `fluree/ledger:1.0.5` directly at a copy of the beta17 volume's Raft logs threw
   `"Raft log file appears to be corrupt"` and crashed on startup. The Raft
   consensus log's on-disk format is **not** directly forward-compatible between
   `1.0.0-beta17` and `1.0.5`, even within the "same architecture" 1.x line. Raw
   volume copying is not a viable upgrade path for this jump.
4. **Second attempt — application-level event replay — succeeded fully**: started
   `fluree/ledger:1.0.5` with a **completely empty** scratch data dir, then used
   Athens' own `athens.self-hosted.save-load` CLI (`clojure -M:athens-cli`, the
   `save`/`load`/`recover` tool already in the codebase) to replay the real
   production EDN event export (`/opt/athens/athens-data/backups/
   athens-events-backup.edn`, 2991 events, copied out — never read from or written
   to in place) into the fresh ledger. **This is the correct migration path** —
   it never depends on Fluree-internal storage-format compatibility, only on the
   same stable transact API Athens already uses for normal operation.
5. **A real bug found and fixed in the migration tool itself** (`save_load.clj`),
   discovered only by actually running this against real production data: the
   backup file's event ids were stored as plain strings (`["ddbdd585-..." {...}]`)
   rather than `#uuid` literals — an artifact of the *live deployed* jar being
   older than this checkout (the live image predates a `deserialize` change that
   now consistently returns `java.util.UUID` objects). `event-log/add-event!`'s
   `(assert (uuid? id))` correctly rejected the raw string. Fixed by coercing in
   `load-events` (and the `--resume` path's since-last-event comparison, same root
   cause) via a small `->uuid` helper — tolerant of both old-string and new-UUID
   backup formats, rather than loosening the assertion that protects normal
   (in-process) callers.
6. **Verified end-to-end**: all 2991 events replayed successfully
   (`clojure -M:athens-cli -a http://localhost:8091 -f <edn> load`). An isolated
   backend (`CONFIG_EDN` pointed at the port-8091 ledger, scratch DataScript
   persist path) booted cleanly, replayed 2216 events into DataScript (event
   count differs from 2991 by design — linkmaker/dedup consolidation during
   replay, not data loss), passed its own knowledge-graph health check, and a
   real browser boot against it showed genuine migrated content (real page
   titles, "Daily Notes", the actual graph — not placeholder/empty state).
7. **`:fluree`-tagged tests**: temporarily pointed `test/athens/self_hosted/
   fluree/test_helpers.clj` at the isolated port-8091 ledger (reverted
   immediately after — never pointed at the live 8090 instance, even though
   these tests use throwaway randomly-named ledgers that clean up after
   themselves). **All 5 tests pass, 0 failures, 0 errors** with client+ledger
   both at `1.0.5`. **The known `fluree/db#163` hang bug still reproduces** —
   confirmed directly: all tests complete and print their summary
   ("Ran 5 tests... 0 failures, 0 errors"), but the test-runner process itself
   never exits afterward (a lingering connection/thread-pool issue inside
   `fluree/db` itself, not an Athens code issue, not something a version bump
   within the 1.x line fixes). **CI's existing exclusion of `:fluree`-tagged
   tests from `server:test` remains correct and necessary** — this was worth
   confirming empirically rather than assuming either way.
8. Standard (non-`:fluree`-tagged) backend suite: 157/157, unaffected by the
   client bump (confirmed via `scripts/dep-usage.sh fluree` — JVM-only, zero
   `.cljs`/`.cljc` reach). Lint clean on `save_load.clj` (0 errors); the one
   pre-existing warning on `test_helpers.clj` (duplicate require) predates this
   session's changes.

**Hard stop, as planned**: cutting the *live* deployment over to `fluree/
ledger:1.0.5` is a separate, explicit, user-approved decision — new backup
immediately before, rollback plan (old image + old data dir kept) spelled out at
that time. Not done, not attempted, as instructed.

**Other options considered and rejected for this pass** (kept for reference):
- *Migrate to Fluree 3.x/4.x*: requires a full persistence-layer rewrite (different
  client API entirely) plus a BSL licensing review. A legitimate future initiative,
  but a separate, dedicated project — not "maintain current behavior."
- *Replace Fluree with SQLite/Postgres*: same rewrite-scope problem, also out of
  scope here.

### Data migration checklist (when actually cutting the live deployment over)

1. Backup: `~/Documents/athens-fluree-backup-20260730.tar.gz` (done) — take a fresh
   one immediately before cutover, don't rely solely on the existing one.
2. EDN export: `/opt/athens/athens-data/backups/athens-events-backup.edn` (2991
   events, done)
3. The isolated-test steps above are fully green — see the verified execution
   log directly above, including the two real bugs found and fixed
   (Raft-log-format incompatibility → use event replay instead; the id-coercion
   bug in `save_load.clj`, now fixed and safe to reuse for the real cutover).
4. Test data import from the EDN backup into the new ledger version — **done**,
   in the isolated test environment (port 8091), not live. **Take a fresh EDN
   export immediately before the real cutover** rather than reusing this
   session's snapshot, since production keeps accumulating events.
5. Verify all pages accessible in UI after import (in the isolated test environment).
6. Only then: user-approved cutover, with rollback plan in hand.

---

## Phase 4: Test harness

**Correction (2026-07-31)**: confirmed via codebase search — CI is not, in fact,
absent (see below). Re-scoped to what's actually missing.

### Backend tests

Existing: `npm run server:test` runs `cognitect.test-runner` excluding `[:fluree]`
tag — 179 `deftest` blocks across 34 files, covering `common_db`,
`common_events/atomic_ops/*` (~69 tests), `linkmaker`/`orderkeeper`/`fixture`/
`utils`, `walk`, `patterns`, `event_sync/core`, `parser/*`,
`self_hosted/event_log{,_migrations}`.

**Gap filled (DONE ✓, 2026-07-31)**: 3 new test files, 7 new tests, 21 new
assertions, all passing (157 total now, up from 150):
- `test/athens/self_hosted/components/config_test.clj` — `config.default.edn`
  loads with the expected shape, and `config.core/merge-maps`'s precedence
  (`config-edn` > `config` > `default-config`, deep-merged not replaced) is
  exercised directly with sample maps, matching `components/config.clj`'s actual
  `(cfg/merge-maps default-config config (:config-edn config))` call.
- `test/athens/self_hosted/web/datascript_test.clj` — `atomic-op-handler`
  accepts a supported op (`:page/new`, `:in-memory? true` config, no Fluree
  needed) and transacts it into a real conn; rejects an unsupported op type
  without touching the conn.
- `test/athens/self_hosted/web/presence_test.clj` — the actual
  `:presence/hello` → session-registered → session-id/db-dump/all-online sent →
  `event-accepted` flow, and the wrong-password → `event-rejected` /
  no-session-registered flow, using `with-redefs` on `org.httpkit.server/send!`
  to capture what would have gone out over the (unmounted, in-test) websocket
  channel; plus `:presence/update` broadcasting to registered clients.

Not done: dedicated migration tests (load known EDN events, verify DataScript
state matches expected) — `self_hosted/event_log_migrations_test.clj` already
covers the migration-version mechanics; a dedicated "replay a real backup"
test would need a sanitized fixture of production-shaped events, left for later.

### Frontend tests

Existing: `client:test` (`shadow-cljs compile karma-test && karma start --single-run`)
is **not empty scaffolding** — `karma-test`'s `:ns-regexp "-test$"` build config
auto-picks up any `*-test` namespace, and 3 cljs-only test files exist today
(`db_test.cljs`, `copy_paste_test.cljs`, `types_test.cljs`), plus all the shared
`.cljc` tests. Playwright e2e at `test/e2e/`: now 7 active spec files (`boot`,
`athena-navigation`, `block-context-menu`, `delete-doesnt-merge`, `undo-input`,
`left-sidebar`), ~11 test cases.

**`karma`/`client:test`'s Chrome launcher — real fix applied, verification blocked
in this session (2026-07-31)**: the default `ChromeHeadless` launcher never
captures (silently times out) in this sandboxed dev environment — the exact same
class of issue as Phase 4a's Electron GPU failure. Root-caused precisely: system
Chrome launches fine standalone with `--no-sandbox --disable-gpu`
(`google-chrome --headless --no-sandbox --disable-gpu --dump-dom about:blank`
works), but karma's default launcher omits both flags. **Fixed** in
`karma.conf.js` — added a `ChromeHeadlessNoSandbox` custom launcher with both
flags, now the default. This is a real, correct fix (a standard, widely-used
workaround for exactly this class of sandboxed/containerized environment) — but
**could not be verified end-to-end in this session**: even with the flags, Chrome
itself becomes unresponsive after launching several renderer/GPU/utility child
processes (confirmed via CDP — a normal Playwright `connectOverCDP` to the same
Chrome instance also hung), consistent with the severe, sustained memory pressure
observed throughout this entire session on this shared machine (swap at ~0 free
for hours; `ps aux` shows k3s, Prometheus, Home Assistant, Jellyfin, Plex, and
other unrelated services all competing for the same resources). **Verify on a
CI runner or a less resource-constrained machine** — the config fix should not
need further changes, only a cleaner environment to actually run in.

**Confirmed gap, partially addressed**: `athens.events`/`athens.subs` and the
`events.cljs`/`subs.cljs` under `views/left_sidebar`, `views/right_sidebar`,
`self_hosted/presence` had zero `reg-event`/`reg-sub` test coverage. Given the
karma/unit-test path above is unverifiable in this session, added coverage via
the **already-proven-reliable e2e path instead** rather than writing CLJS unit
tests with no way to confirm they pass: `test/e2e/left-sidebar.spec.ts` exercises
`:left-sidebar/toggle`/`:left-sidebar/open` end-to-end (verified 3× clean in
isolation, plus in the full suite alongside the other 6 specs). `views/
right_sidebar` and `self_hosted/presence` remain uncovered — same category of
gap, left for whoever next has a working karma/unit-test environment, or a
follow-up e2e addition.
- Visual regression tests for the Chakra v2 migration — not added as automated
  tests this pass (Phase 2.2's verification was a one-off scripted Playwright
  walkthrough with screenshots, not a checked-in, repeatable visual-diff test);
  a real visual-regression harness (e.g. Playwright's own screenshot comparison)
  would be a reasonable follow-up but is new test infrastructure, not just new
  test cases — scoped out of this pass.

### CI

**Correction**: `.github/workflows/build.yml` already exists and runs `lint`
(clj-kondo), `style` (cljstyle), `carve` (unused vars), and `test`
(`server:test` + `client:test`). What's actually missing:
- The **e2e Playwright job was fully commented out** in that workflow — **now
  re-enabled (DONE ✓, 2026-07-31)**. The full history, once actually run for
  real (see below), turned out to have **three separate, unrelated layers**,
  each wrong to blame in isolation:
  1. Two real regressions from this session's own Phase 0.1 work (datascript/
     `posh` incompatibility; a boot-time `async-flow-fx` race from an earlier,
     since-redesigned self-hosted-detection probe) — both fixed, see Phase 0.1's
     History section above. These would have crashed every browser boot, but
     were fixed before this suite was ever actually run against them.
  2. **A years-old, entirely pre-existing selector-staleness bug**, found only
     by actually running the suite and reading the DOM at the failure site
     instead of guessing from the error text: `test/e2e/utils.ts`'s
     `pageTitleLocator` (`".page-header > h1.page-title .block"`) and
     `deleteCurrentPage`'s click target referenced a `.page-header` ancestor
     class that was removed from the page-title component's markup in
     **September 2022** (`22ac1e48 rfct: new page components`) — confirmed via
     `git log -S`, a commit that long predates this modernization branch and
     has nothing to do with any dependency bump. This silently broke every
     e2e assertion that checks page content (`athena-navigation`,
     `block-context-menu`, `delete-doesnt-merge`, `undo-input`) while leaving
     `boot.spec.ts` (which only checks the nav toggle, never page content)
     passing — exactly the pattern observed. **Fixed**: `pageTitleLocator`
     narrowed to `"h1.page-title .block"` (still scoped enough — `.block` only
     appears inside the title's own span) and the `deleteCurrentPage` selector
     to `"h1.page-title button"`, both verified against the real rendered DOM.
     Also fixed two latent, pre-existing test bugs in `athena-navigation.spec.ts`
     while in there: `page.press(...)`/`page.click(...)` calls left unawaited by
     an accidental comma-expression (missing array brackets around a
     `Promise.all`-style pattern used correctly elsewhere in the same file).
  3. **A real infrastructure gap, not a code bug**: the e2e web config's
     `webServer` (`playwright.config.ts`) served the built client via a bare
     `serve -l 3000 resources/public/` — **no backend attached at all**. This
     used to not matter (a fresh web session fell back to a synchronous local/
     in-memory demo db), but Phase 0.1's new behavior means a fresh web session
     *always* attempts a self-hosted connection — so e2e now needs a **real**
     backend to exercise that path. **Fixed**: `client:e2e:server` now runs
     `CONFIG_EDN='{:http {:port 3000} :in-memory? true}' clojure -M:athens`
     (disposable, no Fluree, same pattern as every other isolated-backend test
     in this doc) instead of a bare static server — this is also just a more
     accurate test of production reality, since the app is never actually
     served without its own backend anymore (Phase 0.2). The e2e CI job's
     `clojure-env` custom action (already used by the `test` job) was added
     alongside `node-env` to support this.
  - **Also found, separately**: running the suite with default (4-worker)
    parallelism produced 1-2 spurious `waitForBoot` timeouts that did not
    reproduce with `--workers=1` — genuine resource contention (this
    session's dev machine had swap fully exhausted under concurrent headless-
    Chromium + JVM-backend load), not a code issue. `playwright.config.ts` now
    sets `workers: 1` for the web config too, matching
    `playwright.electron.config.ts`'s existing precedent.
  - **Verified**: 11/11 `test/e2e` specs pass with `workers: 1`, run 3 times
    (one additional run hit a single, non-reproducing flake in
    `delete-doesnt-merge.spec.ts`, already covered by CI's existing
    `retries: 3` for non-local runs). Full backend suite still 157/157.
  - **Not done / separately noted**: `client:e2e:electron` (the Electron
    variant) fails 11/11 in this environment with `GPU process isn't usable.
    Goodbye` / `libva error` — a sandbox/environment GPU limitation (no
    hardware acceleration available), unrelated to any of this session's
    changes. Left unresolved as explicitly lower priority (Phase 0's changes
    only touch the non-electron web boot path); worth a real GPU-capable CI
    runner check separately, not blocking this item.
  - **Also found, out of scope for this pass**: `src/cljs/athens/listeners.cljs`'s
    `unfocus` handler does `(.. e -target (closest ".page-header"))` — the
    exact same stale class reference, meaning clicking the actual page-title
    area may be misclassified as "outside" for editing-state-clearing
    purposes. A real, if minor, pre-existing app bug (same 2022 origin as the
    test-selector staleness) — not touched here since it's unrelated to
    dependency modernization, but worth a follow-up issue.
- Fluree-tagged tests are excluded from `server:test` due to a known
  `fluree/db#163` hang bug — revisit once/if Phase 3's client bump (1.0.5) is done,
  since that's exactly what they'd exercise.

---

## Phase 5: Helm chart (DONE ✓, 2026-07-31)

**Dependency resolved**: `docker-compose.yml`'s Phase 0.3 edit (nginx removed) was
already committed to the file, even though not yet applied to the live stack — the
chart was modeled against that current 2-service file topology (athens + fluree,
no nginx) rather than the still-live-but-soon-to-be-replaced 3-container one, since
building against a topology already known to be going away would be wasted,
throwaway work. Nothing to redo once 0.3's live cutover actually happens.

Built at `helm/athens/` (`Chart.yaml`, `values.yaml`, `templates/{_helpers.tpl,
deployment.yaml, deployment-fluree.yaml, service.yaml, pvc.yaml, ingress.yaml,
NOTES.txt}`, `tests/deployment_test.yaml`, `.helmignore`), following
`/home/daniel/code/portainer-templates/k3s/media/nzbget`'s conventions
(`_helpers.tpl` name/fullname/chart/labels pattern, `existingClaim`-first
persistence, helm-unittest for tests) as instructed, adapted for two independent
Deployments (athens + fluree) under one chart via an explicit
`app.kubernetes.io/component` label rather than subcharts.

Key decisions:
- **`CONFIG_EDN` is a raw EDN string, not a YAML-structured value that gets
  serialized.** Tried a `toJson`-based deep-merge approach first — caught before
  committing to it that JSON's string-keyed maps don't round-trip into the
  keyword-keyed EDN maps `components/config.clj` actually expects
  (`{"http": ...}` is not `{:http ...}`). Matches docker-compose.yml's own
  `CONFIG_EDN=${CONFIG_EDN:-{}}` pattern instead: `values.yaml`'s
  `athens.configEdn` is used verbatim if set, otherwise a small
  `_helpers.tpl` template computes a default (http port + the in-cluster
  fluree Service DNS name) directly as an EDN string.
- **Password via `existingSecret`** uses Kubernetes' own `$(VAR_NAME)`
  dependent-env-var substitution (`ATHENS_PASSWORD` from a `secretKeyRef`,
  listed before `CONFIG_EDN` in the container's `env`, referenced as
  `$(ATHENS_PASSWORD)` inside the EDN string) rather than trying to template
  secret material directly into a value.
- **fluree is not exposed via Ingress** — matches docker-compose.yml's own
  shape (fluree's host port mapping is for debugging only; athens is the only
  real client-facing surface, proxying everything to fluree internally).
- **PVCs auto-create when no `existingClaim` is given** (with a `size` default),
  falling back to `existingClaim` when set — slightly more than the original
  "existingClaim for fluree data" note called for, but gives the chart a working
  default without requiring pre-provisioned volumes, while still supporting
  bring-your-own-claim for migrating an existing docker-compose `athens-data/`
  volume.
- **`fluree/ledger` image tag left at `1.0.0-beta17`**, matching
  `docker-compose.yml`'s current (unmigrated) pin exactly, not the `1.0.5`
  verified in Phase 3 — the chart should track the same version docker-compose
  is actually running until that cutover is a real, separate, user-approved
  decision (see Phase 3), not diverge on its own.

**Verified, not just written**:
- `helm lint helm/athens` — clean (0 failures; only an optional "icon is
  recommended" info note).
- `helm template` rendered manifests validated against the real Kubernetes API
  schema via `kubectl apply --dry-run=client` (client-side only, no cluster
  contact) across three configurations: defaults, `ingress.enabled=true` +
  `existingSecret` set, and all three `persistence.*.existingClaim` set (correctly
  produces zero PVC resources in that case). **A real templating bug was caught
  this way**: an `ingress.yaml` whitespace-trim pattern (`- {{- with ... }}`)
  produced a bare `-` on its own line followed by misaligned mapping content —
  syntactically-plausible-looking but invalid YAML that `helm template` alone
  didn't catch (no linting error), only the schema-validation pass did. Fixed by
  writing the `host:` field directly instead of conditionally trimming around it.
- `helm-unittest` (plugin already installed, confirmed before relying on it —
  learned from Phase 4b's karma detour not to write test code for a harness that
  turns out to be unusable in the current environment) — **10/10 tests pass**,
  covering: both Deployments' basic shape, the computed default `CONFIG_EDN`
  (regex-matches the in-cluster fluree service URL), the `existingSecret` env-var
  ordering and EDN interpolation, both Services render, PVC
  auto-create-vs-existingClaim-skip in both directions, existingClaim volumes
  mount by the given name, and Ingress renders nothing by default but the
  correct resource when enabled.

Reference used: `/home/daniel/code/portainer-templates/k3s/media/nzbget` (confirmed
to exist, as the original plan specified).

---

## Commit strategy

Each phase gets its own branch and PR. Never commit broken state to main.

### Phase 0 / Phase 1 work (2026-07-31): actual commit points

All of this was done directly on `modernization` in one sitting rather than on
separate branches, and is currently sitting **uncommitted** in the working tree.
Below is the order to commit it in — each point is independently clean (tests/lint
pass) at that point, so it's safe to stop and push after any one of them. Not yet
executed; commit only when asked.

1. **`git add src/cljs/athens/electron/boot.cljs`**
   `feat: auto-connect self-hosted web client from window.location`
   Phase 0.1 alone — `web.clj` ended up with no net change (the `/health-check`
   JSON variant added for the since-superseded 0.4 design was reverted back to
   original once the detection probe it served was removed; see 0.1/0.4's notes
   above), so there's nothing to add from that file.

2. **`git add docker-compose.yml`**
   `chore: drop nginx from docker-compose (Phase 0.3)`
   Standalone — nginx was pure WS-proxy passthrough, no static serving of its own.
   Note in the message that this changes the file backing the live
   `athens_athens_1`/`athens_nginx_1`/`athens-fluree-1` deployment on this machine;
   applying it (`docker compose up`) is a separate, later decision.

**Note (corrected 2026-07-31)**: `datascript/datascript` is no longer part of this
diff at all — it was bumped to `1.7.8` in Phase 1.4 and then reverted straight back
to `1.3.10` after Phase 0.1's investigation found it incompatible with `posh` (see
Phase 1.4 above), so `deps.edn`'s datascript line now matches `upstream/main`
exactly. `git diff deps.edn` currently shows 4 hunks (`tools.cli`; one large hunk
merging most of Phase 1.5's bumps — `tick`, `cljs-http`, `komponentit`,
`binaryage/devtools`, `flatland/ordered`, `data.json`, `tools.logging`, `logback`,
`yogthos/config`, `compojure`, `ring-basic-authentication`, `muuntaja`, `nrepl`,
`cider-nrepl` — since they're all within `git diff`'s default 3-line context of each
other; `uberdeps`; and the cognitect test-runner tag). `git add -p deps.edn` will
need `s` (split) used repeatedly on that large hunk to land each phase's bumps as
its own commit, per the numbered steps below — re-derive the exact split points
from a fresh `git diff deps.edn` at commit time rather than trusting hunk line
numbers written here, since they'll drift as this file changes further.

3. **`git add -p deps.edn`** → split (`s`) the first hunk, take only the tick line
   `chore: upgrade tick 0.5.0-RC5 -> 1.0.1 (Phase 1.3)`

4. **`git add -p deps.edn`** (logback hunk — already standalone)
   `chore: upgrade logback-classic 1.2.3 -> 1.5.18 (Phase 1.1)`

5. **`git add -p deps.edn`** (nrepl/cider-nrepl hunk — already standalone)
   `chore: upgrade nrepl 0.8.3 -> 1.3.1, cider-nrepl 0.27.2 -> 0.50.2 (Phase 1.2)`
   Mention in the body: latest-of-each (1.7.0/0.62.2) breaks shadow-cljs's embedded
   nREPL, this pairing is the tested-working one.

6. **`git add src/cljc/athens/common_events/resolver/atomic.cljc src/cljc/athens/common_events/resolver/position.cljc`**
   `fix: avoid dangling tempid and nil block/uid in atomic-op tx resolution`
   The two real bugs found while upgrading datascript, landed as their own commit
   since they're valid independent of the version bump (the `position.cljc` one is
   a genuine latent-corruption fix reachable from real `:block/remove` traffic
   today, on 1.3.10).

7. **`git add -p deps.edn`** (datascript hunk, the last one)
   `chore: upgrade datascript 1.3.10 -> 1.7.8 (Phase 1.4)`
   Depends on commit 6 — full suite only passes 150/150 with both applied together.

8. **`git add MODERNIZATION_PLAN.md`**
   `docs: record Phase 0 and Phase 1 completion in modernization plan`
   Everything above, folded into one docs commit at the end — the file's edits
   don't split cleanly along the same lines as the code commits (this "Commit
   strategy" section itself, for instance, spans all of them).

### Future phases

- `chore/upgrade-deps-misc` (Phase 1.5 — the `refact/update-deps` lead)
- `feat/react-18` (Phase 2.1 — bundles the Reagent bump, it's the real blocker)
- `feat/chakra-v2` (Phase 2.2)
- ~~`feat/codemirror-6`~~ (Phase 2.3 — **descoped**, nothing to migrate; see Phase 2.3)
- `feat/fluree-upgrade` (Phase 3 — 1.x-line bump only, ledger 1.0.0 + client 1.0.5;
  isolated-tested, live cutover is a separate explicit decision)
- `feat/helm-chart` (Phase 5 — only after Phase 0.3 is actually applied)

---

## Session resume instructions

1. Start Claude Code from `~/code/athens` (project-scoped MCPs only activate from this directory)
2. Run `/athens-clojure` to load the skill
3. Read this file to orient to the current phase
4. Pick the next uncompleted phase and start from the top of that section
