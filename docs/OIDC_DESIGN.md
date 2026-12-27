# OIDC design

OIDC is an authentication method for SecureStore accounts; it does not create
or update graph entities.

An existing OIDC account is selected only by the exact `(issuer, subject)`
pair stored in SQLite. Email alone never selects an existing account and cannot
convert or take over a password account.

The owner of a password account can connect it:

1. Signed in, they enter their password at `POST /api/v1/auth/connect`. For ten
   minutes their session then asks for the connection.
2. They sign in at the provider. On callback Athens stores that `(issuer,
   subject)` in their account and removes the password hash. UID, role, email,
   and API tokens stay.

An identity that already has an account is refused, and nobody is signed in to
that other account. There is no way back to a password.

New OIDC accounts require a one-time invitation token:

1. The browser opens `/oidc/invite?invite-token=...`.
2. Athens stores the raw invitation token only in the signed session flow and
   redirects through the configured OIDC provider.
3. On callback, Athens fetches userinfo and requires `email_verified` to be
   exactly `true`.
4. SecureStore atomically claims the invitation and inserts the account. An
   email invitation must match its normalized bound email; a link invitation
   adopts the provider's verified email.
5. The raw token is removed from the session on success or rejection.

Issuer and subject are unique as a pair. OIDC accounts have no password hash,
and password accounts have no OIDC issuer or subject; SQLite enforces both
shapes. Account role always comes from the invitation. Subsequent login still
resolves live account status, so revocation takes effect immediately.

The `:oidc` application configuration supplies `:issuer`, `:client-id`,
`:client-secret` and, if the default `openid email profile` is not enough,
`:scopes`. The `OIDC` environment variable sets the same map as EDN, which keeps
the secret out of `CONFIG_EDN`. Athens reads the provider's discovery document
when someone first needs it, so it starts and runs without the provider; only
this way of signing in then fails.

Register `https://<your Athens>/oidc/callback` with the provider, and let the
client send its secret in the request body (`client_secret_post`). A proxy that
ends TLS must pass the `Host` header on and set `X-Forwarded-Proto: https`,
because Athens builds that address from them.

## Programs

The provider can also give a program access to Athens for an account that is connected to
it, as OAuth 2.1 and [RFC 9068](https://www.rfc-editor.org/rfc/rfc9068.html) describe. Athens
only checks that access, and gives out none itself. It is off until `:oidc` has a
`:resource`, the address that the access is for.

Athens takes an access token as a Bearer token when it is a JWT that

- a key of the provider signed,
- has the `:issuer` as `iss` and the `:resource` in `aud`,
- has not ended, give or take a minute, and
- has the scope `read` or `write`, which mean the same as for a token of Athens.

`sub` selects the account, exactly as for signing in. So the provider must give all its
clients the same `sub` for a person, and not one for each client (`pairwise`). No access of a program can change
accounts, invites, tokens or settings. When the account is revoked in Athens, the access
stops at once. When it is revoked at the provider, it stops when the token ends.

Athens keeps the provider's keys for five minutes. When the provider does not answer after
that, programs with its tokens get a 503 until it does. Sessions and tokens of Athens go on.

[AI agents](MCP.md) says how to set it up for an agent.

SMTP is independent: it delivers email invitations, while
OIDC proves the claimant's identity.
