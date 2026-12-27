# Error responses adopt RFC 9457 Problem Details

**Changed by [ADR-0011](0011-the-api-is-for-any-client.md):** operations answer with problems
too, and all is JSON.

Today's `/api/v1`-reachable routes return inconsistent, ad hoc error
shapes — every route outside `/ops` returns `{:error "some human string"}`
with no machine-readable code, so a client can't reliably branch on error
category without string-matching English prose. `POST /api/v1/ops` alone
uses a different, already-adequate shape (`{:event/status :rejected
:reject/reason ... :reject/data ...}`) shared with the WebSocket protocol —
see [ADR-0002](./0002-graph-content-write-path-stays-on-ops.md); that shape
is unchanged by this decision.

Considered a lighter, Stripe-inspired shape (`{:status :error :code
:some/keyword :message "..."}` — a keyword `code` instead of a URI,
matching this codebase's existing idiom of keywords as discriminators) as
a smaller alternative. Decided against it: adopting the actual standard —
[RFC 9457, Problem Details for HTTP APIs](https://www.rfc-editor.org/rfc/rfc9457.html)
(obsoletes RFC 7807) — buys real interoperability with generic
RFC-9457-aware HTTP tooling for a comparable implementation cost, rather
than inventing another bespoke shape.

Every non-`/ops` error response gets the real Problem Details fields:
`type` (a stable, URI-shaped identifier for the error category), `title`
(short human summary of the category), `status` (repeats the HTTP status
code), `detail` (human explanation of this specific occurrence), and
`instance` where a per-occurrence reference is useful. Served with the same
Transit/JSON dual-format negotiation as every other response (see
[ADR-0001](./0001-transit-wire-format-for-api-v1.md)), not restricted to
literal `application/problem+json`.

`type` URIs are **identifiers only, not dereferenced** — no
`GET /api/v1/errors/{type}` documentation page exists or is planned yet.
The RFC itself makes this optional ("SHOULD, when dereferenced, provide
human-readable documentation"; undefined defaults to `about:blank`), so
this is genuine RFC-9457 compliance, not a partial/lesser version of it.
Revisit if a real client need for that documentation ever surfaces.
