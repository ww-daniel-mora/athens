# `/api/v1` routes use HTTP verbs by operation shape, and one location per resource

An audit of all 29 routes under `/api/v1` found every non-GET route was
POST — including two single-field updates (`POST
/api/v1/admin/users/:uid/role`, `POST /api/v1/users/profile`) and three
"deactivate this resource" operations (`POST
/api/v1/admin/users/:uid/revoke`, `POST /api/v1/admin/invites/:uid/revoke`,
`POST /api/v1/tokens/:uid/revoke`) modeled as actions rather than the verbs
HTTP already has for them. The cause each time was the same: a new route
copied whatever verb a nearby existing route happened to use, rather than
being reasoned from the shape of the operation itself. Separately, two
resources had more than one URL for the same operation — invite creation
had three (`/admin/invite`, `/admin/invites/link`, `/admin/invites/email`),
and account mutation was split three ways (`/users/profile`,
`/admin/users/:uid/role`, `/admin/users/:uid/revoke`) for what is
structurally one resource.

Decided: pick the verb from what the operation actually does, not from a
neighboring route.

- **GET** — read, no side effects.
- **POST** — create, or a genuine action/RPC call with no clean
  single-resource mapping (login, an event-sourced graph operation,
  resending an invitation).
- **PUT** — full-resource replacement. Not used anywhere yet in this API;
  no current operation has this shape.
- **PATCH** — partial update of an existing resource's fields.
- **DELETE** — remove/deactivate a resource. Soft-deletion (a `revoked`
  status row surviving for audit history) is still DELETE — the verb
  describes the resource becoming unavailable at that location, not
  literal row removal.

And: each resource lives at **one** canonical location. Where a
resource previously had multiple entry points for the same operation
(invite creation's three routes; account mutation's three), they
collapse to one. `GET /api/v1/users` (the public uid/display-name-only
directory) and `GET /api/v1/admin/users` (the admin's full account view,
plus pending/past invitations) are a deliberate exception: they're not
the same resource at two locations, they're two different response
shapes for two different audiences — collapsing them into one endpoint
with a role-conditional body would trade a genuine duplication problem
for an unpredictable-response-shape problem, which is worse.

Two routes remain POST action-suffixes despite naming a specific
resource in their path, by design, not oversight:

- **`POST /api/v1/ops`** — the event-sourced graph write path speaks the
  same op vocabulary as the WebSocket protocol (see
  [ADR-0002](./0002-graph-content-write-path-stays-on-ops.md)); it isn't
  a CRUD resource and was never a candidate for REST verbs.
- **`POST /api/v1/admin/invites/:uid/resend`** — revokes the existing
  invite and creates a new one atomically, a compound two-resource
  operation with no single REST verb that captures it correctly.

Landing this changes seven existing route shapes with no deprecation
shim or dual-routing period. Athens is pre-1.0 (`2.1.0-beta.5`),
self-hosted with no known external integrations depending on the old
shapes, and `/api/v1` itself is recent enough (see
[ADR-0003](./0003-unified-api-v1-root-with-dual-authentication.md)) that
a clean break costs less than carrying the wrong shape forward. Unifying
account mutation onto `PATCH /api/v1/users/:uid` also introduces one
piece of real new logic, not just a rename: that route accepts an
arbitrary `:uid` path parameter, so the handler must check the caller is
either updating their own account or is an admin before allowing a
display-name change (role changes stay admin-only, as before) — the old
`POST /api/v1/users/profile` never took a `:uid` param and so never
needed this check.
