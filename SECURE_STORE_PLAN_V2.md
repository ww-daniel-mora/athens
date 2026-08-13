# SecureStore implementation plan

**Status:** Implemented and verified on 2026-08-09.

## Approval request

This document proposes the complete graph/account split and the implementation
sequence for approval. The original pressure-test document remains at
`SECURE_STORE_PLAN.md`.

Approving this plan means approving the decisions in the next section and the
phase gates below. Exact dependency versions will be reverified immediately
before `deps.edn` changes. Approval of this plan does **not** authorize running
Athens against a live Fluree volume, starting `docker compose`, or performing
any destructive operation.

## Decisions to approve

| ID | Decision | Approved target |
|---|---|---|
| D1 | Data ownership | SQLite owns all users, profiles, roles, status, credentials, invitations, API tokens, and email delivery. Fluree/DataScript owns collaborative content only. |
| D2 | Graph identity | The graph contains no user entity. Content stores immutable scalar user UID strings for actors, assignees, uploaders, commenters, and reactors. |
| D3 | Runtime SQL stack | Xerial SQLite JDBC + `next.jdbc` + HugSQL behind a narrow SecureStore domain API. Handlers never receive a datasource or generated HugSQL functions. |
| D4 | Migration stack | Flyway Community owns forward-only, checksum-validated SQLite migrations. The existing Athens migration helper is not reused. |
| D5 | Automatic deployment | Stop the old process, start the new process, synchronously validate/migrate, then start HTTP. Downtime is accepted; rolling compatibility is not implemented. |
| D6 | Migration failure | Fail process startup. No HTTP listener, fallback schema path, automatic repair, `clean`, or baseline. |
| D7 | Invitation modes | Support link invitations and email invitations. Both use high-entropy, one-time consumable tokens stored as hashes. |
| D8 | Link invitation | Not bound to an email. Return the raw URL once to the creating administrator. The claimant supplies an email at acceptance. |
| D9 | Email invitation | Bound to one normalized email. Athens sends it and never exposes the raw URL in a success or error response. |
| D10 | Email transport | SMTP only, implemented with Eclipse Angus Mail and configured through environment variables in the same operational style as Authelia's SMTP notifier. IMAP is not involved in outbound delivery. |
| D11 | Delivery reliability | Send synchronously after committing the hashed invitation. Use classified, bounded exponential-backoff retries during the request. There is no durable email queue or background delivery worker in the first implementation. |
| D12 | Delivery failure | SMTP acceptance is success. Permanent or exhausted failure revokes the invitation, records failure, and returns an error. Resend creates a new token. There is no manual-link fallback. |
| D13 | Token storage during delivery | Keep the raw URL only in request memory while sending. SQLite stores the token hash and delivery status, never plaintext token material, an encrypted payload, or a reconstructable URL. |
| D14 | Retry implementation | Use Resilience4j Retry with an explicit allow-list of transient SMTP/network failures, exponential backoff, jitter, maximum attempts, and total timeout. Do not recover from programming exceptions. |
| D15 | Invitation lifetime | Invitations expire after seven days by default; the duration is configurable. Resend revokes any prior pending invitation for the same target. |
| D16 | Account lifecycle | UIDs are immutable and never reused. Accounts are revoked, never deleted. The last active administrator cannot be revoked or demoted. |
| D17 | Prototype data | ~~No import, live migration, ledger rewrite, credential rotation, or compatibility path. No user or system has used this code outside testing.~~ **Corrected post-implementation — see addendum below.** |
| D18 | Operations | One Athens instance owns the SQLite file. WAL and a busy timeout support normal concurrency. Initial backup is stop-then-copy; online backup and multi-replica operation are out of scope. |

### Addendum: D17 correction

