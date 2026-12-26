# External API (`/api/v1`)

Athens exposes a small, versioned HTTP API for anyone self-hosting an
instance who wants to script it, integrate it with other tools, or build
against it directly.

**One write vocabulary, two transports.** The browser's live editor talks
to the same backend over a WebSocket (`:op/atomic`), unchanged. `/api/v1`
doesn't reimplement that as a separate REST resource model that could
drift from it — `POST /api/v1/ops` accepts the exact same atomic/composite
operation JSON the WebSocket protocol speaks, validated against the same
shared schema (`athens.common-events.graph.schema/atomic-op`). There is
one write implementation, reachable over two transports, not two.

## Authentication

Every `/api/v1` route except the documentation itself (see below) requires
a Bearer token:

```
Authorization: Bearer athens_pat_...
```

Create one from the logged-in web UI (Settings → API Tokens). Tokens are
shown once at creation time — only a salted hash is ever stored server-side.
Revoking a token takes effect immediately (every request re-verifies live,
nothing is cached).

## Reference

The full, generated API reference — every route, its request/response
shapes, and an interactive way to try it — is served by the running
instance itself, not duplicated here where it would drift out of date:

- **`GET /api/v1/openapi.json`** — the OpenAPI 3.1 spec, generated from the
  route table on every request. Point any OpenAPI-compatible tool
  (Postman, codegen, an LLM agent) at this.
- **`GET /api/v1/docs`** — Swagger UI, browsable documentation reading the
  spec above.

Both are unauthenticated (they describe the API's shape, not any account's
data) — see `AUTH_SURFACE.edn` for the explicit sign-off.

## Quick example

Use `Content-Type: application/edn`, not JSON, when calling `POST /api/v1/ops`.
The op vocabulary is discriminated by real Clojure keywords (`:op/type
:page/new`) — JSON has no keyword type, so a quoted string like `"page/new"`
decodes as a plain string and fails schema validation (`invalid dispatch
value`), confirmed live against a real deployment. EDN round-trips keywords
natively, matching the wire format the WebSocket protocol itself already
uses under the hood.

```sh
# Submit a write - the same op vocabulary the editor itself uses.
curl -X POST http://localhost:3010/api/v1/ops \
  -H "Authorization: Bearer $ATHENS_TOKEN" \
  -H "Content-Type: application/edn" \
  -d '{:op/type :page/new :op/atomic? true :op/args {:page/title "From the API"}}'

# Read it back (Accept: application/edn is optional here - GET responses
# read fine as JSON too, since the response bodies below are plain
# maps/strings/numbers with no keyword-typed values to lose in translation).
curl http://localhost:3010/api/v1/pages/From%20the%20API \
  -H "Authorization: Bearer $ATHENS_TOKEN"
```

## What's covered

- `POST /api/v1/ops` — submit any atomic or composite graph operation.
  Some operation types (account management: invite/role/revoke) require an
  admin-role token — see `web/datascript.clj`'s role gate.
  A 503 means that Fluree gave no answer. The change may be saved all the same, so
  look before you send it again.
- `GET /api/v1/pages`, `GET /api/v1/pages/{title}`, `GET /api/v1/blocks/{uid}`
  — read pages and blocks.
- `GET /api/v1/pages/{title}/history`, `GET /api/v1/pages/{title}/history/{seq}`
  — the changes to a page, newest first, and the page as it was after any of them.
  Ask for older changes with `?before=` and the `version/seq` of the last one you
  have.
- `GET /api/v1/comments`, `GET /api/v1/types/{name}/blocks`,
  `GET /api/v1/blocks/{uid}/reactions` — comments, blocks of a
  user-defined type (e.g. `/api/v1/types/Task/blocks`, see
  [ADR-0008](adr/0008-user-defined-types-and-one-query-block.md)), and
  reactions aren't separate domains at the data-model level (they're
  blocks with specific property shapes), but get typed read endpoints
  since no bulk "find all blocks with property X" query existed before
  this API did. `GET /api/v1/tasks` was removed when Task became an
  ordinary type.

## What's not (yet)

- **Search.** No server-side search exists in the codebase today (the
  client's search reads its own local in-memory index). A real
  `GET /api/v1/search` needs that built first.
- **A change feed.** `changes-since`/cursor-based sync over the event
  log is a real, separate design problem, not yet started.
- **Moving the browser's own writes onto this API.** The editor's
  live-typing writes stay on the WebSocket for latency/UX reasons — a
  genuine single-transport unification is a larger, separate, deliberately
  deferred piece of work.
