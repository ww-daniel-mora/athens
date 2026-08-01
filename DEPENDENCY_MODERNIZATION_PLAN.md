# Dependency modernization, take two — actually reach current

## Context

The prior modernization pass (`MODERNIZATION_PLAN.md`, Phases 0-5, all landed in one 44-file/~2700-line commit `1fd0eb59`) did real, verified work — but under-delivered against its own stated goal ("getting onto supported software is inviolate"). Diagnosed exactly how, from the actual git history and a fresh `npm run clj:outdated`/`npm outdated` run:

1. **Stopped at "smaller safe delta" instead of true latest, every time it had the choice.** shadow-cljs stayed on 2.28.23 (3.4.11 exists), Reagent stayed at 1.3.0 (2.0.1 exists, explicitly to dodge needing React 19), nrepl/cider-nrepl were reverted to old pins after one failed "latest" attempt with the root cause never actually chased down, Fluree's client stopped at 1.0.5. Malli, reitit, and clj-kondo (a **March-2022** linter build) were never touched at all.
2. **A half-applied pairing**: `deps.edn`'s `thheller/shadow-cljs` went to 2.28.23 but `package.json`'s `"shadow-cljs": "2.19.5"` was never bumped — the two halves of one tool drifted apart and nobody noticed.
3. **Scope drift.** After the one dependency commit, the branch moved straight into unrelated feature work (Prometheus metrics, an MCP design doc, a full multi-stage auth/OIDC feature) and never came back to the dependency thread. The "inviolate" goal was abandoned in practice after a single pass.
4. **The plan's own commit discipline was never followed.** It lays out a careful one-change-per-commit strategy, hunk-split instructions and all — then everything landed as one giant commit anyway.
5. **The one piece with a real, already-verified-safe fix sitting undone**: Fluree 1.0.5 was isolated-tested successfully but the live deployment (still on `fluree/ledger:1.0.0-beta17`) was never actually cut over — "pending approval" that was never followed up on.

**This pass's mandate, from the user directly**: behavior is the pin, not implementation — real rewrites are fully in scope wherever a major version needs one (Reagent's `createRoot` switch, Chakra v3's Panda-CSS rewrite, replacing `posh`). The only valid reason to stop short of latest is a documented hard blocker (license, a confirmed-incompatible architecture change, a real toolchain break with no workaround) — "it needs more code changes" does not qualify. Completion criterion: `npm run clj:outdated` and `npm outdated` both report nothing actionable, except explicitly-justified, written exceptions. Don't stop until that's true.

