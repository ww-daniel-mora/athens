# Athens — Codex working guide

Athens is a self-hosted knowledge graph. The application is a Clojure/http-kit
backend with a ClojureScript (shadow-cljs, re-frame, Reagent) browser client.
DataScript is the application graph. Fluree keeps it and its history.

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

The code, `docs/` and the decision records in `docs/adr` and `doc/adr` say what is
true now. Plans and working notes go in `plans/`, which git ignores.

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
  only. See `doc/adr/0028-mobile-responsive-web.md`.

A successful compile is not proof that browser runtime behavior works.

## Safety boundaries

`docker-compose.yml` is associated with a real personal Athens deployment and
the `athens-data/` volume may contain live data. Do not run `docker compose
up` or `docker compose down` without explicit user approval.

Prefer `scripts/isolated-backend.sh` for local verification; it uses an
in-memory backend and does not touch the live data volume. A graph from before
December 2026 is in a Fluree ledger; `tools/fluree-v2-export` reads it. Only
ever run that on a copy.

## Useful commands

- `npm run components` — regenerate compiled TSX components before a full
  ClojureScript build when JavaScript component sources changed.
- `npm run server:fluree` — the Fluree server that the backend, its tests and
  the browser tests need. Set `FLUREE_URL` to use another one.
- `npm run server:test` — backend tests.
- `npm run clj:outdated` / `npm outdated` — dependency-currency checks.
- `yarn website:pictures` — takes the pictures of the website again, from a made-up graph.
  Run it after a change to how Athens looks. `PICTURES=board` takes only those with
  "board" in the name.
- `yarn lint` — the code checks. They report nothing on a clean tree. Two more
  run on their own: `yarn style` (format of Clojure files) and
  `yarn docs && yarn lint:docs` (docstrings).
- `yarn test:scripts` — the tests of the scripts in `scripts/`.
- `yarn storybook` — the components in each of their states, on port 6006.
  `yarn storybook:test` runs each story as a test.

