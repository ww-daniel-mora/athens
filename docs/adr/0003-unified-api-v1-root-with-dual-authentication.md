# `/api/v1` becomes the one API root; every route accepts session or PAT auth with identical guarantees

Today the browser reaches its own capabilities through session-cookie-authenticated
routes scattered across separate top-level paths — `/auth`, `/api/admin`,
`/api/users`, `/api/tokens`, `/api/assets` — while `/api/v1` exists
separately as a PAT-Bearer-only external surface covering graph content
only. Non-browser clients therefore cannot do most of what the browser can
do (manage tokens, administer accounts, read the directory, upload assets),
and the split roots are confusing to navigate even for one client type.

Decided: the browser is the only real client today, and the goal is not a
narrow external API bolted alongside it, but one surface both use. Every
capability the browser has today becomes reachable under `/api/v1`, with
the old scattered paths retired (see [ADR-0002](./0002-graph-content-write-path-stays-on-ops.md)
for why graph content's own write path doesn't change shape). Every
endpoint resolves an identical actor/authorization result whether the
credential is a live session cookie or a PAT Bearer token — there is no
capability or permission gap between the two forms, and no route that
only one credential type can reach except where a form is structurally
impossible (e.g. login itself, which precedes having any credential).

Non-graph domains (accounts, invitations, tokens, admin actions, the user
directory, assets) get real per-resource endpoints designed fresh — unlike
graph content, there is no existing shared wire protocol to reuse for them,
so this is genuine new design, calling directly into SecureStore's existing
domain functions rather than duplicating their authorization logic. Every
one of these endpoints gets a real, specific Malli response schema at
design time — not the existing graph-read endpoints' `[:map-of :keyword
:any]` placeholder. Deferring typing to "later polish" was considered and
rejected: cheap to type correctly while each endpoint is being hand-written
fresh anyway, expensive to retrofit once real clients depend on an
undocumented shape.

CSRF protection (`CSRF_PROTECTION_PLAN.md`) lands first, as separate,
earlier work, with its cookie-vs-Bearer exemption logic already reflecting
this decision (session-cookie routes require the safe header; Bearer/PAT
routes don't, since they carry no ambient-attachment risk) — not the
plan's original literal "no exclusions" text, which predates PATs and was
reasoned against the since-removed Basic-Auth endpoint.
