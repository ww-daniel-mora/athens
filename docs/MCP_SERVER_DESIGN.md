# MCP server design (scoping only — not implemented this pass)

> Written 2026-07-31. This is a design document for an "eventual" piece of
> work, not an implementation — the user explicitly asked for this to be
> scoped, not built. Nothing here has been coded.

## Goal

Let an AI client (Claude Desktop/Code, or any other MCP client) explore an
Athens graph and help a user gain insights from it — read pages/blocks,
follow backlinks, search, and make edits — through the Model Context
Protocol, without embedding MCP-protocol code in the production backend.

## Confirmed: Athens already has almost everything an MCP server needs

Direct reading of `common_db.cljc`, `web/api.clj`, and
`common_events/graph/{atomic,ops}.cljc` (not just a summary) confirms this
requires very little new backend code:

- **A rich read layer already exists** in `common_db.cljc`: get page/block by
  title or uid, children, properties, ancestors, **backlinks**
  (`get-linked-refs-by-page-title` — DataScript's automatic `:block/_refs`
  reverse-ref navigation, no extra index needed), an all-pages listing, and
  an "internal representation" export format already designed for
  portability (used by both import/export and the existing HTTP API).
- **A currently-disabled HTTP API already wraps that read layer**:
  `web/api.clj`'s `POST /api/path/read` (feature-flag `:feature-flags {:api
  true}`, off by default — `config.default.edn` has no such key) takes a
  **path-addressing scheme** — a vector of selectors like `[{:page/title
  "x"} {:block/key "prop"}]` that resolve through children/properties — and
  returns `common-db/get-internal-representation`. This is already the exact
  shape an MCP "read" tool would want, designed by Athens' own authors, not
  something to invent.
- **`POST /api/path/write` already exists too**: resolves-or-auto-creates the
  path, converts data into the existing named op vocabulary (`:page/new`,
  `:page/rename`, `:block/new`, `:block/save`, `:block/move`,
  `:block/remove`, etc. — `graph/atomic.cljc`), validates via the malli event
  schema, transacts, persists, and broadcasts to connected clients. A
  write-capable MCP tool needs **zero new mutation code** — it constructs
  `:data` in the existing internal-representation format and `POST`s it.
- **Auth is already wired in**: HTTP Basic Auth (`ring-basic-authentication`),
  username always required, password checked against `config :password` if
  set. Directly reusable by an MCP adapter as any other API client.
- **The one real, confirmed gap**: no full-text/fuzzy search function exists
  server-side. Search today is entirely client-side JS (fuzzy search over
  data already loaded in the browser). A `search_graph` MCP tool is the one
  piece of genuinely new backend code this needs — not a re-architecture,
  just one new query function (scan `get-all-pages` + block strings, or a
  proper DataScript full-text query) plus one new `/api/path/search`-style
  route.

This surface is unaffected by this session's separate Electron-removal work
— `/api/path/*` is a backend-only concern, orthogonal to which frontend
build exists.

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
`/api/path/read` + `/api/path/write` (+ a new `/api/path/search`) — not an
in-JVM component, and not a from-scratch protocol implementation.**

Why this over embedding MCP directly in the backend:

- Matches the dominant, proven pattern in the existing MCP ecosystem for
  adapting a remote/self-hosted service — not something specific to Athens.
- Keeps the AI-integration surface **decoupled from, and no more privileged
  than, any other API client** — it authenticates the same way, hits the
  same routes, and can't reach anything a normal API consumer couldn't.
- Reuses a path-addressing model Athens' own authors already designed for
  exactly this kind of external read/write access, instead of inventing a
  parallel one.
- Avoids adding MCP-protocol dependencies to the production backend at all —
  the backend doesn't need to know MCP exists.
- Staying in Clojure (rather than a Python/TypeScript MCP SDK) matches the
  rest of the stack and this project's own dev tooling conventions (e.g.
  `clojure-mcp`, already used in this repo's own dev workflow).

## Proposed tool set

| Tool | New backend work? |
|---|---|
| `search_graph` | Yes — the one real gap, needs `/api/path/search` |
| `get_page` | No — `/api/path/read` |
| `get_block` (with children) | No — `/api/path/read` |
| `get_backlinks` | No — `/api/path/read`, `get-linked-refs-by-page-title` |
| `list_pages` | No — `/api/path/read`, `get-all-pages` |
| `create_page` | No — `/api/path/write`, `:page/new` |
| `add_block` | No — `/api/path/write`, `:block/new` |
| `update_block` | No — `/api/path/write`, `:block/save` |
| `move_block` | No — `/api/path/write`, `:block/move` |

Eight of nine tools map directly onto the existing `/api/path/*` surface with
no new backend logic — the adapter just needs to translate MCP tool calls
into the existing path-addressing/internal-representation JSON/EDN shape.

## Security note (for whenever this is built)

Turning on `:feature-flags {:api true}` + Basic Auth for a self-hosted
instance that's also reachable from the public internet needs the same
operator awareness as exposing any other credentialed API — worth a line in
the eventual setup docs, not a blocker to building this.

## Deliverable this pass

This document only. Not implemented — explicitly deferred per the user's own
framing of this as "eventual" work.
