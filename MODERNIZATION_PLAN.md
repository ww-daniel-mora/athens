# Athens Modernization Plan

> Written: 2026-07-30. Branch: `modernization` (from upstream/main @ b463a97).
> Resume: start Claude Code from `~/code/athens`, run `/athens-clojure`, read this file.

## Goals

1. **Self-hosting first-class** — single `docker compose up`, no connection wizard, no workspace selector
2. **Dependency modernization** — one-by-one upgrades with migration guides, incremental working commits
3. **Fluree upgrade** — `1.0.0-beta17`/`rc33` → current, with data migration for 2991-event prod database
4. **Test harness** — test coverage at each migration step
5. **Helm chart** — none exists; create one as self-hosting matures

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

### 0.1 — Auto-connect from window.location

File: `src/cljs/athens/electron/boot.cljs`

Currently: browser build shows connection wizard (`:boot` event → checks URL params → else shows modal).

Change: in the `:boot` event handler, detect web mode (`not electron?`) and auto-construct the WebSocket URL from `js/window.location`:
```clojure
(defn derive-server-url []
  (let [loc js/window.location]
    (str (.-protocol loc) "//" (.-host loc))))
```
Then call `[:remote/connect! {:url (derive-server-url) :name "default" :password ""}]` directly, bypassing the modal.

For password-protected instances: read from a `?password=` query param or a `<meta>` tag injected by the server.

Files to change:
- `src/cljs/athens/electron/boot.cljs` — boot event, skip wizard in non-electron mode
- `src/cljs/athens/electron/db_modal.cljs` — can be skipped entirely for web build
- `src/cljs/athens/electron/utils.cljc` — `resolve-ws-url` already handles `http://host:port` → `ws://host:port/ws`; verify it works with `window.location.origin`

### 0.2 — Bundle web client in the JAR

Currently: v2.0.0-beta.15 backend has NO static file serving (`/health-check` and `/ws` only). The `/opt/athens/` deployment uses a separate nginx container serving the extracted web client.

Change: add `wrap-resource "public"` middleware to the http-kit handler (`:latest` image already does this).

File: `src/clj/athens/self_hosted/components/web.clj`
```clojure
(-> handler
    (ring.middleware.resource/wrap-resource "public")
    (ring.middleware.content-type/wrap-content-type))
```

The compiled web client (`resources/public/`) is already on the classpath — the JAR build includes it.

Build command for static web client: `npm run client:web:static` (shadow-cljs release `:app` + copy to `resources/public/`)

### 0.3 — Single docker-compose.yml

Remove the nginx container. The athens container serves both the API and static files.

```yaml
services:
  athens:
    ports:
      - "3000:3010"
    # Remove separate nginx service
  fluree:
    # unchanged
```

### 0.4 — Optional: password from environment

If `CONFIG_EDN` has `:password "..."`, auto-pass it from a `?password=` query parameter or via the `window.location` approach. This enables bookmark-able authenticated links.

---

## Phase 1: Low-risk dependency upgrades

All of these should be doable in isolation with minimal code changes. Do them one PR at a time.

### 1.1 — logback-classic 1.2.3 → current (EOL security fix)

`deps.edn`: `ch.qos.logback/logback-classic {:mvn/version "1.5.x"}` (check current with clojars-deps MCP)

Breaking changes: logback 1.3+ requires SLF4J 2.x. Update `org.slf4j/slf4j-api` and `org.slf4j/jul-to-slf4j` if present. Check for `logback.xml` config format changes (mostly backwards compatible).

Test: `npm run server` starts without logging errors; log format looks correct.

### 1.2 — nrepl + cider-nrepl (dev deps only)

`deps.edn`:
- `nrepl/nrepl {:mvn/version "1.3.1"}` (from 0.8.3)
- `cider/cider-nrepl {:mvn/version "0.50.x"}` (from 0.27.2) — check current

These are dev-only (`:repl` alias). Breaking changes: nREPL 1.x removed some deprecated middleware. The `user.clj` Stuart Sierra helper should be unaffected.

Test: `npm run server:repl` starts, editor connects, `(go)` works.

### 1.3 — tick 0.5.0-RC5 → stable

`deps.edn`: `tick/tick {:mvn/version "0.6.x"}` (check current)

`tick` 0.6 stabilized the API from RC. Grep for tick usages: `rg "tick\." src/` — check for any deprecated functions. Tick changelog is at https://github.com/juxt/tick/blob/master/CHANGELOG.adoc

### 1.4 — datascript 1.3.10 → current

`deps.edn`: `datascript/datascript {:mvn/version "1.7.x"}` (check current with clojars-deps MCP)

DataScript has a detailed changelog. Key: 1.4+ changed some query behavior; check `src/cljs/athens/db.cljs` and all `d/q` calls. Run `npm run server:test` after.

---

## Phase 2: Frontend dependency upgrades

These require more effort due to breaking API changes.

### 2.1 — React 17 → React 18

`package.json`: `"react": "^18.x"`, `"react-dom": "^18.x"`

Breaking changes: `ReactDOM.render` → `ReactDOM.createRoot`. Reagent (the ClojureScript React wrapper) has explicit React 18 support from v1.2+. Athens uses Reagent 1.3.0 which already supports React 18.

Files to check: any direct `ReactDOM.render` calls in `src/js/` or JS interop in ClojureScript.

Test: `npm run client:watch`, open browser, verify app renders.

