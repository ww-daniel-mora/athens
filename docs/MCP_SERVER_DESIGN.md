# MCP server design (scoping only — not implemented this pass)

> Written 2026-07-31. This is a design document for an "eventual" piece of
> work, not an implementation — the user explicitly asked for this to be
> scoped, not built. Nothing here has been coded.
>
> Updated 2026-08-07: retargeted at `/api/v1` (see
> [`docs/API.md`](./API.md)) — the legacy `/api/path/*` this doc originally
> pointed at has been removed. `/api/path/*` predated the self-hosted pivot
> entirely (feature-flagged off since 2022) and was never Electron-related;
> `/api/v1` is its replacement: always-on, Bearer-token authenticated, one
> shared op vocabulary with the WebSocket protocol instead of a bespoke
> path-addressing scheme. The shape of the recommendation below is
> unchanged, only the concrete routes are.

## Goal

Let an AI client (Claude Desktop/Code, or any other MCP client) explore an
Athens graph and help a user gain insights from it — read pages/blocks,
follow backlinks, search, and make edits — through the Model Context
Protocol, without embedding MCP-protocol code in the production backend.

## Confirmed: Athens already has almost everything an MCP server needs

Direct reading of `common_db.cljc`, `web/api_v1.clj`, and
`common_events/graph/{atomic,ops}.cljc` (not just a summary) confirms this
requires very little new backend code:

- **A rich read layer already exists** in `common_db.cljc`: get page/block by
  title or uid, children, properties, ancestors, **backlinks**
  (`get-linked-refs-by-page-title` — DataScript's automatic `:block/_refs`
  reverse-ref navigation, no extra index needed), an all-pages listing, and
  an "internal representation" export format already designed for
  portability (used by both import/export and the HTTP API).
- **An always-on HTTP API already wraps that read layer**: `GET
  /api/v1/pages`, `GET /api/v1/pages/{title}`, and `GET /api/v1/blocks/{uid}`
  return `common-db/get-internal-representation` directly — no feature flag,
  no path-addressing scheme to translate, just title/uid addressing. This is
  already the exact shape an MCP "read" tool would want.
- **`POST /api/v1/ops` already exists too**: accepts the same named op
  vocabulary the WebSocket protocol speaks (`:page/new`, `:page/rename`,
  `:block/new`, `:block/save`, `:block/move`, `:block/remove`, etc. —
  `graph/atomic.cljc`), validates via the shared malli schema, transacts,
  persists, and broadcasts to connected clients. A write-capable MCP tool
  needs **zero new mutation code** — it constructs an op in the existing
  vocabulary and `POST`s it.
- **Auth is already wired in**: Bearer-token (Personal Access Tokens, created
  from the logged-in web UI, re-verified live on every request — see
  `docs/API.md`). Directly reusable by an MCP adapter as any other API
  client, and no more privileged than one — a token's role (`:member`/
  `:admin`) gates exactly the same op types it would for any caller.
- **Backlinks has the query, not yet the route**: `get-linked-refs-by-page-title`
  exists and is reused elsewhere, but `/api/v1` doesn't expose it yet — a
  `get_backlinks` MCP tool needs one small new route
  (`GET /api/v1/pages/{title}/backlinks`), no new query logic.
- **The one real, confirmed gap**: no full-text/fuzzy search function exists
  server-side. Search today is entirely client-side JS (fuzzy search over
  data already loaded in the browser). A `search_graph` MCP tool is the one
  piece of genuinely new backend code this needs — not a re-architecture,
  just one new query function (scan `get-all-pages` + block strings, or a
  proper DataScript full-text query) plus one new `GET /api/v1/search`
  route.

This surface is unaffected by this session's separate Electron-removal work
— `/api/v1` is a backend-only concern, orthogonal to which frontend build
exists.

## Research: how MCP servers commonly integrate with a remote/self-hosted service

MCP clients (Claude Desktop/Code) typically spawn an MCP server as a
**local stdio process**, which itself makes its own outbound network calls to
whatever remote/self-hosted service it's adapting. This is the dominant
pattern across the existing ecosystem for tools that wrap a remote API
(Obsidian, Roam, Logseq MCP servers all follow this shape — the MCP server
talks to the target's own HTTP API over the network while speaking stdio to
the AI client).

