# Security

## Reporting a problem

Report a vulnerability privately with GitHub's **Report a vulnerability**
button on the repository's Security tab, not in a public issue.

## What is protected

One Athens server holds one graph, shared by everyone with an account on it.
Any active member can read and edit all of it. The boundary is therefore the
account: someone without one gets nothing, and someone whose account is revoked
loses access at once, including connections that are already open.

Two things belong to a person inside the graph: only its author may change a
comment, and nobody may add or remove a reaction in someone else's name. The
server decides both.

There are no private pages yet. Do not build anything that suggests there are.

## Rules

Each rule names what enforces it. A rule without a check is a wish: add the
check with the rule.

1. **Security data never enters the graph.** Accounts, roles, credentials,
   invitations, tokens and sessions live in the SecureStore (SQLite). The graph
   and its event log go to every client and are kept forever. An earlier version
   of Athens put them there. *Checked by* `identity_surface_test.clj` and
   `secret_surface_test.clj`, which fail when such a field appears in the graph
   schema or in an operation's arguments.
2. **The server decides who someone is and what they may do.** A uid, name or
   role sent by a client is ignored. Every request and every event looks the
   account up again. *Checked by* `web/datascript_test.clj`,
   `web/presence_test.clj`.
3. **Every way in has the same checks.** The WebSocket and the HTTP API both
   go through `web.datascript/exec!`, and an operation inside a composite is
   checked like one sent alone. *Checked by* `web/datascript_test.clj`.
4. **A check and what it allows happen under one lock or in one transaction**,
   on the same data. *Checked by* `web/live_connection_test.clj`.
5. **Store a hash where a hash will do.** Passwords are Argon2id. Session,
   invitation and access tokens are random and stored as SHA-256. *Checked by*
   `secure_store_test.clj`, `web/live_connection_test.clj`.
6. **Logs, metrics and traces hold no graph text and no secrets.** Log ids,
   types and counts. People who read logs are not necessarily people with an
   account. *Checked by* `config_test.clj`, `tracing_test.clj`.
7. **The browser is told what to refuse.** Scripts run only from Athens itself,
   other sites cannot open a socket or send a change as the user, embedded
   pages are sandboxed, and uploads are never served as something that runs.
   *Checked by* `web/live_connection_test.clj`, `assets_test.clj`,
   `release-build.spec.ts`.
8. **Secrets reach a deployment as Kubernetes Secrets**, never as chart values,
   and never through the image. *Checked by* the chart's unit tests.

## Known limits

- Login attempts are limited per email, so someone can slow down another
  person's login by guessing. Their open sessions are not affected.
- The first administrator needs a one-time token. If none is configured, the
  server prints it to its log until the first account exists.
- The published image runs as root unless told otherwise; the Helm chart runs
  it as an ordinary user with a read-only file system.

How accounts, invitations and sessions work is in
[docs/AUTH_DESIGN.md](docs/AUTH_DESIGN.md); the store itself is in
[docs/SECURE_STORE.md](docs/SECURE_STORE.md).