Research for this plan (fresh Clojars/npm/GitHub checks, not trusted from the old plan or from memory) was done via a Plan subagent working from this same checkout; its full findings are folded in below, including things the user's own original ask didn't flag (GitHub Actions' `.github/custom-actions/*` pins, the real shadow-cljs npm/JVM pairing behavior traced from its actual source, fresh Fluree 2.x licensing/architecture research, a concrete `posh` replacement recommendation with a measured blast radius).

## Process guardrails (every phase, no exceptions)

1. **One logical change per commit, always** — this is the exact discipline the old pass stated and skipped. `deps.edn`/`package.json` diffs get split with `git add -p` as you go, not squashed at the end.
2. **Re-verify every target version at execution time** via `clojars-deps` MCP / `npm outdated` / `npm view <pkg> versions` — versions in this doc are a snapshot from today.
3. **A phase isn't done until its line is gone from `npm run clj:outdated` / `npm outdated`, or has a written exception.** Exceptions already known going in (stated now so they don't drift into silent scope cuts later): `denistakeda/posh` (removed, not upgraded), `com.fluree/db` staying on `1.0.5` (real architectural justification below, not the old plan's imprecise licensing claim), `borkdude/carve`/`mvxcvi/cljstyle`/`io.github.nextjournal/clerk` (git-SHA pinned, human judgement per bump, handled in Phase L).
4. **No unrelated feature work starts until both outdated checks are clean** (modulo the exceptions above). This is the rule the old pass stated and then broke.
5. **Browser-runtime verification is mandatory for anything reachable from `.cljs`/`.cljc`.** `scripts/dep-usage.sh <term>` classifies JVM-only vs. browser-reachable. JVM-only → `scripts/verify-backend.sh` suffices. Browser-reachable → that **and** `scripts/shadow-rebuild.sh` + `scripts/playwright-boot-check.mjs <url> 3` against `scripts/isolated-backend.sh start`. A clean compile is necessary, not sufficient — the datascript/posh incident (157/157 backend tests + 0-warning compile, browser crashed on every boot) is why.
6. **Run `scripts/preflight-check.sh` before any Playwright/e2e cycle** (shared, heavily-loaded machine). A lone flake gets re-run in isolation 2-3× before being treated as a regression; one that reproduces consistently in isolation is real.
7. **Default bias is true latest, not smallest safe delta.** Only stop short for a documented hard blocker.
8. **Restart any running JVM/shadow-cljs watch before testing a dep bump** — it won't pick up `deps.edn`/`package.json` changes on its own.
9. **Use Serena's LSP tools, not just grep, for finding what a change actually touches** — `find_referencing_symbols`/`find_symbol` for every "does anything still call this" question (posh's 4-function surface, `reagent.dom/dom-node`, `force-update`, every Chakra component touched in Phase G), `get_diagnostics_for_file` as an extra post-change check beyond compile/test. Precise, not text-pattern-based — matters most for Phase G's rewrite scale.
10. **Maintain `MODERNIZATION_LEARNINGS.md` (new file, repo root) as you go** — one entry per phase, written when the phase lands, not reconstructed afterward: what changed, what broke and the real root cause (not just "reverted"), what was verified and how. This is the piece the old plan actually did well (its Phase notes are detailed and honest) — keep doing that, but as its own file so it doesn't bloat the plan doc itself. **Also write a Serena project memory per significant finding** (`mcp__serena__write_memory`) — this project's own established convention already leans on Serena memories for cross-session continuity; use it for real this time, especially for anything a *future* session would need before touching the same area again (the posh replacement's design, the shadow-cljs npm/JVM pairing behavior, Fluree's actual current architecture).

**Completion criterion**: `npm run clj:outdated` and `npm outdated` both clean except the written exceptions above.

## Phase ordering

```
A. GitHub Actions (mechanical, zero app-code risk) — first, cheap win
B. Backend JVM-only low-risk bumps (batched by coupling)
C. nrepl/cider-nrepl — root-cause for real, after D not before
D. shadow-cljs 2.28.23 → 3.4.11 (JVM + npm paired) — gates everything cljs-touching below
        ├── E. datascript + posh replacement   ├── H. reitit / malli
        └── (blocks F's verification being clean)
F. React 18→19 + Reagent 1.3→2.0 (createRoot, dom-node, force-update)
        — needs D, and a clean E first
G. Chakra v2 → v3 (Panda-CSS rewrite) — needs F's React 19 peer deps
J. npm long-tail (Sentry, framer-motion, dnd-kit, js-joda, katex, luxon,
   TypeScript, babel/playwright/karma/misc) — after F/G, no hard block otherwise
K. clj-kondo (2022→2026 build + config migration)
L. SHA-pinned tools: carve, cljstyle, clerk (human judgement per bump)
M. Fluree — independent, can run in parallel with anything above
```

