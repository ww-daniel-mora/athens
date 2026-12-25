# Dependency modernization v2 — overview

Full plan: `plans/archive/DEPENDENCY_MODERNIZATION_PLAN.md` (repo root). Narrative findings
log: `plans/archive/MODERNIZATION_LEARNINGS.md` (repo root, appended per phase).

## Why this exists
The first pass (`plans/archive/MODERNIZATION_PLAN.md`, commit `1fd0eb59`) did real work but
consistently stopped at "smaller safe delta" instead of true latest
(shadow-cljs stayed 2.28.23 not 3.4.11, Reagent stayed 1.3.0 not 2.0.1, nrepl
reverted after one failed attempt with no root-cause, Fluree stopped at
1.0.5, malli/reitit/clj-kondo never touched at all), left `package.json`'s
shadow-cljs pin stale even after `deps.edn`'s was bumped, and the whole
effort stalled after one squashed commit while the branch moved on to
unrelated feature work (Prometheus metrics, MCP docs, the full auth/OIDC
feature).

## This pass's rules
- Default to true latest, not smallest safe delta. Only stop short for a
  documented hard blocker (license, confirmed architecture incompatibility,
  real toolchain break) — "needs more code changes" doesn't qualify.
- One commit per logical change, always — verified before landing, not
  batched at the end.
- Completion = `npm run clj:outdated` + `npm outdated` both clean except
  written exceptions: `denistakeda/posh` (removed), `com.fluree/db` pinned
  at 1.0.5 (architectural reason, not licensing — see `mem:modernization/fluree-architecture`),
  SHA-pinned tools (carve/cljstyle/clerk, human judgement per bump).
- Anything reachable from `.cljs`/`.cljc` needs `scripts/shadow-rebuild.sh` +
  `scripts/playwright-boot-check.mjs` + full e2e, not just a clean backend
  suite — this is the datascript/posh incident's lesson (157/157 backend
  tests + 0-warning compile, browser crashed on every boot).

## Phase order
A (GH Actions) → B (backend JVM-only) → C (nrepl, after D) → D (shadow-cljs
3.4.11, JVM+npm paired) → E (datascript + posh replacement) / H (reitit,
malli) → F (React 19 + Reagent 2.0, createRoot) → G (Chakra v3, Panda-CSS
rewrite) → J (npm long-tail) → K (clj-kondo) → L (SHA-pinned tools) → M
(Fluree, independent, can run anytime).

Started 2026-08-01. Check `plans/archive/MODERNIZATION_LEARNINGS.md` for per-phase status
before resuming — it's the source of truth for what's actually landed vs.
still pending, this memory is just the map.