# Athens — Codex working guide

Athens is a self-hosted knowledge graph. The application is a Clojure/http-kit
backend with a ClojureScript (shadow-cljs, re-frame, Reagent) browser client.
DataScript is the application graph and Fluree is the durable event log.

## Project tools

The project-local Codex MCP configuration starts these services when Codex is
opened from this repository:

- `serena`: Clojure/TypeScript LSP navigation, references, diagnostics, and
  project memories. The project definition is `.serena/project.yml`.
- `clojure-mcp`: nREPL evaluation, structural Clojure editing, parenthesis
  repair, nREPL-port discovery, and dependency queries. Its project profile is
  `.clojure-mcp/config.edn`.
- `shadow-cljs-mcp`: last ClojureScript build status.
- `clojars-deps`: authoritative Clojars version lookup before changing
  `deps.edn`.

Use LSP/reference tools to establish a Clojure/ClojureScript change's real
call surface. Use `scripts/dep-usage.sh <term>` to decide whether a dependency
is JVM-only or browser-reachable.

## Current source of truth

Read `DEPENDENCY_MODERNIZATION_PLAN.md` before dependency work and append real
findings/verification to `MODERNIZATION_LEARNINGS.md` when a modernization
phase lands. The old `MODERNIZATION_PLAN.md` is historical context; its early
Electron/workspace-picker instructions no longer describe the current code.

Keep changes as small, independently verifiable commits. Do not stop at an
older dependency merely because an upgrade needs code changes; document any
real hard blocker or exception.

## Verification

- JVM-only changes: `scripts/verify-backend.sh`.
- Browser-reachable `.cljs`/`.cljc` changes: also run
  `scripts/preflight-check.sh`, `scripts/shadow-rebuild.sh`, start an isolated
  backend with `scripts/isolated-backend.sh start`, then run
  `scripts/playwright-boot-check.mjs http://localhost:3013 3`. Stop the
  isolated backend after use.
- Run the targeted Playwright/e2e test for an interaction change. Treat a
  single timeout on this resource-constrained machine as suspect; reproduce it
  in isolation before calling it a regression.
- For any UI change with new or changed interaction (not pure layout), also
  run the affected specs against `playwright.mobile.config.ts` (e.g. `npm run
  client:e2e:mobile -- types.spec.ts queries.spec.ts`). Its projects are
  `mobile-chrome`, `android-tablet` and `firefox-touch`; mobile means Android
  only. See `doc/adr/0028-mobile-responsive-web.md` and
  `MOBILE_EXPERIENCE_PLAN.md` (the current mobile plan;
  `MOBILE_READINESS_ROADMAP.md` is retired history).

A successful compile is not proof that browser runtime behavior works.

## Safety boundaries

`docker-compose.yml` is associated with a real personal Athens deployment and
the `athens-data/` volume may contain live data. Do not run `docker compose
up`, `docker compose down`, `server:fluree`, `server:fluree:down`,
`server:fluree:wipe`, or `server:wipe` without explicit user approval.

Prefer `scripts/isolated-backend.sh` for local verification; it uses an
in-memory backend and does not touch Fluree or the live data volume. The
Fluree beta17-to-1.0.5 deployment cutover is a separately approved operation:
fresh backup and event export, isolated replay rehearsal, rollback plan, then
explicit maintenance-window approval.

## Useful commands

- `npm run components` — regenerate compiled TSX components before a full
  ClojureScript build when JavaScript component sources changed.
- `npm run server:test` — backend tests excluding Fluree integration tests.
- `npm run clj:outdated` / `npm outdated` — dependency-currency checks.
- `clojure -M:clj-kondo --lint src` — lint source; compare against the
  documented baseline instead of assuming the repository is warning-free.

