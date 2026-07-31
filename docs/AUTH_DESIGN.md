# User accounts, admin, and invites (scoping only — not implemented this pass)

> Written 2026-07-31. Design/scoping document — nothing here is coded.
> Supersedes `docs/OIDC_DESIGN.md`: OIDC turned out to be one of two auth
> *methods* feeding a bigger, necessary piece — real user accounts and an
> admin/invite system — not a standalone feature. That doc's OIDC-specific
> research (library choice, flow) is carried forward here, not redone.

## Why this is bigger than "add OIDC"

The original OIDC doc scoped itself to "authentication only, opt-in
alongside the shared password." Two corrections from there, both from the
person who owns this decision, not something I inferred:

1. **Password-based accounts need to exist too**, for self-hosters who won't
   stand up an identity provider just to use their notes app — not just
   OIDC as one option layered on the existing single shared secret.
2. **Not every user should be able to manage other users.** That sentence
   alone rules out a shared secret as the foundation: a single password has
   no way to distinguish "can invite/revoke people" from "can edit pages."
   The moment that distinction needs to exist, real per-user accounts with
   at least two roles (admin, member) become load-bearing, not optional.

**What this explicitly is NOT** (confirmed via direct conversation, not
assumed): per-page or per-block *content* access control. Every account,
once created, gets the same full read/write access to the graph that
everyone gets today — that part of the trust model is unchanged. This
matters architecturally: Athens' WebSocket sync sends every connected
client the **entire graph** on connect (`web/presence.clj`'s `hello-handler`
dumps every datom) and broadcasts every write to **every** client
unconditionally (`clients.clj`'s `broadcast!`, zero per-client filtering).
Real per-page read permissions would conflict with that architecture and
need a much larger partial-sync redesign — worth knowing that's there if
per-page ACLs ever become a real requirement, but it's out of scope here
and this design doesn't touch that model at all.

## What's in scope

- Real user accounts, created via **invite only** (no open self-registration
  — an admin creates an invite, the invitee completes it). Matches "not
  every user should be able to manage users" — membership itself is
  admin-controlled, not just a subset of admin actions.
- Two auth methods per account, unified under one user identity: **password**
  (for self-hosters without an IdP) and **OIDC** (for teams with one).
- Two roles: **admin** (can invite/revoke/promote other users) and
  **member** (full content access, no user-management access).
- Bootstrapping: the first account created on a fresh instance becomes
  admin automatically — no separate config step, matches the common
  self-hosted-app convention (Outline, BookStack, etc. all do this).

## Data model

Following the existing DataScript schema's own conventions (confirmed by
reading `common_db.cljc`'s versioned schema maps — new attributes get added
as a new `vN-schema` map, migrated via the existing `transact-schema!`
mechanism already used for the property and event-provenance sub-models):

```clojure
{:user/uid          {:db/unique :db.unique/identity}   ; same shape as :block/uid
 :user/email         {:db/unique :db.unique/identity}
 :user/display-name  {}
 :user/role          {}                                  ; :admin or :member
 :user/status        {}                                  ; :invited / :active / :revoked
 :user/auth-method    {}                                 ; :password or :oidc
 :user/password-hash  {}                                 ; present iff auth-method is :password
 :user/oidc-issuer    {}                                 ; present iff auth-method is :oidc
 :user/oidc-subject   {}                                 ; the IdP's `sub` claim
 :user/invited-by     {:db/valueType :db.type/ref}        ; -> the inviting :user/uid entity
 :user/invite-token   {:db/unique :db.unique/identity}    ; present while :status :invited
 :user/created        {:db/valueType :db.type/ref}        ; -> event entity, same pattern as :block/create
}
```

`:user/created` reuses the exact event-provenance pattern already in the
schema (`:block/create`/`:block/edits` pointing at an event entity with
`:event/time`/`:event/auth`) — no new provenance mechanism needed, just the
same one applied to a new entity type.

### New atomic ops

Confirmed from reading `graph/atomic.cljc`/`graph/schema.cljc`/
`resolver/atomic.cljc`: adding a new op type is a well-defined, three-file,
mechanical pattern already used by every existing op (`:block/new`,
`:page/rename`, etc.) — no new infrastructure needed:

1. `graph/schema.cljc`: add the keyword to the `atomic-op-types` enum,
   define its `:op/args` malli shape, register it in the `::atomic-op`
   multi-schema.
2. `graph/atomic.cljc`: add a constructor fn returning
   `{:op/type :user/invite :op/atomic? true :op/args {...}}`.
3. `resolver/atomic.cljc`: add a `resolve-atomic-op-to-tx` method producing
   the DataScript tx-data, stamping `:user/created`/provenance the same way
   `:block/new` does.

Proposed ops: `:user/invite` (admin creates a pending invite — token,
optional email, role), `:user/complete-invite` (invitee sets a password or
completes OIDC, consuming the token), `:user/update-role`,
`:user/revoke`.