**Why**: A is free and establishes the one-commit-per-item habit before anything hard. B/C are JVM-only so can't break the browser; C (nREPL) goes after D because shadow-cljs's *own* embedded nREPL was the site of the original incompatibility — bumping shadow-cljs first means a future nREPL regression is attributable to one change, not two stacked ones. D gates everything touching `.cljs` (its `exports`-field npm resolution already bit the old Chakra v2 pass once). E goes before F on purpose: the worst debugging experience in the old pass came from stacking an unverified datascript bump under a boot-time race — get datascript/posh to a clean, independently-verified state first, so any new boot failure under F (React 19/Reagent 2's createRoot changes exactly the render-timing assumptions that old race lived in) is unambiguously F's. G needs F's React 19 peer deps. J is sequenced after F/G so its verification isn't confounded by concurrent churn, but has no hard block otherwise. M is fully independent (backend-only, isolated Fluree client/server boundary).

---

## Phase A — GitHub Actions

Mechanical, no app code touched.

- `.github/workflows/build.yml`: `actions/checkout@v2`→`v7` (every job), `actions/cache@v2`→`v6`, `actions/download-artifact@v2`→`v8`, `actions/upload-artifact@v2`→`v7`, `docker/build-push-action@v2`→`v7`, `docker/login-action@v1`→`v4`, `docker/metadata-action@v3`→`v6`, `docker/setup-buildx-action@v1`→`v4`, `docker/setup-qemu-action@v1`→`v4`, `amondnet/vercel-action@v20`→`v42`, `DeLaGuardo/setup-clj-kondo@master`→pin to the version landed in Phase K.
- **`.github/custom-actions/{node-env,clojure-env}/action.yml`** — their own separate pins, missed by a plain `build.yml`-only look: `actions/cache@v2`→`v6` (both files), `actions/setup-java@v2`→current, `DeLaGuardo/setup-clojure@3.5`→current.

Read each action's own changelog for the major boundaries actually crossed (e.g. `upload-artifact@v4`'s no-longer-merges-into-existing-artifact behavior) before bumping blind. Verify by pushing and watching the workflow run green on GitHub itself — no local script applies here. Commit per action-family (actions/*, docker/*, vercel-action, custom-actions), not one giant workflow diff.

---

## Phase B — Backend JVM-only low-risk bumps

All confirmed zero `.cljs`/`.cljc` reach via `scripts/dep-usage.sh`, except as flagged. `scripts/verify-backend.sh` per batch.

- **B.1 — remove, don't bump, `com.taoensso/sente`.** Grep hit was a false positive ("represented" contains "sente") — Athens implements its own WS protocol directly over http-kit, not Sente's. Delete the dependency; confirm via `clojure -Stree` nothing transitively needs it.
- **B.2 batches** (bump → restart JVM → verify → commit, one batch at a time):
  - `org.clojure/clojure` 1.11.1→1.12.5 + `org.clojure/clojurescript` 1.11.60→1.12.145 together — browser-reachable by definition, run the full shadow-rebuild+playwright cycle too, not just backend suite.
  - `com.stuartsierra/component` 1.0.0→1.2.0 + `component.repl` 0.2.0→1.0.0 — verify with a real `(go)`/`(reset)` cycle in `server:repl`, not just the test suite (component's dev-loop behavior isn't exercised by `cognitect.test-runner`).
  - `http-kit/http-kit` 2.5.3→2.8.1 + `ring/ring-core` 1.9.5→1.15.5 together — verify the actual WS upgrade path against a real socket via `isolated-backend.sh`, not just a mocked-channel test.
  - `ch.qos.logback/logback-classic` 1.5.18→1.6.1 — recheck `slf4j-api`'s transitive resolution via `clojure -Stree`.
  - `instaparse/instaparse` 1.4.10→1.5.0 — **browser-reachable** (`parse_renderer.cljs`) despite looking backend-ish; full cycle required, specifically exercise block-ref/tag/link parsing in the manual pass.
  - `io.prometheus/simpleclient_hotspot` 0.12.0→0.16.0 — verify `/metrics` still emits.
  - `com.github.jpmonettas/flow-storm-{dbg,inst}` 3.0.231→3.7.5 — dev-only, verify `clojure -X:flowstorm` launches.
  - `com.rpl/specter` 1.1.3→1.1.6 — **browser-reachable**, small bump, still run the full cycle.
  - `org.clojure/data.json` 2.5.1→2.5.2, `tools.cli` 1.1.230→1.4.256, `tools.logging` 1.3.0→1.3.1, `com.widdindustries/cljc.java-time` 0.1.9→0.1.18 — low risk, one batch.

---

## Phase C — nrepl / cider-nrepl: root-cause it this time

The old pass's "latest of each" (nrepl 1.7.0 + cider-nrepl 0.62.2) broke shadow-cljs's embedded nREPL (`ArityException: wrap-describe`) and was reverted without finding why. Do this **after** Phase D — the working hypothesis is shadow-cljs 2.19.5-era vendored nREPL code assuming an older API shape, which 3.4.11 may have already fixed.

1. Re-attempt current-latest nrepl + cider-nrepl against shadow-cljs 3.4.11 first.
2. If still broken: read shadow-cljs 3.4.11's actual embedded-nREPL source at the real crash site (not the error text alone) to find the true cause.
3. If still broken: bisect nrepl and cider-nrepl independently to isolate which side's API assumption shadow-cljs depends on.
4. Land whatever genuinely works. If a real incompatibility remains even on 3.4.11, that's the documented-blocker case — write the actual root cause down, not "latest breaks it."
5. Verify both surfaces: `list_nrepl_ports` finds shadow-cljs's own nREPL (port 8777) with a live eval and zero middleware warnings, **and** the backend's own optional nREPL component (via `isolated-backend.sh`) connects too.

---

## Phase D — shadow-cljs 2.28.23 → 3.4.11 (JVM + npm paired, for real)

**Traced from source**: in this project's `:deps`-mode `shadow-cljs.edn`, the npm package's own declared version is cosmetic only — the actual compiler comes from `deps.edn`'s `thheller/shadow-cljs` coordinate. So `package.json`'s stale `2.19.5` wasn't silently breaking the JVM-side tool day-to-day, but it *is* a real hygiene bug (misleading pin, affects the npm package's own runtime deps like `ws`, matters for anyone running bare `npx shadow-cljs`). Fix properly: bump both together, in the same commit, going forward always keep them paired.

1. **Java version check first** — shadow-cljs 3.x's Closure Compiler bump needs **Java 21 minimum**. Verify dev machine and CI's actual `java -version` before anything else; this is a new hard prerequisite the old plan never hit at 2.28.23.
2. Read the full 2.28→3.4 CHANGELOG span (not just 3.0.0's notes) — config-format changes, `:npm-deps {:install false}`'s continued correctness, the `exports`-field npm resolution behavior that already bit Chakra v2 once (confirm 3.x is a superset of 2.24.0's fix, not a regression).
3. Re-check `shadow-cljs.edn`'s `:js-options`/`:closure-defines`/`:external-config` blocks parse under 3.x's schema.
4. Verify: `scripts/shadow-rebuild.sh` clean full rebuild (compiled-file count sanity-checked against the last known-good ~1900-file ballpark), `scripts/playwright-boot-check.mjs <url> 3` clean, full `test/e2e` suite, backend suite, and `list_nrepl_ports` (feeds directly into Phase C).

---

## Phase E — datascript + replacing `posh` (hard item #1)

**`posh` status, verified fresh**: 3 versions ever published on Clojars, last release 2020, antq can't even resolve a version tag. Essentially abandoned. **Blast radius, confirmed by grep**: exactly one file requires it — `src/cljs/athens/reactive.cljs` (209 lines, whose own docstring already says no other namespace should import posh directly). Full surface used: `p/posh!` (attach), `p/get-posh-atom` (debug-only), `p/pull` (reactive single-entity pull, 8 call sites), `p/q` (reactive query, 3 call sites) — both `pull`/`q` return something Reagent already knows how to `deref` reactively; posh's real job is just "recompute and update an atom when the tx-report overlaps."

**Rejected alternatives**: `re-posh` (same author) adds re-frame `reg-sub` machinery Athens doesn't use this way, and is still built on the same unmaintained `posh` core — doesn't solve anything. Forks of `re-posh` (not of `posh` itself) found in a search have unverifiable maintenance intent and are more due-diligence than just doing the reimplementation directly.

**Recommendation: reimplement the 4-function surface directly**, using `d/listen!`/`d/unlisten!` on `db/dsdb` plus a Reagent ratom per reactive pull/query, reset inside the listener callback (Reagent's own equality check on `reset!` already avoids spurious re-renders — no need for posh's datom-level diffing sophistication at this single-conn scale).

1. Reimplement `reactive.cljs` **while still on datascript 1.3.10** (isolates the rewrite from the version-bump question). Verify with the full cycle **plus** a real manual pass exercising every `get-reactive-*` consumer (sidebars, page/block views, Athena search, linked references) — a boot-check alone wouldn't catch a reimplementation that fires but pulls stale data.
2. Remove `denistakeda/posh` and `datascript-transit/datascript-transit` from `deps.edn` (check the latter isn't independently used first, via `dep-usage.sh`).
3. Full `test/e2e` suite as real coverage for the rewrite (already exercises page/block creation, indent/outdent, undo, context menu, left sidebar).
4. Bump `datascript/datascript` 1.3.10 → current latest. Re-verify (don't assume verbatim) whether the old pass's two tx-validation fixes (`atomic.cljc`'s `event-ref` stub, `position.cljc`'s nil-parent-uid guard) are still needed against fresh data — they're independently valid either way.
5. Full verification cycle again — now testing DataScript's own behavior against a small, understood hand-rolled layer instead of "DataScript plus an unmaintained 2020 wrapper."
6. Commits: (a) the `reactive.cljs` rewrite alone, on old datascript; (b) posh/datascript-transit removal; (c) the datascript bump + any needed fixes as one dependent commit.

---

## Phase F — React 18→19, Reagent 1.3.0→2.0.1

Needs D and a clean E first.

- `src/cljs/athens/views/pages/graph.cljs:257` — `reagent.dom/dom-node`, **removed** (not just deprecated) in Reagent 2.0. Migrate per Reagent 2.0's own migration guide (a `:ref` callback, most likely).
- `src/cljs/athens/core.cljs` — the actual `createRoot` switch, deferred twice already. **Before touching this, re-read the Phase 0.1 async-flow-fx incident in the old plan in full** (two concurrent `:boot` dispatches corrupted `day8.re-frame.async-flow-fx`'s seen-events tracking) — `createRoot`'s batching/`flushSync` differences change exactly the class of timing assumption that bug lived in. Grep fresh for any dispatch-then-immediate-DOM-read pattern as part of this phase's own investigation, don't just trust a clean compile.
- `force-update`'s arity change — zero current usages confirmed via grep, re-check after the bump (macro expansion could theoretically introduce one).
- `package.json` react/react-dom → current 19.x.
- Re-check peer deps for `react-window`, `react-force-graph-2d`, `react-error-boundary`, `react-intersection-observer`, `react-colorful`, `@dnd-kit/*`, `framer-motion` against React 19 here; their own major-version bumps happen in Phase J.

**Verify with a *repeated* full e2e run (3×, not once)** given the render-timing-change history here — a single clean run isn't sufficient evidence for this phase specifically.

Commits: reagent+react bump together; `dom-node` fix; `createRoot` switch — in that order, each independently verified, so a regression in one isn't confused with the others.

---

## Phase G — Chakra UI v2 → v3

Needs F. Real rewrite — v3 replaces `extendTheme`/`useMultiStyleConfig`/`StylesProvider`/`useStyles` with a Panda-CSS `createSystem`/recipe model entirely (confirmed: v1→v2 didn't touch this, v3 does). The old v1→v2 pass touched 77 files; expect at least that scope. Own dedicated sub-plan:

1. Run `npx @chakra-ui/codemod upgrade --dry` against `src/js/components/` first, read the full diff shape before committing to anything.
2. Theme rewrite: `theme.js`'s `extendTheme` → `createSystem`/tokens/recipes/slot-recipes — the one piece the codemod won't fully automate, budget real review time.
3. Run the codemod for real, then manually review every touched file (Chakra's own guide says the codemod needs manual review for custom components/wrappers/modals/theme tokens — applies directly to Athens's own Box/Button/Menu/Popover/Modal wrapper patterns).
4. `peerDependencies`: v3 wants `@emotion/styled`/`framer-motion` decoupled from Chakra's internals — check for direct (non-Chakra) usages before removing anything. Node 20+ minimum, verify dev/CI Node version.
5. Re-verify (don't assume carried over) the two real v1→v2 breaks: `keyframes` re-export, `createStandaloneToast()`'s return shape (`src/cljs/athens/util.cljs`/`views.cljs`).
6. Verify via the e2e suite (already exercises most of the touched components through real flows) plus a scripted Playwright walkthrough + screenshots for anything it doesn't (block context menu, workspaces popover, Athena search).
7. Watch for a repeat of the `exports`-field npm-resolution surprise Chakra v2 hit against shadow-cljs — if Panda-CSS's build output trips something new in shadow-cljs 3.x, that's real information to document, not route around silently.

Big enough to warrant its own branch/PR; still one-commit-per-step internally.

---

## Phase H — reitit 0.5.13→0.10.1, malli 0.5.1→0.20.1

Both browser-reachable (`reitit`: `router.cljs` only; `malli`: `events.cljs`/`effects.cljs` + `common_events/{schema.cljc,graph/schema.cljc}`) — full cycle for both. Large version spans neither this plan nor the old one has read the actual changelogs for yet — that read is a required first step at execution time. Independent libraries, no coupling — bump one at a time, verify each with the full cycle, commit separately.

---

## Phase J — npm long-tail (after F/G)

- **Sentry**: `@sentry/react` 6.19.7→10.x, `@sentry/integrations`/`@sentry/tracing` similarly. **Real code change, not just a version bump**: `@sentry/tracing`'s exports moved into `@sentry/react` at v8; any direct import from `@sentry/tracing` needs updating. Read the v6→v7, v7→v8, v9→v10 migration guides **in sequence** (APIs removed at v8 are documented in the v7→v8 guide, not the v9→v10 one) — grep actual Sentry API usage (init, `withScope`/`captureException`/spans) and cross-check each.
- **TypeScript** 4.3.5→7.x — **lower real risk than the version count suggests**: `tsconfig.json` is editor-only (`noEmit: true`), nothing runs `tsc` in CI or any npm script — the real compiler is `@babel/preset-typescript`, which strips syntax without evaluating `strict`/`target`/`module` semantics. TS 7's breaking changes mostly hit `tsc`'s own defaults and the compiler-as-a-library API, neither of which gates this build. Bump straight to current, keep `tsconfig.json`'s explicit `target`/`module`/`strict` pins, confirm `npm run components`'s Babel output is unchanged. Making `tsc --noEmit` pass under the new stricter defaults is real, separate follow-up work, not a blocker for this pass.
- `framer-motion` 6.5.1→12.x — verify direct (non-Chakra) usages separately from whatever Chakra v3 itself needs.
- `@dnd-kit/{core,sortable}` → current — verify block reordering via a scripted Playwright interaction, not just boot-check (breaking changes here tend to be sensor/event-shape, invisible to a static compile).
- `@js-joda/{core,locale_en-us}` → current — smoke-test date formatting (daily notes, task due-dates) since `cljc.java-time` wraps this.
- `katex`, `luxon`, `react-error-boundary`, `react-intersection-observer`, `react-window` — independent moderate majors, one at a time, verify via existing feature coverage or a targeted manual pass.
- **Low-risk mechanical tail**, batched: babel family (keep in lockstep), `playwright`/`@playwright/test` (read breaking-change notes across the span anyway), karma family, `emoji-picker-element`, `polished`, `tslib`, `turndown`, `rimraf`, `serve`, `standard-version`, `vercel` CLI, `concurrently`, `gh-pages`, `babel-plugin-styled-components`.

---

## Phase K — clj-kondo: `v2022.03.09` → current (~4 years)

Both `deps.edn`'s `:clj-kondo` alias and the `.github/workflows` action pin.

1. Bump, run `clojure -M:clj-kondo --lint src`, diff against the documented baseline (2 pre-existing errors — `event_log.clj:153`, `patterns.cljc:102`, both `Expected: long, received: number` — and ~42 warnings).
2. Expect the finding set to shift (new default rules) — that's not itself a regression; look for a genuinely new *class* of finding, not just a changed count.
3. Update `.clj-kondo/config.edn` to an intentionally reviewed configuration rather than accepting whatever the new default produces.
4. Pin the `DeLaGuardo/setup-clj-kondo` action version (Phase A left it floating on `master`) to match.

---

## Phase L — SHA-pinned tools: carve, cljstyle, clerk

Human judgement per tool, not a mechanical bump.

1. Identify a reasonable current commit/tag via `git ls-remote --tags` / the upstream repo's recent history (same approach the old pass used successfully for the cognitect test-runner SHA).
2. Read the commit range for anything CLI-interface-relevant (carve's `:opts` shape, cljstyle's config schema, clerk's notebook-invocation API).
3. Verify each tool actually runs and produces sane output (`yarn carve`, `clojure -M:cljstyle check`, `clojure -M:notebooks`) before committing.

---

## Phase M — Fluree (hard item #2)

**Fresh research, not trusted from the old plan**: Clojars history shows `1.0.5` is the last 1.x release; `2.0.0-alpha1` is the very next thing published — the 2.x line is the *same* architectural break as 3.x, just numbered differently, not a continuation of the old product.

**Licensing, checked against the actual tagged source**: the `v2.0.3` git tag's own `LICENSE` is EPL-2.0 (genuinely open), not BSL. BSL only applies starting at the (unreleased, Clojars-absent) v4.0.0 line per the `main` branch's current `LICENSE` file. **The old plan's licensing claim was imprecise** — `2.0.3` itself isn't BSL-encumbered. That's not the actual blocker.

**Architecture, checked directly**: `fluree/db` v2.x is now "a stateless database as a library" meant to pair with `fluree/server` — a separate repo, multi-node consensus + nameservice deployment model, replacing the single-container Raft-log `fluree/ledger` deployment Athens runs today. Different network protocol, different deployment topology, different query languages (SPARQL/JSON-LD/openCypher vs. the FlureeQL-family `fdb/*` API `event_log.clj`/`fluree/utils.clj`/`components/fluree.clj` are built entirely around, none of which carries over).

**Recommendation: stay on `com.fluree/db 1.0.5` / `fluree/ledger` for this pass**, with the corrected justification written down (architectural — different topology/protocol/query-language, not licensing) rather than the old plan's imprecise claim repeated. This is a documented exception (guardrail 3), evidence-based, not "more code changes" as an excuse.

**Trigger to revisit**: `fluree/db#163`'s hang bug becomes actually blocking (not just CI-inconvenient), or a genuine security fix ships only on 2.x+, or a dedicated Fluree-replacement project gets chartered — at which point the 2.x-vs-4.x/BSL tradeoff (now precisely understood) is the real decision.

**Live cutover — fold into this pass, don't defer silently again**: the *client library* target isn't changing, but the live deployment is still on ancient `fluree/ledger:1.0.0-beta17` even though `1.0.5` was already isolated-verified as safe last time.
1. Fresh backup + fresh EDN event export immediately before starting (don't reuse the old session's snapshot — production has kept accumulating events).
2. Re-verify the event-replay migration path (not raw volume copy — already confirmed to fail with Raft-log corruption between beta17 and 1.0.5) against the fresh export, in isolation.
3. Written rollback plan before cutover: old image + untouched original volume kept available through a defined bake-in period.
4. Explicit user go-ahead for the actual cutover window — this is a real, live personal instance.
5. Post-cutover: confirm via real app content, not just a health-check 200; retain both fresh backups durably.

If the live cutover isn't wanted inside this pass's scope, the explicit fallback is batching it with Phase 0.3's already-pending (written but unapplied) `docker-compose.yml` nginx removal, next time the live stack is touched for that reason anyway — a dated trigger, not an unowned TODO.

---

## New artifacts to create at execution start

- `DEPENDENCY_MODERNIZATION_PLAN.md` (repo root) — this document, committed, so it's not just a local Claude Code plan-mode file.
- `MODERNIZATION_LEARNINGS.md` (repo root) — narrative findings log, one entry per phase as it lands (what changed, what broke and why, what was verified) — same honesty/detail level the old plan's Phase notes already had, kept as its own file.
- Serena project memories per significant finding (`mcp__serena__write_memory`) — matches this project's own established cross-session-continuity convention; write one for anything a future session would need before touching the same area again (the posh replacement's design, shadow-cljs's npm/JVM pairing behavior, Fluree's current architecture).

## Verification summary (applies throughout)

- JVM-only change → `scripts/verify-backend.sh`.
- Anything reachable from `.cljs`/`.cljc` → that, plus `scripts/shadow-rebuild.sh` + `scripts/playwright-boot-check.mjs <url> 3` against `scripts/isolated-backend.sh start`, plus the full `test/e2e` suite where the phase touches something e2e already covers.
- Phases F and G specifically: repeated (3×) full e2e runs, not one, given the render-timing/large-rewrite history.
- `scripts/preflight-check.sh` before any Playwright cycle; a lone flake gets isolated re-runs before being called a regression.
- Exit condition for the whole pass: `npm run clj:outdated` and `npm outdated` both clean except the written exceptions (`posh` removed, `com.fluree/db` pinned with the corrected justification, SHA-pinned tools handled per-bump in Phase L).
