# Authentication and authorization design

Athens keeps identity state and collaborative graph state in separate stores.
SQLite SecureStore is authoritative for accounts, roles, status, password and
OIDC credentials, invitations, and personal access tokens. The op log and DataScript
contains collaborative content only; content attribution is an immutable
scalar user UID such as `:event/user "7ce..."` or
`:asset/uploader "7ce..."`. There are no user entities in the graph.

## Trust boundaries

A cookie session contains a user UID and presentation claims, but every
protected request resolves that UID against SecureStore again. A revoked
account therefore loses access immediately. Bearer tokens are hashed and
resolved through the same live account check. So are the access tokens that an OIDC
provider gives to programs, once their signature is checked: see
[OIDC design](OIDC_DESIGN.md#programs). Client-provided presence data,
operation arguments, email addresses, roles, and cached session details are
never authorization truth.

All account-sensitive writes are functions of the libraries in
`athens.features` (see [SecureStore](SECURE_STORE.md)). Handlers pass them the
store and never run SQL themselves. Role changes, revocation,
invitation claims, and token revocation combine authorization and mutation in
one SQLite write transaction. The database enforces uniqueness, credential
shape, status/timestamp agreement, foreign keys, and invitation shape.

The first account is created through `POST /api/v1/auth/bootstrap`, gated by the
process bootstrap token or configured `:bootstrap-token`. Bootstrap closes
forever once any account exists. Accounts are tombstoned rather than deleted;
UIDs are never reused. The final active administrator cannot be revoked or
demoted.

## Invitations

Administrators explicitly create either:

- a link invitation, unbound to email, whose raw URL appears in exactly one
  successful creation response; or
- an email invitation, bound to a normalized email and sent by Athens over
  SMTP. Its raw URL never appears in any API response.

Both modes use high-entropy, one-time tokens. Only SHA-256 token hashes are
stored. Claiming begins with a conditional `UPDATE ... RETURNING`; claiming,
account insertion, and consumption commit or roll back together. A link
claimant supplies an email. An email claimant must match the bound email; OIDC
claims additionally require the provider's verified-email assertion.

Every invitation is for one graph, which its maker owns. The new account is in that graph
only. The API refuses an invitation that does not name its graph.

Without an invitation, an account is made only when the configuration lets everyone at the
OIDC provider sign up. That account joins the first graph: see [OIDC design](OIDC_DESIGN.md#signing-up).

SMTP delivery uses classified, request-local exponential retries. A permanent
or exhausted transport failure marks the invitation failed and revoked.
Unexpected application exceptions remain exceptional and leave a visible
pending invitation for diagnosis; they are not turned into a fallback link.
Resend revokes the old invitation and creates a fresh token.

## Sessions and credentials

Passwords are stored as Argon2id hashes. Personal access tokens contain 32
random bytes, are returned once, and are stored only as SHA-256 hashes plus a
short display prefix. Token list/revoke SQL includes the owning user UID in its
predicate. Revoking an account revokes all of its active tokens in the same
transaction.

Sessions live in the SecureStore and end 30 days after login, or at logout.
With [groups](OIDC_DESIGN.md#groups), those of single sign-on end after 7 days.
They survive a restart. The cookie holds a random token and the database only
its hash. Signing in always starts a new session, and a visitor who is not
signed in has none. A session holds no credentials and cannot override live
role or status.

Password attempts are limited per email: ten, then one every 30 seconds.

## Graph authorization

Only graph-content operations are accepted by the graph event vocabulary.
Account, invitation, and API-token operations cannot enter the op log. The server
stamps the authenticated scalar UID onto accepted events. Comment edits and
reaction mutations compare scalar attribution to the live authenticated UID.

`AUTH_SURFACE.edn` classifies every HTTP route. `IDENTITY_SURFACE.edn` reviews
identity-shaped graph-operation arguments. `SECRET_SURFACE.edn` fails CI if an
account- or credential-shaped field enters the graph schema or operation
arguments without an explicit non-secret classification.

Who is in a graph, and what agents may do there, is in the SecureStore. The live role is
looked up for every request and every event, as [ADR 26](adr/0026-owners-decide-who-and-what-is-in-a-graph.md) says.

## In the browser

`athens.features.session` holds what the server said about who is here, and
`athens.features.login` logs in and out and draws your card in Settings.
`athens.features.members`, `athens.features.my-tokens` and
`athens.features.server-settings` draw the other cards about accounts and this
Athens. Each card shows its own failures.

Operational configuration and backup details are in
[`SECURE_STORE.md`](SECURE_STORE.md).