### 2.2 — Chakra UI v1 → v2 (or v3)

This is the largest frontend change. Chakra v2 has significant breaking API changes; v3 (released 2024) has more. v1 is EOL.

Strategy: migrate to v2 first (closer to v1 API), then v3 separately, or jump to v3 directly.

Approach: grep for all Chakra component imports — `rg "@chakra-ui" src/`. Map each v1 component to its v2/v3 equivalent. The Chakra migration guide is comprehensive.

Key changes in v2:
- `CSSReset` removed (built-in)
- `extendTheme` API changed
- Some component prop names changed

Test: visual regression — open all major pages, compare layout.

### 2.3 — CodeMirror 5 → CM6

This is a complete rewrite. CodeMirror 6 has no backwards compatibility with CM5.

Athens uses CodeMirror as the block editor. The entire editor integration will need to be rebuilt using CM6's extension system.

Strategy: create a new `src/cljs/athens/views/editor_v2.cljs` using CM6, feature-flagged. Migrate block types incrementally.

Libraries: `@codemirror/state`, `@codemirror/view`, `@codemirror/basic-setup`

This is a multi-week effort. Do it last among frontend upgrades.

---

## Phase 3: Fluree upgrade (highest risk)

### Current state

- Fluree ledger: `1.0.0-beta17` (Docker image: `fluree/ledger:1.0.0-beta17`)
- Fluree client: `com.fluree/db 1.0.0-rc33`
- Production database: 2991 events, backed up at `~/Documents/athens-fluree-backup-20260730.tar.gz`
- Fluree HTTP API used for data access at `http://localhost:8090/fdb/events/log/query`

### Research needed before upgrading

1. What is current Fluree version? (Fluree 3.x was released ~2023 — completely rewritten, different API)
2. Is there a migration path from Fluree 1.0.0-beta17 ledger data to current?
3. Does Fluree 3.x have the same HTTP query API? (Likely not — 3.x uses SPARQL/JSON-LD)
4. Is `com.fluree/db` the right client library for current Fluree? (May be `com.fluree/raft` or different)

### Strategy options

**Option A: Stick with Fluree 1.x, upgrade to stable 1.0.x**
- Find if there's a stable 1.0.x release after rc33
- Lower risk, keeps existing data format

**Option B: Export all events → re-import into Fluree 3.x**
- Export: already done (`~/Documents/athens-fluree-backup-20260730.tar.gz`, EDN format)
- Need to transform EDN events to Fluree 3.x transact format
- The Athens event schema (`event/id`, `event/data`, `event/type`) maps to Fluree 3.x ledger entries

**Option C: Replace Fluree with a simpler persistence layer**
- The Athens events could be stored in SQLite or PostgreSQL
- Simpler ops story for self-hosters
- Requires rewriting `athens.self-hosted.components.fluree` and `save-load`

### Data migration checklist (when upgrading)

1. Backup: `~/Documents/athens-fluree-backup-20260730.tar.gz` (done)
2. EDN export: `/opt/athens/athens-data/backups/athens-events-backup.edn` (2991 events, done)
3. Test with empty Fluree first; confirm Athens startup works
4. Test data import from EDN backup
5. Verify all pages accessible in UI after import

---

## Phase 4: Test harness

### Backend tests

Existing: `npm run server:test` runs `cognitect.test-runner` excluding `[:fluree]` tag.

Add:
- Unit tests for config parsing (`athens.self-hosted.components.config`)
- Integration tests for the WebSocket protocol (`:presence/hello` → `:datascript/db-dump` flow)
- Migration tests: load known EDN events, verify DataScript state matches expected

### Frontend tests

Existing: Playwright e2e tests at `test/e2e/`.

Add:
- `npm run client:test` (karma-test build) — add unit tests for event handlers and subscriptions
- Visual regression tests for each Chakra component migration

### CI

Athens has no active CI (abandoned project). Add GitHub Actions:
- On PR: `npm run lint` + `npm run server:test`
- On main: build Docker image

---

## Phase 5: Helm chart

None exists. Create at `helm/athens/`.

Minimal chart:
- `templates/deployment.yaml` — athens backend
- `templates/deployment-fluree.yaml` — fluree ledger
- `templates/service.yaml`
- `templates/ingress.yaml`
- `values.yaml` — `existingSecret` for password, `existingClaim` for fluree data

Reference: `/home/daniel/code/portainer-templates/k3s/media/nzbget` as baseline custom chart.

---

## Commit strategy

Each phase gets its own branch and PR. Never commit broken state to main. Branches:
- `feat/self-hosting-autoconnect` (Phase 0.1–0.3)
- `chore/upgrade-logback` (Phase 1.1)
- `chore/upgrade-nrepl` (Phase 1.2)
- `chore/upgrade-tick` (Phase 1.3)
- `chore/upgrade-datascript` (Phase 1.4)
- `feat/react-18` (Phase 2.1)
- `feat/chakra-v2` (Phase 2.2)
- `feat/codemirror-6` (Phase 2.3)
- `feat/fluree-upgrade` (Phase 3)
- `feat/helm-chart` (Phase 5)

---

## Session resume instructions

1. Start Claude Code from `~/code/athens` (project-scoped MCPs only activate from this directory)
2. Run `/athens-clojure` to load the skill
3. Read this file to orient to the current phase
4. Pick the next uncompleted phase and start from the top of that section