D17's factual claim was wrong. This repo's own `MODERNIZATION_LEARNINGS.md`
("Identity was bolted on...") documents a real live cutover of the identity
work that preceded SecureStore: a real admin account was created, and "a
real HTTP login against the live instance returned the correct admin
identity." A post-implementation pressure test
(`SECURE_STORE_PRESSURE_TEST_FINDINGS.md`) confirmed the pre-cutover Fluree
ledger (`athens-data/fluree/`) was never reset or rewritten when SecureStore
landed — it's the same ledger, still live, still containing that historical
identity-migration data (including a password-hash-carrying
`:user/complete-invite` event) in its durable history.

The practical severity turned out lower than the wrong assumption might have
implied: directly inspecting `athens-data/secure-store/athens.sqlite`
confirmed SecureStore's `accounts` table started genuinely empty and was
bootstrapped fresh on 2026-08-09, with no old credential carried forward and
zero rows in `api_tokens`/`invites`. The historically-exposed password hash
cannot be used to authenticate against the live system today. It remains a
real concern only if the operator reused that same password when
bootstrapping the new admin account, and as a general hygiene matter — the
old ledger and its exported EDN artifacts still exist and should eventually
be cleaned up (rewrite-and-replay or a full reset), independent of today's
authentication risk.

## Target architecture

```text
                                      startup only
                              +------------------------+
                              | Flyway validate/migrate|
                              +-----------+------------+
                                          |
HTTP/auth/admin handlers                  v
        |                     +------------------------+
        +-------------------->| SecureStore domain API |
                              +-----------+------------+
                                          |
                              private HugSQL + next.jdbc
                                          |
                                          v
                                      SQLite

Email-invite request --> Angus Mail + Resilience4j --> SMTP

Graph operation handlers
        |
        +--> authorize current UID/status/role through SecureStore
        |
        +--> write collaborative content with scalar actor UID to Fluree
```

There is no account lifecycle write that spans SQLite and Fluree. This removes
the earlier two-store provisioning and distributed-transaction problem.

## SMTP configuration contract

