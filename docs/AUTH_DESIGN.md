# User accounts, admin, and invites

> Written 2026-07-31 as a scoping-only design doc ("nothing here is coded").
> Supersedes `docs/OIDC_DESIGN.md`: OIDC turned out to be one of two auth
> *methods* feeding a bigger, necessary piece — real user accounts and an
> admin/invite system — not a standalone feature. That doc's OIDC-specific
> research (library choice, flow) is carried forward here, not redone.
>
> **Update, same modernization effort, after this doc's own scope**:
> accounts + admin/invite (data model, password login, OIDC, admin routes,
> WS identity handoff, frontend UI) shipped as described below on
> 2026-07-31, but *optionally* — a legacy shared-instance-password/
> anonymous fallback stayed in place, and the "Enforcement architecture"
> section below was written but never actually implemented (the code
> matched its own predicted gap exactly: `atomic-op-handler` never got the
> admin-role check this doc anticipated it would need, and never received
> `http-session` at all). A follow-up pass (breaking change, deliberately
> accepted) closed that: accounts are now **mandatory**, not optional -
> `presence.clj`'s `hello-handler` rejects any connection without a
> resolved, active account outright, `web/api.clj`'s REST auth now checks
> real accounts instead of a shared password, and every `:op/atomic` event
> is stamped with the sender's real `:user/uid` (via a new `:event/user`
> ref, `common_db.cljc`'s `v5-schema` — kept separate from `:event/auth`'s
> existing `:presence/id` entity since `:user/uid` is
> `:db.unique/identity`, so asserting it as a bare attribute there would
> upsert-merge into the real account entity instead of referencing it).
> This closes the audit-trail half of the "Enforcement architecture"
> section's gap; the self-referential-authorization half (e.g. "only you
> can edit your own comment", server-side) is still unimplemented, now
> tracked as later phases of the same identity-architecture plan rather
> than deferred indefinitely.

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

Written as a plan, before any of it was implemented; updated below to
reflect what's actually true now.

- **WebSocket handshake — done.** `presence.clj`'s `hello-handler` now
  requires `resolve-session-user` to return a real, active account;
  there's no client-supplied username/password fallback left.
  `make-websocket-handler`/`make-receive-handler` already threaded the
  Ring session through to it (this doc originally flagged that plumbing
  as still needed — it existed all along, just unused by `hello-handler`'s
  old fallback branch).
- **Admin routes — already existed, unaffected.** `web/admin.clj`'s
  `wrap-require-admin` (added in the same original implementation pass)
  already gates `:user/invite`/`:user/update-role`/`:user/revoke` via
  `/api/admin/*` HTTP routes, not the `:op/atomic` WS path this section
  originally proposed routing them through - so no change was needed here.
- **All writes, one choke point — audit trail done, authorization not
  yet.** `web/datascript.clj`'s `atomic-op-handler` now stamps every
  `:op/atomic` event with the sender's real `:user/uid` (read from the
  same per-channel session `clients.clj` already tracked, cached at
  hello-time) before it reaches `exec!` - both the WebSocket path and,
  via `web.api/add-user-uid`, the HTTP `/api/path/write` path. This durably
  records *who* did something. It does **not** yet check *whether* they
  were allowed to - e.g. nothing stops one account from editing/removing
  another's comment or reaction. That's real, new authorization logic
  (per-op-type rules), not wiring, and is a separate follow-up.
- **Content reads/writes stay permission-equivalent to today.** Unchanged
  from the original design: any authenticated (non-revoked) user gets the
  same full graph access everyone gets now. `common_db.cljc`'s read
  functions and `broadcast!`'s unconditional fan-out are untouched - per-page
  ACLs remain the explicitly out-of-scope, much larger project noted above.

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
- Migrating existing deployments' shared `:password` config: resolved, not
  deferred — that config key and every code path reading it were removed
  outright (`presence.clj`'s hello fallback, `web/api.clj`'s Basic-auth
  scheme, the Helm chart's `existingSecret`/`ATHENS_PASSWORD` wiring, and
  the config defaults themselves). Existing self-hosted operators complete
  the first-admin bootstrap on upgrade, same as a fresh install - there is
  no longer a shared-password path to fall back to.
- Migrating *historical content* written before accounts existed (comment
  authors, task assignees, notification routing, block edit history - all
  still keyed by the old self-reported presence username) to real
  `:user/uid` attribution: a real, separately-tracked follow-up (export →
  transform → replay into a fresh Fluree ledger, attributing everything
  pre-migration to the bootstrap admin account per an explicit product
  decision, not a fuzzy per-user reconciliation), not done as part of this
  pass.
- Server-side authorization of self-referential actions (only the real
  author of a comment/reaction can edit/remove it) - the write path now
  durably records who did what (`:event/user`), but nothing yet checks it
  before allowing an edit/delete. A real, scoped follow-up once the above
  data migration lands, not attempted here.

## Deliverable this pass

Originally this document only, superseding `docs/OIDC_DESIGN.md` (kept, not
deleted, with a pointer added) - see the update note at the top for what
was actually implemented, and when.
