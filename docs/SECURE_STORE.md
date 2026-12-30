# SecureStore operations

SecureStore is the single SQLite owner for accounts, profile names, roles,
status, credentials, invitations, personal access tokens, email-delivery
state, and the graphs with the people in each. The default file is
`/srv/athens/secure-store/athens.sqlite`.

In the code, these libraries share the one file:

- `athens.features.accounts.core`: accounts
- `athens.features.api-tokens.core`: API tokens
- `athens.features.graph-access.core`: the graphs and the people in each
- `athens.features.membership.core`: the first account, invitations, and taking
  an account away
- `athens.features.provider-groups.core`: the groups that people are in
- `athens.features.provisioning.core`: the people and groups of a directory
- `athens.features.instance-settings.core`: the parts that are switched on
- `athens.features.sign-in.core`: sessions

## Startup and migrations

Flyway Community validates applied checksums and automatically runs pending
versioned migrations before the HTTP server starts. Startup fails on migration
or validation error; there is no repair, baseline, clean, compatibility, or
fallback schema path. Add schema changes as immutable
`resources/db/migration/V###__description.sql` files.

SQLite connections enable foreign keys, WAL, a bounded busy timeout, and
IMMEDIATE write transactions. Exactly one Athens process may own the file. The
Helm chart fixes the deployment at one replica with `Recreate` and requires a
persistent SecureStore volume. Docker Compose mounts
`./athens-data/secure-store`.

Downtime is accepted. For the initial backup procedure, stop Athens, copy the
entire secure-store directory (including any `-wal`/`-shm` files that remain),
then restart. Do not copy a live database. Restore only while Athens is
stopped.

## SMTP configuration

Email invitations are enabled only when `ATHENS_SMTP_ADDRESS` is set. Link
invitations continue to work when SMTP is disabled.

| Variable | Default | Purpose |
|---|---:|---|
| `ATHENS_PUBLIC_URL` | required with SMTP | External HTTPS origin for invite URLs. |
| `ATHENS_SMTP_ADDRESS` | disabled | `smtp://`, `smtps://`, or `submissions://` endpoint. |
| `ATHENS_SMTP_SENDER` | required with SMTP | RFC mailbox used as `From`. |
| `ATHENS_SMTP_USERNAME` | none | Optional authentication username. |
| `ATHENS_SMTP_PASSWORD` | none | Optional direct password. |
| `ATHENS_SMTP_PASSWORD_FILE` | preferred | Password file; mutually exclusive with the direct password. |
| `ATHENS_SMTP_REQUIRE_TLS` | `true` | Require implicit TLS or successful STARTTLS. |
| `ATHENS_SMTP_STARTTLS` | `true` | Enable STARTTLS for plain SMTP endpoints. |
| `ATHENS_SMTP_TIMEOUT_MS` | `5000` | Connect/read/write timeout per attempt. |
| `ATHENS_SMTP_MAX_ATTEMPTS` | `3` | Total attempts for classified transient failures. |
| `ATHENS_SMTP_RETRY_INITIAL_MS` | `250` | Initial exponential backoff with jitter. |

Username and password must be configured together. Partial or inconsistent
configuration fails startup. The JVM trust store verifies server certificates;
there is no skip-verification option and startup does not probe the SMTP
server.

SMTP authentication failures, malformed messages, and permanent SMTP failures
are not retried. Network failures and SMTP 4xx responses are retried within a
deterministic request deadline derived from the attempt, I/O-timeout, and
backoff caps. Metrics record only bounded status/error labels; logs and labels
must never contain addresses, UIDs, token material, hashes, prefixes, or URLs.

## Invitation behavior

Invitations expire after seven days by default (`:secure-store
:invite-ttl-days`). A link invitation returns its raw URL once. An email
invitation never returns the URL. A failed send revokes the token. An invitation
still works when its maker is removed or becomes a member. If the
process dies while a send is pending, an administrator uses resend, which
revokes the old row and creates a new token.

SMTP acceptance is the delivery-success boundary. A stable `Message-ID`
reduces duplicates, but SMTP cannot guarantee exactly-once delivery when the
server accepts a message and its response is lost.

## Health and observability

`/health-check` includes a SecureStore query. Because HTTP starts only after
migration, a migration failure is visible as process startup failure. The Helm
chart's readiness probe uses it. Prometheus counters cover
invitation delivery outcomes and retry attempts with non-sensitive labels.