Two real Clojure MCP SDKs exist for building this kind of adapter:
[unravel-team/mcp-clojure-sdk](https://github.com/unravel-team/mcp-clojure-sdk)
(stdio transport, built on `jsonrpc4clj`, working example servers) and
[hugoduncan/mcp-clj](https://github.com/hugoduncan/mcp-clj). An alternative
shape exists too — [Latacora's "Writing MCP Servers in Clojure with Ring and
Malli"](https://www.latacora.com/blog/2025/11/10/mcp-sdk/) shows exposing MCP
directly as an HTTP endpoint with Malli-schema tool definitions
(`{:name "add" :input-schema [:map [:a int?]] :handler fn}`), which would be
closer to embedding MCP *inside* the existing backend as an always-on
service rather than a client-spawned adapter.

## Recommendation

**A separate, locally-spawned Clojure process using
[unravel-team/mcp-clojure-sdk](https://github.com/unravel-team/mcp-clojure-sdk)
(stdio transport), acting as a thin HTTP client against Athens' own
`/api/v1` (+ a new `GET /api/v1/search` and `GET /api/v1/pages/{title}/backlinks`)
— not an in-JVM component, and not a from-scratch protocol implementation.**

Why this over embedding MCP directly in the backend:

- Matches the dominant, proven pattern in the existing MCP ecosystem for
  adapting a remote/self-hosted service — not something specific to Athens.
- Keeps the AI-integration surface **decoupled from, and no more privileged
  than, any other API client** — it authenticates with the same Personal
  Access Token any other API consumer would use, hits the same routes, and
  can't reach anything a normal token holder couldn't (same role gate).
- Reuses the OpenAPI-documented `/api/v1` surface (`docs/API.md`) Athens
  already publishes for exactly this kind of external read/write access,
  instead of inventing a parallel one — an MCP SDK with OpenAPI-to-tool
  codegen could even generate most of the adapter directly from
  `GET /api/v1/openapi.json`.
- Avoids adding MCP-protocol dependencies to the production backend at all —
  the backend doesn't need to know MCP exists.
- Staying in Clojure (rather than a Python/TypeScript MCP SDK) matches the
  rest of the stack and this project's own dev tooling conventions (e.g.
  `clojure-mcp`, already used in this repo's own dev workflow).

## Proposed tool set

| Tool | New backend work? |
|---|---|
| `search_graph` | Yes — the one real gap, needs `GET /api/v1/search` |
| `get_page` | No — `GET /api/v1/pages/{title}` |
| `get_block` (with children) | No — `GET /api/v1/blocks/{uid}` |
| `get_backlinks` | Minor — needs a new route, no new query logic (`get-linked-refs-by-page-title` already exists) |
| `list_pages` | No — `GET /api/v1/pages` |
| `create_page` | No — `POST /api/v1/ops`, `:page/new` |
| `add_block` | No — `POST /api/v1/ops`, `:block/new` |
| `update_block` | No — `POST /api/v1/ops`, `:block/save` |
| `move_block` | No — `POST /api/v1/ops`, `:block/move` |

Seven of nine tools map directly onto the existing `/api/v1` surface with no
new backend logic — the adapter just needs to translate MCP tool calls into
the existing op vocabulary / internal-representation JSON shape.

## Security note (for whenever this is built)

`/api/v1` is always-on and Bearer-token authenticated (unlike the old
feature-flagged, Basic-Auth `/api/path/*` this doc originally described) —
minting a Personal Access Token for a self-hosted instance that's also
reachable from the public internet needs the same operator awareness as
exposing any other credentialed API, worth a line in the eventual setup
docs, not a blocker to building this. Prefer a `:member`-role token over
`:admin` for the MCP adapter unless account-management tools are actually
wanted — the role gate (`web/datascript.clj`) means a `:member` token
can't be used to invite/promote/revoke accounts even if the adapter or an
LLM tries to construct that op.

## Deliverable this pass

This document only. Not implemented — explicitly deferred per the user's own
framing of this as "eventual" work.