Outbound email follows the same basic configuration model as
[Authelia's SMTP notifier](https://www.authelia.com/configuration/notifications/smtp/).
Athens adds environment variables for:

| Variable | Required/default | Meaning |
|---|---|---|
| `ATHENS_PUBLIC_URL` | required for email invites | External HTTPS origin used to construct invitation URLs. |
| `ATHENS_SMTP_ADDRESS` | required to enable email invites | SMTP endpoint, including port and implicit-TLS mode where applicable. |
| `ATHENS_SMTP_USERNAME` | optional | SMTP authentication username. |
| `ATHENS_SMTP_PASSWORD` | optional | SMTP password supplied directly; supported for parity with ordinary container configuration. |
| `ATHENS_SMTP_PASSWORD_FILE` | preferred secret form | Path to a file containing the SMTP password. Mutually exclusive with `ATHENS_SMTP_PASSWORD`. |
| `ATHENS_SMTP_SENDER` | required to enable email invites | RFC mailbox used as the message `From` address. |
| `ATHENS_SMTP_REQUIRE_TLS` | default `true` | Reject delivery without TLS. |
| `ATHENS_SMTP_STARTTLS` | default `true` | Attempt STARTTLS for a non-implicit-TLS endpoint. |
| `ATHENS_SMTP_TIMEOUT_MS` | default `5000` | Connection/read/write timeout for one attempt. |
| `ATHENS_SMTP_MAX_ATTEMPTS` | default `3` | Total synchronous attempts for classified transient failures. |
| `ATHENS_SMTP_RETRY_INITIAL_MS` | default `250` | Initial exponential-backoff interval; jitter is applied. |

Use the JVM trust store for server-certificate verification. The first version
does not expose a TLS `skip-verify` option.

When `ATHENS_SMTP_ADDRESS` is absent, Athens starts normally and link invites
remain available, but the email-invite operation reports that SMTP is not
configured and never returns a link. A partial or internally inconsistent SMTP
configuration fails configuration validation during startup. Startup validates
configuration but does not require the SMTP server to be reachable; temporary
network unavailability is handled by the send retry policy.

## Security and correctness invariants

### Accounts

- `user_uid` is globally unique, immutable, never reused, and never deleted.
- Normalized email is unique.
- Display name is nonblank.
- Role is `admin` or `member`.
- Status is `active` or `revoked`; `revoked_at` agrees with status.
- A password account has a password hash and no OIDC identity.
- An OIDC account has issuer and subject and no password hash.
- `(oidc_issuer, oidc_subject)` is unique.
- Revoked accounts cannot authenticate, issue credentials, or authorize graph
  writes.
- Revoking or demoting an administrator occurs in a write transaction that
  rejects removal of the last active administrator.
- Session claims are presentation data, not authorization truth. Protected
  requests re-resolve current status and role from SQLite.

### Invitations

- An invitation is exactly `link` or `email`.
- Link invitations have no predetermined email; email invitations have exactly
  one display email and normalized email.
- Token hashes are unique; raw tokens are never stored in `invites`.
- An invitation is consumable only while unconsumed, unrevoked, and unexpired.
- The granted role comes from the invitation, never claim input.
- Email claims use the invitation email. Link claims require an email.
- Claiming the token, inserting the account, and marking the invitation
  consumed are one SQLite write transaction.
- Claim starts with a conditional `UPDATE ... RETURNING`. Only one concurrent
  claimant can reserve an available invitation.
- Any subsequent uniqueness or credential failure rolls back the claim and
  leaves the invitation available.
- Resend revokes the old invitation before creating a replacement token.

### API tokens

- Token UID and token hash are independently unique.
- Raw token material is returned once and is never stored or logged.
- A token belongs to one account through a foreign key.
- Revocation is irreversible.
- User-scoped list/revoke statements include `user_uid` in the SQL predicate;
  they do not use check-then-act authorization.

### Email delivery

- SQLite stores only the invite token hash and delivery status. The raw URL
  exists only in request memory during the send attempt.
- An email invitation has one delivery state: `pending`, `sent`, or `failed`.
- Retry is restricted to explicitly classified transient network/SMTP errors
  and is bounded by both attempt count and total request timeout.
- Authentication, recipient rejection, malformed messages, and other permanent
  failures are not retried.
- Exceptions caused by Athens code are not translated into transport failures
  or fallback behavior.
- Logs and Prometheus labels never contain email addresses, UIDs, token
  prefixes, hashes, raw tokens, or URLs.
- If the process terminates after the invitation commits but before delivery
  state is finalized, the invitation remains `pending`. Its raw token is gone,
  so it is not retried automatically; administrator resend revokes it and
  creates a new token.
- SMTP cannot guarantee exactly-once delivery when acceptance occurs but the
  response is lost. A stable `Message-ID` reduces duplicates, but possible
  duplicate email is an accepted external-system limitation.

### Migrations and lifecycle

- Flyway owns migration ordering, schema history, checksums, and application.
- Migrations use versioned immutable `V###__description.sql` files.
- SecureStore migrations contain only transactional SQLite schema/data work.
  `VACUUM` and connection PRAGMAs are not migrations.
- `mixed=false`; no nontransactional migration is admitted silently.
- Migration validation/application finishes before SecureStore is injected
  into handlers and before HTTP starts.
- Failure aborts startup and is visible in deployment health and logs.
- Deployment guarantees a single migrator by stopping the old process first.

## Database model

`V001__secure_store.sql` creates three tables. The migration SQL is the final
schema authority; this section defines what it must enforce.

### `accounts`

Required fields:

- `user_uid` primary key;
- `email` and unique `email_normalized`;
- `display_name`;
- `role` with `admin/member` check;
- `status` with `active/revoked` check;
- `auth_method` with `password/oidc` check;
- nullable `password_hash`, `oidc_issuer`, and `oidc_subject` governed by an
  authentication-shape check;
- `created_at`, `updated_at`, and nullable `revoked_at` with a status/timestamp
  check;
- a partial unique index on non-null OIDC issuer/subject.

### `invites`

Required fields:

- `invite_uid` primary key;
- unique `reserved_user_uid`, used to create the eventual account without
  treating an invitation as a user;
- unique `token_hash`;
- `kind` with `link/email` check;
- nullable `email` and `email_normalized` governed by a kind/email-shape check;
- role, inviter UID foreign key, creation and expiry timestamps;
- nullable consumed and revoked timestamps constrained to be mutually
  exclusive;
- email-delivery status (`pending/sent/failed`) plus attempts, delivered/
  failed timestamps, and a sanitized last transport error code; link invites
  have no delivery state;
- a partial unique index preventing multiple pending email invitations for the
  same normalized email.

### `api_tokens`

Required fields:

- `token_uid` primary key and unique `token_hash`;
- account UID foreign key;
- display prefix and optional display name;
- creation and nullable revocation timestamps;
- account UID lookup index.

Foreign keys are enabled on every connection. WAL mode and busy timeout are
configured when the datasource is created. Contention-sensitive state changes
use an immediate SQLite write transaction so they acquire write intent before
checking and modifying shared state.

## Public SecureStore API

Only domain operations are public. Representative contracts are:

```clojure
(bootstrap-admin! store bootstrap-credentials)
(account-by-uid store user-uid)
(account-by-email store email)
(active-account-by-uid store user-uid)
(list-directory store requesting-user-uid)
(update-profile! store user-uid changes)
(update-role! store actor-uid target-uid role)
(revoke-account! store actor-uid target-uid)

(create-link-invite! store actor-uid role)
(create-email-invite! store actor-uid email role)
(consume-password-invite! store raw-token claim)
(consume-oidc-invite! store raw-token verified-identity)
(revoke-invite! store actor-uid invite-uid)
(resend-email-invite! store actor-uid invite-uid)

(create-api-token! store user-uid attributes)
(own-api-tokens store user-uid)
(revoke-api-token! store user-uid token-uid)
```

Handlers do not compose reads and writes. Authorization-sensitive operations
receive actor and target identifiers and enforce authorization inside their
transaction. Generated HugSQL functions and unrestricted datasource access
remain private.

## Product flows

### Bootstrap

1. Operator supplies the existing bootstrap token plus first-admin details.
2. One SQLite write transaction verifies that no account exists and inserts an
   active password administrator.
3. A concurrent correctly-tokened request loses the conditional insert.
4. No graph operation is produced.

### Link invitation

1. Active administrator selects a role.
2. SecureStore generates invite UID, reserved user UID, and token.
3. One transaction stores only the token hash and metadata.
4. API returns the raw URL exactly once.
5. Claimant supplies email/display name/password or completes verified OIDC.
6. One transaction conditionally claims the invite, inserts the account, and
   marks the invite consumed.

### Email invitation

1. Active administrator supplies email and role.
2. One transaction creates the hashed invitation with delivery status
   `pending`.
3. Delivery is attempted immediately with the configured bounded retry policy.
4. SMTP acceptance marks the invitation delivery `sent`.
5. Permanent or exhausted failure marks delivery failed and revokes the
   invitation; the API returns an error without a URL.
6. If the process stops after commit, the invitation remains `pending` and is
   not automatically retried because its raw token was never stored. Resend
   revokes it and creates a new token.
7. Password claim uses the bound email. OIDC claim requires a matching
   provider-verified normalized email.

### Graph authorization

1. Session or Bearer token resolves to a UID.
2. SecureStore resolves the live account and role.
3. Revoked/missing accounts fail authorization.
4. Authorized graph content is written with the server-resolved scalar actor
   UID.
5. No role, status, email, profile, credential, invitation, or API-token event
   is sent to Fluree or broadcast.

## Implementation phases

Each phase is a reviewable commit boundary. A phase lands only after its gate
passes. Findings from dependency work are appended to
`MODERNIZATION_LEARNINGS.md` as required by `AGENTS.md`.

### Phase 1 — dependencies and automatic migration lifecycle

Changes:

- Reverify and add Xerial SQLite JDBC, Flyway Community, `next.jdbc`, HugSQL,
  Eclipse Angus Mail, and Resilience4j Retry.
- Add the documented `ATHENS_PUBLIC_URL` and `ATHENS_SMTP_*` configuration
  variables, including mutually exclusive direct/file password sources.
- Add the SecureStore `component/Lifecycle` implementation.
- Run Flyway validation/migration synchronously during component startup.
- Make the web component depend on a successfully started SecureStore.
- Add `V001__secure_store.sql` with all constraints and indexes.

Gate:

- A fresh isolated backend creates the database automatically and starts HTTP
  only afterward.
- An invalid migration/configuration causes startup failure rather than a
  partially running server.
- Flyway `clean`, repair, baseline, and migration HTTP surfaces are absent.

### Phase 2 — private SQL layer and domain invariants

Changes:

- Add private HugSQL resources/functions using the `next.jdbc` adapter.
- Add the transaction-owned SecureStore domain API.
- Implement account normalization, credential-shape enforcement, last-admin
  protection, bootstrap, invitation claim, and API-token ownership predicates.
- Keep datasource acquisition and generated HugSQL functions private.

Gate:

- Constraint and domain tests cover account shapes, uniqueness, revocation,
  last-admin protection, ownership, bootstrap, and API-token lifecycle.
- Concurrent claims of one invitation produce exactly one account and one
  successful result.

### Phase 3 — invitations and email delivery

Changes:

- Implement explicit link/email invitation request modes.
- Implement seven-day configurable expiry, revoke, and token-rotating resend.
- Add immediate SMTP delivery using only the raw URL held in request memory.
- Configure Resilience4j to retry only classified transient failures.
- Add delivery logs and Prometheus metrics without sensitive labels.

Gate:

- Link creation returns a raw URL once.
- Email creation and every email error response contain no raw URL/token.
- Retryable failures back off and retry; permanent/programming failures do not.
- Failed delivery revokes the invite; resend creates a different token hash.
- SQLite, logs, and metrics contain no plaintext invitation token or URL.
- A process-interrupted `pending` delivery is visible to the administrator and
  resend rotates it rather than attempting to reconstruct the lost token.

### Phase 4 — move account/auth routes to SecureStore

Changes:

- Move bootstrap, password login, OIDC login/completion, account management,
  role/profile changes, revocation, invitations, and API tokens to SecureStore.
- Re-resolve active status and role for protected session/Bearer requests.
- Serve safe UID/display-name directory data from SQLite.
- Preserve revoked display names for attribution while excluding revoked users
  from active/assignable results.

Gate:

- Bootstrap, password/OIDC invitation completion, login, role/profile update,
  revocation, directory, and API-token flows work through SQLite.
- Revoked sessions and tokens lose authorization immediately on the next
  protected request.

### Phase 5 — remove users and credentials from the graph

Changes:

- Remove all `:user/*` and `:api-token/*` attributes from the fresh graph
  schema. Rewrite the prototype baseline directly; add no compatibility/purge
  migration.
- Remove user invitation/completion, role, profile, revoke, and API-token graph
  operations and resolvers.
- Convert event attribution, assets, tasks, comments, reactions, presence, and
  every other user ref to a scalar UID.
- Ensure server-resolved UID is authoritative for graph writes.
- Update `AUTH_SURFACE.edn` and `IDENTITY_SURFACE.edn`.

Gate:

- LSP/reference review finds no remaining graph user ref or account lifecycle
  operation.
- Account/token/invitation/profile mutations produce no graph event and no
  WebSocket broadcast.
- Graph snapshots/events contain no email, role, status, auth identity,
  password, invite, or API-token field.
- Attribution and assignment rendering still resolve through the SQLite
  directory.

### Phase 6 — structural guards and deployment packaging

Changes:

- Add `secret_surface.clj`, `SECRET_SURFACE.edn`, and CI coverage for
  credential-like graph schema/op fields.
- Remove the default host publication of Fluree port 8090.
- Add Docker and Helm persistent storage for the SQLite directory.
- Use one replica, `ReadWriteOnce`, and stop/start or Kubernetes `Recreate`
  deployment semantics.
- Document stop-then-copy backup, SMTP configuration, secret-file variables,
  and failed/pending invitation recovery.

Gate:

- Secret/auth/identity surface checks pass.
- Docker/Helm rendering shows persistent SQLite storage and no overlapping
  SQLite-owning replicas.
- Fluree 8090 is not host-accessible by default.
- Operator documentation is sufficient to configure SMTP without placing the
  SMTP password in source control.

## Verification matrix

| Risk | Required evidence |
|---|---|
| Secret broadcast | A second WebSocket client receives no account, invite, role/profile, or token mutation. |
| Graph persistence | Fresh graph schema/snapshot/event inspection contains no account or credential fields. |
| One-time invite | Concurrent consumers yield one successful account creation. |
| Authorization freshness | Revocation/role change affects the next protected request despite an existing session. |
| SQL ownership | Token/account mutations scope actor/owner inside SQL transactions. |
| Email secrecy | SQLite/log/metric inspection finds no plaintext invite URL/token; API never returns an email-invite URL. |
| Email failure semantics | Only classified transient failures retry; permanent/exhausted failure revokes and reports error. |
| Automatic migration | Fresh isolated startup applies migrations before HTTP; migration failure fails startup. |
| Deployment | Helm/Docker configuration provides one SQLite owner and persistent storage. |

Use repository verification rules:

- JVM-only changes: `scripts/verify-backend.sh`.
- Browser-reachable `.cljs`/`.cljc`: also run `scripts/preflight-check.sh`,
  `scripts/shadow-rebuild.sh`, an isolated backend, and
  `scripts/playwright-boot-check.mjs`.
- Run targeted Playwright coverage for invitation, login, directory, role,
  revocation, profile, and API-token interactions.
- Run Helm template/lint/unit verification for packaging changes.

A bespoke fault-injection test of Flyway internals is not included. Migration
correctness relies on Flyway's transaction, schema-history table, and checksum
validation rather than Athens maintaining a custom runner.

## Primary implementation surfaces

- `deps.edn`
- `src/clj/config.default.edn`
- new Flyway SQL under `resources/`
- new `athens.self-hosted.components.secure-store`
- new private SecureStore HugSQL resources/namespaces and public domain API
- `src/cljc/athens/common_db.cljc`
- `src/cljc/athens/common_events/graph/{atomic,schema}.cljc`
- `src/cljc/athens/common_events/resolver/atomic.cljc`
- `src/clj/athens/self_hosted/auth.clj`
- `src/clj/athens/self_hosted/web/{admin,auth,oidc,tokens,users,presence}.clj`
- `src/clj/athens/self_hosted/web/datascript.clj`
- `src/clj/athens/self_hosted/graph_api.clj`
- `src/clj/athens/self_hosted/components/{web}.clj`
- `src/clj/athens/self_hosted/core.clj`
- `AUTH_SURFACE.edn`, `IDENTITY_SURFACE.edn`, and new `SECRET_SURFACE.edn`
- `docker-compose.yml`
- `helm/athens/{values.yaml,templates/pvc.yaml,templates/deployment.yaml}`

Use LSP/reference tools before changing Clojure/ClojureScript user refs to
establish the complete JVM and browser call surface.

## Explicitly out of scope

- Importing or transforming existing account or graph data.
- Preserving the prototype user schema or graph operations.
- Rolling/zero-downtime migration, dual writes, or multiple SQLite-owning
  replicas.
- Distributed transactions between SQLite and Fluree; the approved split
  removes account lifecycle from Fluree.
- Password reset unless separately approved.
- SQLite online backup.
- Email-provider APIs, IMAP, and background/durable email delivery.
- Any fallback that reveals an email invitation URL.

## Approval checklist

- [x] Approve decisions D1–D18.
- [x] Approve phases 1–6 and their gates.
- [x] Approve the accepted SMTP duplicate-delivery limitation.
- [x] Approve the explicit out-of-scope list.

Once these are approved, no architectural or product decision remains for the
implementation to invent. Implementation may refine names and code placement
without changing the approved ownership, invariants, failure behavior, or
phase gates.
