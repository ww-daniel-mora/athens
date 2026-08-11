# Unified REST API for browser and alternate clients

**Status:** Deferred. This is a separate project from the settings UI redesign.

## Goal

Athens keeps two transports because they serve different purposes:

- WebSocket remains the low-latency transport for collaborative graph edits,
  accepted-event delivery, synchronization, and presence.
- HTTP becomes one versioned REST surface, `/api/v1`, shared by the Athens
  browser and alternate clients.

The REST surface accepts two forms of authentication: the browser's live
session cookie and Personal Access Token (PAT) bearer authentication. Both
resolve to the same account/actor representation and enter the same domain
authorization and operation code. The transport or authentication mechanism
must not change what an account is allowed to do.

The current implementation only partially achieved this goal. It shares the
graph operation vocabulary and deepest write path, but leaves browser HTTP
across `/auth`, `/api/admin`, `/api/users`, `/api/tokens`, and `/api/assets`,
while treating `/api/v1` as external-only. This plan replaces that fragmented
shape directly; no compatibility aliases are required because Athens has not
had a production consumer of these routes.

## Architecture and contracts

### Transport boundary

```text
Athens browser graph edits ── WebSocket ─┐
                                        ├─ shared graph command service
Alternate graph clients ── /api/v1/ops ─┘

Athens browser HTTP ── session + CSRF ─┐
                                       ├─ /api/v1 resources ─ domain services
Alternate HTTP client ── PAT bearer ───┘
```

- Do not move live browser graph editing from WebSocket to HTTP. WebSocket
  continues to provide collaboration and broadcast behavior without recreating
  those semantics manually over REST.
- Extract one graph-command application service for validation, role and
  ownership authorization, asset-reference validation, identity stamping,
  execution, accepted-event broadcasting, and result construction. Both
  `:op/atomic` and `POST /api/v1/ops` call it; neither adapter duplicates those
  responsibilities.
- Account, invitation, profile, token, avatar, asset, and instance-setting
  handlers call their existing transactional domain operations. Route handlers
  contain transport translation only and never receive HugSQL functions or
  manipulate SQLite directly.

### Authentication and CSRF

Use one authenticated REST middleware that resolves an actor from either
credential form:

1. If an `Authorization` header is present, it must be a valid PAT bearer
   token. An invalid bearer token returns 401 and must never fall back to a
   session cookie.
2. Otherwise, resolve the active account from the session cookie.
3. Both paths produce the same actor map, including UID, live role, status, and
   an internal `auth-source` marker used only by middleware.
4. Re-check the token/account or session/account on every request so revocation
   is immediate.

Every authenticated REST capability accepts either credential form, including
graph reads/writes, directory/profile/avatar operations, asset upload/read,
token lifecycle, and administrator account/invitation/feature/status routes.
Ownership and admin-role rules remain identical for both forms.

For unsafe methods, require the CSRF safe header when authority came from a
session cookie. PAT requests are exempt because the browser does not attach an
`Authorization` bearer token ambiently. If a bearer header is supplied but
invalid, reject it rather than using a valid ambient session. Browser
pre-authentication writes such as login, bootstrap, and invitation completion
also require the safe header. Add the header once in the frontend's shared HTTP
effect rather than at individual call sites.

Retain explicit auth classification in `AUTH_SURFACE.edn` and its drift tests.
Every unauthenticated route still requires recorded sign-off.

### REST namespace

Move browser-consumed HTTP resources under `/api/v1` and delete their old
parallel routes in the same phase:

- authentication/session/bootstrap/password-invite completion;
- account directory and own profile;
- avatar upload, recrop, removal, and serving;
- personal access-token lifecycle;
- asset upload and serving;
- administrator accounts, invitations, instance features, and instance status;
- existing graph operations and graph read resources.

OIDC launch, callback, invite, and completion URLs remain outside `/api/v1`
where the OAuth middleware/protocol requires stable browser redirect paths.
The static application shell, health check, and dedicated metrics listener are
operational surfaces, not REST resources, and also remain outside `/api/v1`.