Also confirmed: **event persistence is agnostic to op type** — Fluree only
ever sees an opaque `{event/id, event/data, event/order}` blob
(`event_log.clj`'s `serialize`/`deserialize`); the op-type distinction only
matters at the DataScript resolution layer. So none of this needs any
Fluree-side schema change, same as everything else in the graph.

## Auth methods

### Password

[`buddy-hashers`](https://github.com/funcool/buddy-hashers) (funcool,
current on Clojars at `2.0.167`) — the standard Clojure password-hashing
library, supporting bcrypt, PBKDF2, scrypt, and Argon2id. Per current OWASP
guidance, **Argon2id** is the recommended default for a greenfield
integration (bcrypt is still acceptable but no longer the top
recommendation) — `buddy-hashers` supports it directly, just needs the
algorithm passed explicitly (the library's own docs recommend not relying
on its default, since that can change between versions).

New routes: `POST /auth/login` (email + password → session),
`POST /auth/complete-invite` (token + chosen password → creates the
account, logs in).

### OIDC

Carried forward from `docs/OIDC_DESIGN.md`'s research, unchanged:
[`ring-oauth2`](https://github.com/weavejester/ring-oauth2) (current at
`0.3.0`) for the authorization-code+PKCE flow, paired with the
userinfo-endpoint pattern (call the IdP's `userinfo_endpoint` with the
access token for `sub`/`email`/`name` — the same simpler approach Outline
and BookStack use, no ID-token JWT/JWKS verification needed). Confirmed
zero new dependencies beyond `ring-oauth2` itself — `ring.middleware.session`
ships in `ring-core` and `org.httpkit.client` ships in `http-kit`, both
already present.

**Difference from the prior doc**: OIDC login no longer just establishes an
ephemeral session identity — on first successful OIDC login, it needs to
either (a) match an existing invited-but-not-yet-completed `:user/*` entity
by email and complete it, or (b) be rejected if no matching invite exists
(closed system, invite-gated for both methods, consistent with the "not
every user should manage users" framing — OIDC doesn't bypass invite
control). An open-registration mode (e.g. "auto-approve anyone from
`@mycompany.com`") is a reasonable future extension for the OIDC path
specifically, but isn't the v1 default.

## Enforcement architecture

Confirmed exact hook points by reading the current call chains (not
guessed):

- **All writes, one choke point**: `web/datascript.clj`'s
  `atomic-op-handler` already destructures both `username` (the calling
  client's identity) and `op` (the full op, including `:op/args`) before
  dispatching to `exec!` — and it's reached from *both* the WebSocket
  `:op/atomic` path and the HTTP `/api/path/write` path (via
  `process-event!` in `api.clj`). This is the one place a
  `:user/invite`/`:user/update-role`/`:user/revoke` op needs an admin-role
  check — `(when (= :admin (user-role username)) ...)` — before it reaches
  `exec!`. Regular content ops (`:block/*`, `:page/*`) need no new check
  here; that's unchanged from today.
- **HTTP routes**: `web/api.clj`'s `/write` route already resolves
  `:presence-id` into scope (destructured at line 213, currently only used
  to stamp the outgoing event) — trivial to also use it for an admin check
  on new `/api/admin/*` routes. `/read` doesn't currently pull
  `:basic-authentication` into scope at all; would need that added the same
  way `/write` already does it.
- **WebSocket handshake**: same architectural note as the OIDC-only doc —
  `:presence/hello` currently trusts a client-supplied username+password
  pair with no real identity behind it. This needs to become "read the
  already-established HTTP session" (set by `/auth/login` or the OIDC
  callback) instead, which means threading the Ring `request` through to
  `web.clj`'s `make-websocket-handler`/`close-handler` (not currently
  available at that layer) so the WS upgrade can see the session cookie.
  This is real, non-trivial plumbing — flagged the same way in the prior
  doc, still true here.
- **Content reads/writes stay permission-equivalent to today**: any
  authenticated (non-revoked) user gets the same full graph access
  everyone gets now. No changes needed to `common_db.cljc`'s read functions
  or to `broadcast!`'s unconditional fan-out — this design deliberately
  doesn't touch that part of the architecture.

## What's still explicitly out of scope

- Per-page/per-block content permissions (the sync-architecture conflict
  noted above — a real future project, not attempted here).
- Roles beyond admin/member (e.g. per-workspace roles, custom permission
  sets).
- Email-sending infrastructure. Invites are link-based (admin generates a
  link containing the invite token and shares it out-of-band — Slack,
  email client, whatever), not sent by Athens itself. Adding transactional
  email is a separate, self-contained piece of infrastructure this doc
  doesn't assume.
- Migrating existing deployments' shared `:password` config automatically —
  worth a short migration note in the real implementation, not designed
  here (existing self-hosted operators would need to complete the
  first-admin bootstrap on upgrade, same as a fresh install).

## Deliverable this pass

This document only, superseding `docs/OIDC_DESIGN.md` (kept, not deleted,
with a pointer added). Not implemented.
