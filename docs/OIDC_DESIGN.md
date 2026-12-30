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

Unless [people may sign up](#signing-up), a new OIDC account requires a one-time
invitation token:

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
shapes. The role of an invited account comes from the invitation. Subsequent login still
resolves live account status, so revocation takes effect immediately.

## Signing up

With `:allow-sign-up? true` in `:oidc`, Athens makes an account for everyone that the
provider lets in, without an invitation. **Everyone whom
the provider lets in can then read and write in the first graph.** Only the value `true`
turns it on.

- The provider must say that the email address is verified. Owners find people by their
  address, so nobody may claim that of someone else.
- The account is a member of Athens and of the first graph, the one that every server has.
  With `:join-first-graph? false` it is not in the first graph.
  It is in no other graph until an owner adds it or lets in one of its groups. Like every account, it can make graphs of
  its own.
- An owner can take someone out of the first graph. Signing in again does not bring them
  back.
- Groups of the provider open graphs only as [below](#groups).
- The page for adding people to a graph offers no invitation. The API still makes them.
- An address or an identity that an account has is refused. So someone who was removed in
  Athens cannot sign up again with either of them.
- An invitation that does not work is still refused.
- Nobody can sign up before the first account exists. That one is an administrator and
  needs the setup token.

At each sign-in, signed up or invited, the account takes over the email address of the provider,
when that is verified and no other account has it. It also takes over the name, and
`self-hosted.renaming` renames the page of the person in each of their graphs first. A sign-in
never fails because of either.

Removing someone at the provider does not end their session in Athens. Remove them in Athens
too.

## Groups

With `:groups-claim` in `:oidc`, the provider says at each sign-in what groups someone is in,
in the userinfo under that name. Athens keeps the names for seven days. The next sign-in
replaces them, and a sign-in without any leaves the account in none.

- An owner lets a group into a graph. Everyone in it is a member of the graph.
- An owner can name only groups that they are in themselves. An administrator who owns the
  graph can name any. With a directory, they choose it from a list of all its groups.
- Who is in a graph through a group is worked out at each request. It is never copied, so
  nothing is left when the group ends.
- An owner is always in the graph by hand. Losing a group takes no graph away from its owner.
- `:admin-group` names one group whose people are administrators. The last administrator that
  Athens protects is one that was made in Athens.
- A session that starts with groups ends after seven days. The browser then goes to the
  provider once by itself. The server closes what is open within a minute after the groups or
  the session ended.

Without `:groups-claim`, Athens forgets all groups when it starts, and sessions last 30 days.

## Configuration

The `:oidc` application configuration supplies `:issuer`, `:client-id`,
`:client-secret` and, if the default `openid email profile` is not enough,
`:scopes`. `:groups-claim` and `:admin-group` are about [groups](#groups). The `OIDC` environment variable sets the same map as EDN, which keeps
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
