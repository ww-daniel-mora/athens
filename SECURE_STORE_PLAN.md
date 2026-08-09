# Split graph data from non-graph data: new SecureStore (SQLite), close the credential-broadcast vulnerability

> **Superseded pressure-test draft — do not implement from this file.** It is
> retained only as the input that was reviewed and rejected in parts. The
> approved, implemented design is `SECURE_STORE_PLAN_V2.md`; the concise
> current architecture is `docs/AUTH_DESIGN.md`. In particular, this draft's
> partial split and graph-owned user entities are not the current model.

## Context

Investigating a user-settings-page redesign surfaced a real, live vulnerability:
Athens's graph-sync architecture (Fluree ledger → DataScript replica → WS
broadcast to every connected client) was built for shared, multiplayer-visible
graph content. Account/credential features (password auth, invite tokens, API
tokens) were bolted onto the *same* event-sourced pipeline because it was the
only write mechanism available — with the result that genuinely secret data
gets broadcast live to every connected client on every mutation, and is
durably logged forever in Fluree's own event log.

**Confirmed exposure** (full audit, not guesswork):
- `web/presence.clj`'s `valid-session` sends `(d/datoms @conn :eavt)` —
  every datom in the database, unfiltered — to every client on connect.
- `web/datascript.clj`'s `process-event!` and `graph_api.clj`'s `submit-op!`
  (two *independently reachable* write paths — the second via the
  Bearer-token `/api/v1/ops` REST surface, since `op-type-min-role` defaults
  ungated op types to `:member`) both broadcast the complete, unredacted
  event to every connected client on every accepted write, via
  `clients.clj`'s `broadcast!` (`(doseq [client (keys @clients)] (send!
  client event))` — zero filtering.
- Concretely leaked on every occurrence: `:user/password-hash`
  (`:user/complete-invite`), the **raw, unhashed** `:user/invite-token`
  (`:user/invite` — a direct account-takeover vector for any already-logged-in
  member, before the real invitee even receives it), and `:api-token/hash`
  (`:api-token/create`).
- Separately: `docker-compose.yml` publishes Fluree's own port 8090
  unauthenticated by default — no Fluree-side auth is configured anywhere in
  this codebase — so the ledger's native query API can be hit directly,
  bypassing Athens' entire auth layer, independent of any DataScript/WS fix.

Per explicit instruction, this is not a patch-the-leak exercise: **fully
split graph data from non-graph data, and design the complete schema and
security model for all non-graph data** — not just the attributes currently
proven to broadcast.

## Governing principle

Split by whether the data is collaboration content other users need
synced/visible, versus account/credential lifecycle that only gates "can
this bearer act as this identity." The former stays in Fluree/DataScript
(event-sourced, replicated, broadcast — that's correct and intentional for
graph content). The latter moves to a new, genuinely separate,
non-replicated, single-writer store — SQLite, via `next.jdbc` +
`org.xerial/sqlite-jdbc` (no existing JDBC dependency in this codebase; both
are pure-Java-callable, no native toolchain needed in the Docker image;
Java-17-compatible, matching the JVM version already pinned for Fluree
2.0.3's sake) — mutated only via ordinary authenticated REST handlers that
never produce a broadcastable event. "Never leaves the server" becomes a
structural property (no code path even has a broadcast function in scope),
not a discipline every call site has to remember — the same "correct by
construction" bar this session already set with `authenticated-sender` and
the `identity_surface.clj`/`auth_surface.clj` registries.

## Final attribute classification

| attribute | verdict | reasoning |
|---|---|---|
| `:user/uid` | **stays (Fluree)** | shared join key both stores use |
| `:user/display-name` | **stays** | rendered in mentions/attribution/tasks/comments |
| `:user/role` | **stays** | read on every write's authorization check; not secret; moving it would add a cross-store round trip for no security benefit |
| `:user/invited-by`/`:user/created`/`:user/edits` | **stay** | provenance refs on an entity that itself stays |
| `:user/email` | **moves (SecureStore)** | login identifier, `web/users.clj`'s own docstring already says only admins should see it — the WS dump currently defeats that entirely |
| `:user/status` | **moves** | pure auth-gating value, zero collaborative-display purpose; also what makes the full-`:eavt` dump leak account-lifecycle events (e.g. "this user was just revoked") to every open tab for no reason |
| `:user/auth-method` | **moves** | consulted only inside the same credential-check path already hitting SecureStore for status/hash — free once status moves |
| `:user/password-hash` | **moves (secret)** | mandatory |
| `:user/oidc-issuer`/`:user/oidc-subject` | **moves** | identity-correlation risk, same code path as auth-method |
| `:user/invite-token` | **moves (secret), and hashed at rest** | currently stored raw, forever, in Fluree — this is a genuine improvement beyond parity, matching `:api-token/hash`'s existing precedent |
| all `:api-token/*` | **all move** | the confirmed, concrete leak this whole exercise centers on |

**Forced consequence**: once `:user/status` moves out, `:user/revoke`'s only
effect (`{:user/status :revoked}`) has nothing left to do in Fluree — the op
type is removed entirely and becomes a SecureStore-only mutation, closing
the same "no reason to broadcast this" gap for account revocation that this
plan closes for tokens. `:user/invite`/`:user/complete-invite` stay as
Fluree ops (still the only place `:user/uid`/`:role`/`:display-name` get
created) but their `:op/args` shrink to only the graph-visible parts.

## Design

### `common_db.cljc`: trimmed Fluree schema

`v4-schema` keeps only `:user/uid`, `:user/display-name`, `:user/role`,
`:user/invited-by`, `:user/created`, `:user/edits`. `v6-schema`
(`:api-token/*`) is deleted entirely — its migration slot `[6
#(transact-schema! % v6-schema)]` becomes a documented no-op (`[6 (fn [_]
nil)]`; can't be removed outright, migration history is immutable for
already-provisioned conns).

New migration `[8 purge-secrets-from-existing-entities!]`: retracts every
already-asserted value of the removed `:user/*` attributes across all
entities, and `:db/retractEntity`s every `:api-token/*` entity outright.
Idempotent (retracting an absent value is a no-op). This is the layer that
actually matters for already-provisioned instances — verified directly that
`common_db.cljc`'s `reset-conn!` compares versions and automatically
re-runs `migrate-conn!` whenever a loaded snapshot is behind, so this
migration self-heals both a fresh Fluree replay and an already-persisted
DataScript snapshot with **no manual snapshot deletion required**. Three
independent layers are all needed, not redundant: (1) resolver code change
— future writes never assert these fields; (2) migration 8 — scrubs
*existing* live/persisted DataScript state; (3) Fluree ledger export/rewrite
(below) — purges the *durable event log itself*, which (1)/(2) don't touch
and which is directly queryable via Fluree's own unauthenticated port today.

### SQLite schema (new `SecureStore`)

```sql
CREATE TABLE accounts (
  user_uid      TEXT PRIMARY KEY,
  email         TEXT NOT NULL COLLATE NOCASE,
  status        TEXT NOT NULL CHECK (status IN ('invited','active','revoked')),
  auth_method   TEXT CHECK (auth_method IN ('password','oidc')),
  password_hash TEXT,
  oidc_issuer   TEXT,
  oidc_subject  TEXT,
  created_at    INTEGER NOT NULL,
  completed_at  INTEGER,
  revoked_at    INTEGER
);
CREATE UNIQUE INDEX idx_accounts_email         ON accounts(email);
CREATE UNIQUE INDEX idx_accounts_oidc_identity ON accounts(oidc_issuer, oidc_subject);

CREATE TABLE invites (
  token_hash TEXT PRIMARY KEY,
  user_uid   TEXT NOT NULL UNIQUE REFERENCES accounts(user_uid),
  created_at INTEGER NOT NULL
);

CREATE TABLE api_tokens (
  uid          TEXT PRIMARY KEY,
  hash         TEXT NOT NULL,
  user_uid     TEXT NOT NULL REFERENCES accounts(user_uid),
  prefix       TEXT NOT NULL,
  display_name TEXT,
  status       TEXT NOT NULL CHECK (status IN ('active','revoked')) DEFAULT 'active',
  created_at   INTEGER NOT NULL,
  revoked_at   INTEGER
);
CREATE UNIQUE INDEX idx_api_tokens_hash     ON api_tokens(hash);
CREATE INDEX        idx_api_tokens_user_uid ON api_tokens(user_uid);
```

Deliberate design decisions, not a 1:1 attribute-name mirror: `email` is
case-insensitively unique (fixes a real gap — Fluree's `:db.unique/identity`
was case-sensitive); `hash` gets its own unique index separate from the PK,
since `active-api-token-account` looks up *by hash*, not uid — this index is
what actually replaces `:db.unique/identity`'s O(1) guarantee;
`(oidc_issuer, oidc_subject)` gets a composite unique constraint not
enforced at all today; `invites.user_uid` is unique (re-invite is an
upsert); `api_tokens.created`/`edits` (Fluree event refs) become plain
`created_at`/`revoked_at` timestamps — SQL has no event-sourcing concept to
preserve, and a token has exactly one lifecycle transition.

### Component, migrations, wiring

- `deps.edn`: `com.github.seancorfield/next.jdbc` `1.3.1118`,
  `org.xerial/sqlite-jdbc` `3.53.2.1` (verify current versions at
  implementation time).
- `config.default.edn`: `:secure-store {:path "/srv/athens/secure-store/athens.db"}`.
- New `src/clj/athens/self_hosted/secure_store/migrations.clj`: reuses
  `athens.common.migrations/migrate!` **as-is** — it's already a generic,
  storage-agnostic runner (conn, ordered `[[version fn]...]`, bootstrap
  vector, `version`/`set-version!` getters), the exact same engine
  `event_log_migrations.clj` already uses for Fluree. Not Migratus — a new
  dependency/idiom this codebase doesn't otherwise use, versus reusing
  something already proven here.
- New `src/clj/athens/self_hosted/components/secure_store.clj`: mirrors
  `components/fluree.clj`'s exact `defrecord`/`Lifecycle` shape. `start`
  opens `jdbc:sqlite:<path>?journal_mode=WAL&busy_timeout=5000&foreign_keys=on`
  and runs migrations; `stop` releases it.
  - **Concurrency**: WAL mode (unlimited concurrent readers) + `busy_timeout`
    (a writer retries up to 5s before failing, rather than failing
    immediately) is sufficient given this data's low write volume (account
    creation, token create/revoke, password changes) — no connection pool,
    no app-level lock. If `SQLITE_BUSY` is ever actually observed, escalate
    to a `single-writer-guard`-style lock — already precedented in this
    codebase for the Fluree/DataScript write path — rather than building it
    preemptively.
- New `src/clj/athens/self_hosted/secure_store.clj`: query/mutation
  functions (`account-by-email`, `account-by-uid`, `create-invite!`,
  `complete-invite!`, `revoke-account!`, `create-api-token!`, `own-tokens`,
  `revoke-api-token!`). Every "caller's own data" query scopes ownership
  **in the SQL `WHERE` clause itself** (e.g. `revoke-api-token!`'s `WHERE
  uid = ? AND user_uid = ?`), not via a prior existence check — tighter than
  today's check-then-act pattern, and no code path can accidentally act on
  another account's row even if a future call site forgets to check.
- `core.clj`: `:secure-store (component/using (secure-store/new-secure-store)
  [:config])`; `:webserver` depends on it too. `:datascript` does not (event
  replay never touches it).

### Op/resolver/route changes

- `atomic.cljc`/`schema.cljc`: `make-user-invite-op` drops `email`, keeps
  `uid`+`role` (uid now caller-generated, mirroring how `web/tokens.clj`
  already pre-generates `token-uid`, so the same uid threads into both the
  Fluree op and the SecureStore rows). The two `complete-invite` variants
  (password/OIDC) collapse into one `make-user-complete-invite-op
  [uid display-name]` — Fluree no longer tracks auth-method, so their only
  difference disappears. `make-user-revoke-op`,
  `make-api-token-create-op`/`revoke-op` are deleted entirely.
- `resolver/atomic.cljc`: `:user/complete-invite` resolves its target via
  `:user/uid` (server-side, from a prior SecureStore invite-token lookup),
  not `:user/invite-token`. `:user/revoke`/`:api-token/*` defmethods
  deleted.
- **Write ordering rule** (applied uniformly): the Fluree write (creates/updates
  graph-visible identity) always happens *before* the SecureStore write
  (which grants actual login/act capability) — SecureStore is the last link
  in the chain, so every partial-failure mode leans toward "under-provisioned
  but harmless and retryable," never "a working credential exists for an
  identity that was never actually created."
- `web/tokens.clj` — **the headline fix**: `create-handler`/`list-handler`/
  `revoke-handler` become entirely SecureStore operations. Zero Fluree op,
  zero `process-event!`, zero `clients/broadcast!` call, full stop. There is
  no longer any event to broadcast.
- `web/admin.clj`: `invite-handler` generates the uid, writes Fluree
  (`:user/invite`, role only) then SecureStore (email + hashed invite-token
  — closing the "raw token logged forever" gap); `revoke-handler` becomes
  SecureStore-only, zero broadcast, same as tokens; `update-role-handler`
  unchanged (role stays in Fluree); email-uniqueness now enforced by
  SQLite's `accounts.email` unique index.
- `web/auth.clj`: `login-handler` reads SecureStore (credential check) then
  DataScript (role/display-name for the session) — still read-only overall.
  `complete-invite-handler` hashes the incoming token, looks up SecureStore,
  submits the (now-shrunk) Fluree op, then writes SecureStore
  (status/credentials, deletes the consumed invite row).
- `web/oidc.clj`: resolves by email against SecureStore
  (`status`/`auth_method`/`oidc_issuer`/`oidc_subject`), same two-store
  completion flow.
- `web/users.clj`: directory route gains a `secure-store` dependency to
  filter to `status='active'` uids (that status now lives there) before
  pulling display-name/role from DataScript.
- `auth.clj`: `active-session-user`/`active-api-token-account` become
  two-store merges — one SecureStore point-lookup (indexed, local, WAL-mode)
  plus the existing DataScript lookup, on every op. Accepted cost given
  status/auth-method have zero collaborative-display purpose (flagged as
  Open Question 1 below in case this needs revisiting under real load).
- `graph_api.clj`: `op-type-min-role`'s `:user/revoke :admin` entry deleted
  (dead — op type gone). `:api-token/create`/`revoke` are no longer
  reachable via `/api/v1/ops` **structurally** (the op types don't exist),
  not because of a role-gate patch — this closes the second, independently
  -reachable leak path the earlier audit found, by construction.

### New static scanner: `secret_surface.clj` / `SECRET_SURFACE.edn`

Mirrors `identity_surface.clj`'s architecture exactly, scanning two
surfaces: (1) every atomic op's malli-registered `:op/args` field names, (2)
every `common_db.cljc` schema map's attribute names — both filtered against
`#"(?i)password|secret|token|hash|credential|api-?key|private-?key"`.
Anything matched needs an entry in `SECRET_SURFACE.edn` classified
`:allowed` with a justification (e.g. `:asset/hash` — a content-address, not
a credential) — unlike `identity_surface`'s two legitimate classifications,
here there's only one correct fix for a real hit (move the field to
SecureStore), so an unclassified match is a hard CI failure. New
`secret_surface_test.clj`, wired into the JVM test suite exactly like
`auth_surface_test.clj`.

### Live-instance migration (already-running Fluree ledger)

Reuses the exact export/rewrite/replay mechanism already proven this
session during the Fluree 2.0.3 cutover (`save_load.clj`, matching
`scripts/rehearse-fluree-upgrade.sh`'s rehearsal pattern):

1. Export the running ledger to EDN (existing tooling).
2. New one-shot script (not a permanent code path) rewrites the export:
   `:user/complete-invite` events have `password-hash`/`oidc-issuer`/
   `oidc-subject` stripped from `:op/args`; `:user/invite` events have
   `invite-token` stripped and both paired events reshaped to carry
   `:user/uid` directly (computed from the ledger's live state at export
   time) rather than needing any token-based correlation — this produces an
   export already shaped for the new, shrunk op schema, avoiding any
   placeholder-token trick. `:api-token/create`/`revoke` and `:user/revoke`
   events are dropped entirely (nothing else references those entities by
   ref, since no other op type takes an `:api-token/uid` or depends on
   `:user/status`).
3. Replay into a fresh ledger, re-export, and `grep`-verify no
   `password-hash`/`oidc-*`/`invite-token`/`api-token` string appears
   anywhere in the new export — matching the exact "re-export and diff"
   verification discipline already used for the 2.0.3 cutover.
4. Seed `SecureStore` from the *original* (pre-rewrite) export's values —
   except **do not carry forward historical password hashes or token
   hashes**, even though they're mechanically available. Seed accounts with
   an unusable `password_hash` (forces reset) and `api_tokens` as
   already-revoked. Email/OIDC-identity values are safe to carry forward
   as-is (not secrets) so existing users can still be found for the reset
   flow.

### Mandatory credential-rotation runbook

Historical exposure can't be un-exposed, only rotated past:
1. **Force password reset for every password-auth account.** This codebase
   has no password-reset mechanism today — recommend re-inviting existing
   accounts (reuses machinery this plan already builds) over building
   dedicated reset UX as a side effect of a security migration.
2. **Revoke every existing API token**, require recreation — a breaking
   change, communicate in release notes.
3. **Invalidate every currently-pending invite** — those raw tokens were
   already exposed historically; re-issue fresh ones post-migration.
4. Document plainly in release notes/`AUTH_DESIGN.md` that anyone with prior
   network access to a running instance (or its Fluree port) before
   upgrading should be considered to have had potential access to this data.

### `docker-compose.yml`: Fluree port fix

Comment out `- 8090:8090`, mirroring the exact `:metrics` port comment
pattern already in this file (off by default, still reachable from other
containers on the compose network, add it back yourself if you specifically
need external access). Add the new SecureStore volume mount alongside
`logs`/`datascript`/`assets`. Note for backup docs: WAL mode creates
`-wal`/`-shm` sidecar files; stop the container before copying (mirrors this
project's existing "stop the writer, then export" Fluree precedent) rather
than building a hot-backup path now.

### Helm chart

`values.yaml` gains `athens.persistence.secureStore` (enabled/existingClaim/
mountPath/size), mirroring the existing `datascript` block exactly.
`templates/pvc.yaml` gains a matching guarded PVC block, `ReadWriteOnce` —
SQLite's single-writer-file model aligns naturally with this chart's
existing single-replica assumption, no new constraint introduced.
`templates/deployment.yaml`'s existing volume-mount conditionals extend to
include it.

### `AUTH_SURFACE.edn` / `IDENTITY_SURFACE.edn`

No routes added or removed (every HTTP route still exists). Update
justification prose on `/api/tokens`, `/api/admin/invite`,
`/api/admin/users/:uid/revoke`, `/auth/complete-invite`, `/auth/login`,
`/auth/bootstrap` to describe the new two-store resolution.
`IDENTITY_SURFACE.edn`: remove entries for the deleted `:api-token/*` and
`:user/revoke` ops; keep `:user/invite`'s entry (still `:target`, now
required/caller-generated); add a new entry for `:user/complete-invite`'s
`:user/uid` field (`:target` — resolved server-side from a SecureStore
lookup, never client-supplied). `auth_surface_test.clj`/
`identity_surface_test.clj` both need a `secure-store` arg threaded into
their handler-construction calls.

## Explicitly out of scope

- Building a dedicated password-reset flow — the rotation runbook reuses
  re-invite instead; a real reset flow is a separate, larger feature.
- Two-phase-commit / distributed-transaction guarantees across the two
  stores — accepted failure modes are rare, operator-visible, and harmless
  (see Open Question 2).
- A SQLite hot-backup path (`wal_checkpoint`/online backup API) — documented
  as a follow-up, "stop then copy" is sufficient for now.
- The original user-settings-page plan (`USER_SETTINGS_PLAN.md`, saved to
  the repo root) — deliberately deferred until this lands, since its own new
  profile-update op would otherwise add to the over-exposed graph rather
  than the corrected one.

## Open questions (each with a recommendation already made above — flag if you want a different call)

1. **Two extra local SQLite point-lookups per op** (status/auth-method
   resolution) — recommend accepting; revisit only if this proves costly in
   practice.
2. **Orphaned Fluree entity if the SecureStore write fails after a
   successful Fluree write on invite creation** — recommend accepting as a
   rare, harmless, operator-visible failure mode (log loudly, admin retries
   with a fresh invite) rather than building two-phase commit.
3. **SQLite concurrency strategy** — recommend busy_timeout-only, escalate
   to an app-level lock only if `SQLITE_BUSY` is actually observed.
4. **No password-reset mechanism exists today** — recommend re-invite as the
   rotation mechanism rather than building dedicated reset UX now.

### Critical files
- `src/cljc/athens/common_db.cljc` (trimmed `v4-schema`, deleted `v6-schema`, new v8 purge migration)
- `src/cljc/athens/common_events/graph/atomic.cljc`, `.../graph/schema.cljc`, `.../resolver/atomic.cljc`
- New: `src/clj/athens/self_hosted/components/secure_store.clj`, `src/clj/athens/self_hosted/secure_store/migrations.clj`, `src/clj/athens/self_hosted/secure_store.clj`
- `src/clj/athens/self_hosted/auth.clj` (two-store resolution)
- `src/clj/athens/self_hosted/web/tokens.clj`, `web/admin.clj`, `web/auth.clj`, `web/oidc.clj`, `web/users.clj`
- `src/clj/athens/self_hosted/graph_api.clj` (`op-type-min-role` cleanup)
- New: `src/clj/athens/self_hosted/secret_surface.clj`, `SECRET_SURFACE.edn`
- `IDENTITY_SURFACE.edn`, `AUTH_SURFACE.edn` (entry updates)
- `deps.edn`, `config.default.edn`, `docker-compose.yml`, `helm/athens/{values.yaml,templates/pvc.yaml,templates/deployment.yaml}`
- New one-shot ledger-rewrite script (name TBD at implementation time)
- `test/athens/self_hosted/web/auth_surface_test.clj`, `identity_surface_test.clj` (new `secure-store` arg), new `secret_surface_test.clj`

## Verification

- New JVM tests for `secure_store.clj` (account/invite/token CRUD, ownership
  scoping enforced in SQL, unique-constraint behavior for email/oidc-identity/
  hash).
- Confirm via a real integration test that creating a token/completing an
  invite/revoking an account produces **zero** `clients/broadcast!` calls
  (e.g. assert no message arrives on a second connected test WS client) —
  this is the actual regression test for the vulnerability itself, not just
  "the SQL works."
- Run `secret_surface.clj`'s scanner — expect zero unclassified matches
  against the trimmed schema/ops.
- `identity_surface_test.clj`/`auth_surface_test.clj` still pass with the
  new `secure-store` arg threaded through.
- Full ledger export → rewrite → replay → re-export cycle on a copy of the
  live data; `grep`-verify no secret strings remain; entity/event counts
  reconcile against the pre-rewrite export minus the intentionally-dropped
  event types.
- `npm run lint`/`clj-kondo`, `npm run server:test`, `helm template`/`lint`/
  `unittest`.
- Manual: fresh bootstrap still works end-to-end (SecureStore starts empty,
  `any-users?` false); invite → complete-invite → login round-trip; create/
  list/revoke a token and confirm a second open browser tab receives no WS
  message at all during any of it; confirm `curl localhost:8090` fails to
  connect with the docker-compose port change; confirm a fresh `:presence/hello`
  db-dump, inspected raw, contains no password-hash/invite-token/api-token
  values anywhere.
