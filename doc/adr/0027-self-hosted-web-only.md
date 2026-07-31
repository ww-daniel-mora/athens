# 27. Self-hosted web only

Date: 2026-07-31

Supersedes [22. Multi-platform Client](./0022-multi-platform-client.md).


## Status

Accepted


## Context

ADR 22 committed to a dual-platform client (Electron desktop app + web) built
from one compilation unit, using Shadow-CLJS reader conditionals gated on a
compile-time `electron?` flag, with `athens.electron.utils` as the seam
containing Electron-specific `js/require`s.

Since then, Athens' architecture direction shifted to self-hosting first-class
(see `MODERNIZATION_PLAN.md` Goal 1: "single `docker compose up`, no
connection wizard, no workspace selector"). A self-hosted deployment is
inherently single-graph: the client is served by, and always talks to, its
own backend at the same origin (`MODERNIZATION_PLAN.md` Phase 0.2's
`wrap-resource` approach). The dual-platform architecture's core reason to
exist — supporting Electron's local, multi-graph, filesystem-backed model
alongside the web client — no longer matches that direction:

- The "workspace picker"/"add workspace" UI and the underlying multi-db
  local-storage list it managed only ever made sense for switching between
  several locally-stored Electron graphs. A self-hosted web session has
  exactly one graph: its own backend.
- The connection wizard (`db_modal`/`db_menu`) existed to let a user pick
  *which* graph to open. Self-hosted has nothing to pick.
- Electron's local-filesystem database type, its in-memory scratch-graph
  fallback, and its window-chrome (traffic lights, minimize/maximize/close,
  native menu) have no self-hosted equivalent and were dead weight once the
  workspace concept was removed.
- The reader-conditional seam itself (`:electron`/`:cljs` branches scattered
  across ~10 shared files) was exactly the kind of complecting ADR 22's own
  "Context" section flagged as a developer-mistake risk — worth removing
  once there was only one platform left to serve.


## Decision

Drop the Electron desktop build entirely. Athens ships as a self-hosted web
client only, going forward:

- The `:renderer`/`:main` Shadow-CLJS build targets, `athens.electron.*`
  namespaces, the Electron main-process entrypoint, and electron-builder
  packaging config are removed outright, not conditionally compiled out.
- The re-frame `:boot` event (moved to `athens.boot`) no longer branches on
  platform or reads a persisted multi-workspace list. Every boot
  unconditionally connects to the backend serving the page's own origin,
  unless a `?graph=...` URL param overrides it — the one piece of the old
  multi-graph machinery that's still genuinely useful for a self-hosted
  deployment (sharing a link to a specific remote graph).
- `athens.web-utils` replaces `athens.electron.utils` as the (much smaller)
  seam for what's left: resolving HTTP/WS URLs and describing a self-hosted
  db. There is no longer a platform flag to branch on.


## Consequences

- No more desktop app distribution (no `.dmg`/`.AppImage`/auto-updater). Users
  run Athens via `docker compose up` (or the standalone jar/uberjar) and use
  it in a browser.
- The workspace switcher, connection wizard, and local-filesystem/in-memory
  db types are gone from the UI entirely — not hidden, removed. Anyone
  relying on Electron's local multi-graph model needs a different tool.
- Image paste-to-disk (`athens.electron.images`) is removed without a
  replacement. It already only wrote to a local Electron-managed filesystem
  path via Node's `fs`/`path` and had a standing `TODO: this functionality
  needs to create an event instead and upload the file to work with RTC`
  comment from its original authors — it was never actually functional for
  any server-backed or multi-client session, self-hosted included, so this
  is not a regression for the deployment model this ADR commits to.
- The backend's `:in-memory?` dev/test convenience (skip Fluree, throwaway
  DataScript) is kept — unrelated to the platform question, still useful for
  fast isolated test instances — but is now gated behind an explicit
  `ATHENS_DEBUG=true` env var so it can't be silently enabled via `CONFIG_EDN`
  alone in a real deployment (see the `Configuration` component).