Use Reitit route data and Malli coercion for the complete REST API so the
OpenAPI document is generated from the actual mounted contracts. Remove the
Compojure copies only after the corresponding Reitit routes and browser call
sites pass their behavioral tests. Do not leave redirects, aliases, or dual
mounts.

### Canonical JSON operation representation

JSON is the canonical documented REST representation. EDN remains an optional
content type for Clojure clients.

Example JSON operation:

```json
{
  "op/type": "page/new",
  "op/atomic?": true,
  "op/args": {
    "page/title": "From another client"
  }
}
```

- Define an explicit recursive HTTP wire schema for atomic and composite
  operations. OpenAPI must show JSON strings for operation types, relations,
  and other enum values.
- Decode only fields declared by that schema into internal keywords. Never
  recursively keywordize arbitrary keys or values supplied by a client.
- Validate the decoded operation against the existing shared internal graph
  operation schema before execution. The internal schema remains the authority
  shared with WebSocket.
- Encode responses into stable JSON-compatible shapes and specify them in
  OpenAPI instead of the current loose `map-of keyword any` placeholders.
- Add JSON and EDN examples generated from or verified against the live route
  schemas so documentation cannot drift from accepted requests.

## Implementation phases

1. **Shared command boundary** — extract and test the graph command service,
   then route both existing transports through it with no wire behavior change.
2. **Dual REST authentication and CSRF** — introduce the actor resolver,
   source-sensitive CSRF enforcement, shared structured errors, and exhaustive
   auth-matrix tests.
3. **Canonical operation wire format** — add the explicit JSON codec/schema,
   retain optional EDN, strengthen response schemas, and update OpenAPI/docs.
4. **Route consolidation** — move each browser HTTP domain into `/api/v1`,
   switch browser call sites, and delete the old route in the same small commit.
   Include any settings/avatar endpoints that exist by then.
5. **Documentation and cutover** — update `docs/API.md`, MCP/client guidance,
   `AUTH_SURFACE.edn`, and architecture comments that currently claim the
   external-only API is fully unified.

Keep each phase in small, independently verifiable commits. Automatic Flyway
migrations remain part of application startup when a moved or expanded domain
requires schema changes; HTTP must not start after a migration failure.

## Verification and acceptance

- Exercise every protected route with a valid session, valid PAT, revoked
  session account, revoked token, wrong role, missing credentials, malformed
  bearer header, and simultaneous valid session plus invalid bearer header.
- Prove unsafe session requests without the CSRF header are rejected before
  domain code, while equivalent PAT requests work without that header. Safe GET
  requests remain unaffected.
- Round-trip every atomic operation type and nested composite operation through
  canonical JSON and optional EDN, including invalid enum/value failures.
- Run a differential harness that submits equivalent writes through WebSocket
  and REST and compares acceptance, rejection, persisted events, broadcasts,
  authorization, and asset-reference handling.
- Verify the generated OpenAPI spec describes every mounted `/api/v1` route,
  both authentication schemes, concrete request/response schemas, and canonical
  JSON examples.
- Run the auth/identity/secret-surface structural checks and ensure old route
  paths no longer appear in source, tests, compiled frontend assets, or docs.
- Run `scripts/verify-backend.sh`; for browser-reachable changes also run
  `scripts/preflight-check.sh`, `scripts/shadow-rebuild.sh`, an isolated backend,
  the Playwright boot check, and targeted end-to-end tests for browser session
  calls and an alternate PAT client.

## Explicit boundaries

- This plan does not replace the browser's WebSocket graph-editing path with
  polling, browser HTTP graph writes, or a hand-built change-feed protocol.
- It does not add OAuth device flow, PAT scopes, PAT expiry, or third-party
  application registration. Those may be useful later but are not required for
  two equivalent authentication forms.
- It does not add compatibility aliases for the fragmented pre-production
  routes.
- It does not belong to, or block planning of, the settings UI redesign. The
  REST plan must inventory settings/profile/avatar routes present when its route
  consolidation phase begins.
