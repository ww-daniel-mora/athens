# Transit as the `/api/v1` wire format

**Superseded by [ADR-0011](0011-the-api-is-for-any-client.md):** the API is plain JSON.

`POST /api/v1/ops` accepts the same internal atomic-op vocabulary the
WebSocket protocol speaks, keyed by namespaced Clojure keywords
(`:op/type`, `:page/new`, `:op/args`, etc.). Reusing this schema unmodified
— rather than a separately-designed REST resource model — is what
guarantees WS and REST writes can never drift from each other. The original
implementation exposed this only as EDN (`Content-Type: application/edn`),
which requires any non-Clojure client to implement an EDN encoder just to
submit a write — confirmed live: a JSON body's `"page/new"` decodes as a
plain string and fails schema validation, since JSON has no keyword type.

We chose **Transit** over both EDN-only (status quo) and a hand-written
JSON decode schema (drop keywords, map plain JSON keys/values onto the
internal representation). Transit round-trips the same keyword-typed data
EDN does — so the zero-translation, no-drift property is preserved — while
being wire-compatible with JSON/MessagePack and having official client
libraries in JavaScript, Java, Python, Ruby, and others: genuinely
language-agnostic, not Clojure-only. It's also already proven in this
codebase — `src/cljs/athens/util.cljs` already uses `cognitect.transit` for
the browser's localStorage persistence.

The server supports both Transit and plain JSON, negotiated the standard
way (`Accept`/`Content-Type`) — the same mechanism `muuntaja` already uses
for JSON/EDN today. Transit is the real format real clients use, starting
with Athens's own browser client; plain JSON stays available as an
always-readable fallback for generic tooling (`curl`, a browser devtools
network tab, Postman) that expects ordinary JSON, at the cost of losing
keyword/set fidelity on that path — the same tradeoff EDN-vs-JSON always
had. Supporting both was the point of choosing Transit over EDN-only in the
first place, not an afterthought.

## Considered options

- **EDN only (status quo)** — zero-translation, no drift risk, but locks
  every client to Clojure or a hand-rolled EDN encoder.
- **Raw JSON with a hand-written decode schema** — language-agnostic, but
  reintroduces a translation/mapping layer between wire format and internal
  representation, and risks exactly the "second, independently-designed
  resource model that could drift" the original EDN choice existed to
  avoid.
- **Transit (chosen)** — language-agnostic *and* zero-translation.
