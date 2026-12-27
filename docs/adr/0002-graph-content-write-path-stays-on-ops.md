# Graph content has one write path: `/api/v1/ops`, no parallel REST resource model

**Changed by [ADR-0011](0011-the-api-is-for-any-client.md):** there is still one write path,
but the API has public names for its operations.

Athens's browser editor already writes graph content (pages, blocks,
comments, tasks, reactions) as atomic/composite operations over WebSocket —
`op/type`/`op/args`, validated against `common-events.graph.schema/atomic-op`.
When the external API needed a write path, the original implementation
(`ec2b4601`) reused this vocabulary directly at `POST /api/v1/ops` rather
than designing a second, resource-shaped REST model (`POST /pages`,
`PATCH /blocks/:uid`, etc.) for the same content.

Revisited during the API-unification design session and reaffirmed: the
browser itself doesn't have a "nicer" way to create a block than
constructing an op — full parity with what the existing client does is
already achieved for graph-content writes. A second, independently-designed
resource model for the same writes would reintroduce exactly the
WS-vs-REST drift risk the original choice avoided, for no capability gain.
`GET` reads (`/pages`, `/blocks/:uid`, `/comments`, `/tasks`) remain
resource-shaped convenience views — this decision is about writes only.

See [ADR-0001](./0001-transit-wire-format-for-api-v1.md) for the related
decision on how this vocabulary is encoded on the wire.
