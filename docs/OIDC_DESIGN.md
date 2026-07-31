# OIDC support (scoping only — not implemented this pass)

> Written 2026-07-31. **Superseded by
> [`docs/AUTH_DESIGN.md`](./AUTH_DESIGN.md)** (same day) — OIDC turned out
> to be one of two auth methods feeding a bigger, necessary piece (real user
> accounts, admin roles, an invite flow), not a standalone feature. Kept for
> the OIDC-specific research (library choice, flow details), which the
> newer doc carries forward rather than repeats. Read `AUTH_DESIGN.md`
> first.

## Current state (confirmed by reading the code, not assumed)

Athens' entire self-hosted auth model, both HTTP and WebSocket, is **one
shared secret**, checked for equality:

- HTTP: `web/api.clj`'s `authenticated?` — HTTP Basic Auth
  (`ring-basic-authentication`), username required and non-blank (but
  arbitrary — no real identity), password compared against a single
  `:password` value from `CONFIG_EDN`. Only guards the feature-flagged
  `/api/path/*` routes, off by default.
- WebSocket: `web/presence.clj`'s `hello-handler` — the client's
  `:presence/hello` event carries a `username` (freeform, client-chosen) and
  a `password`, compared against the same config `:password`. If the
  server has no password configured (`str/blank? server-password`), **any**
  password is accepted.

There is no user-account concept anywhere — `username` is a display label a
client picks for itself, not a verified identity. Once connected, every
client has full read/write access to the one graph; there's no per-user
permission model to layer OIDC *authorization* onto, only *authentication*.

**A real, current gap found while researching this**: this session's earlier
Electron-removal pass simplified `athens.boot` to always auto-connect with
an empty password (`self-hosted-web-default-db` hardcodes `""`), and deleted
the connection wizard that used to be the only UI for entering a password.
The *only* way to reach a self-hosted instance that has a non-blank
`:password` configured today is a pre-shared `?graph=...&graph-password=...`
link (`router.cljs`'s `consume-graph-params`) — there is no longer a normal
"enter password to log in" screen. This is worth fixing regardless of OIDC,
but it also strengthens the case for OIDC as the *real* fix rather than
re-adding a password-prompt UI: a proper login flow is needed either way,
and OIDC gets a login flow "for free" as a byproduct of solving it.

## Goal and scope boundary

Let a self-hosted deployment authenticate against an external identity
provider (Google Workspace, GitHub, Okta, Keycloak, Authentik, or any
standards-compliant OIDC issuer) instead of — or in addition to — the shared
password, so a team can share one Athens graph without sharing one secret
and losing per-person audit trail.

**Scope: authentication only, not authorization.** Matches the existing
trust model exactly — anyone who successfully authenticates (today: knows
the password; with OIDC: is a valid user of the configured IdP, optionally
restricted to a group/domain via the IdP's own config) gets full read/write
access to the graph, same as everyone does today. Building per-user
permissions (who can read vs. write, per-page ACLs, etc.) is a materially
different, larger project and explicitly out of scope here — OIDC just
changes *how you prove who you are*, not what you can do once you have.
`username` becomes the IdP's verified name/email instead of a client-chosen
label, which is the concrete, useful thing this actually buys (real
identity in presence indicators and any future audit log), not new access
control.

**Opt-in, not a replacement.** The shared-password model stays as the
zero-config default — most self-hosters are a single person or a small
group with no IdP to point at, and forcing OIDC would be a regression for
them. OIDC is a new, separately-configured mode (`:oidc {...}` present in
config = enabled), matching the existing `:feature-flags {:api true}`
precedent for opt-in backend features.

## Research: the standard pattern, and what a lean implementation looks like

The standard OIDC integration for a server-rendered/SPA web app is the
**authorization code flow**: redirect the browser to the IdP's authorize
endpoint, the IdP redirects back with a code, the backend exchanges the code
for tokens server-side (client secret never touches the browser), then
either verifies the returned ID token's JWT signature (via the IdP's JWKS
endpoint) or calls the IdP's `userinfo` endpoint with the access token to
get identity claims (`sub`, `email`, `name`).

Real self-hosted apps in Athens' rough weight class use the **simpler of
those two** identity-verification options: [Outline (a self-hosted team
wiki) configures OIDC via explicit `OIDC_CLIENT_ID`/`OIDC_AUTH_URI`/
`OIDC_TOKEN_URI`/`OIDC_USERINFO_URI` env vars](https://wenkdth.org/posts/keycloak-outline-setup/)
and calls the userinfo endpoint rather than verifying the ID token JWT
itself — no JWKS/JWT-verification library needed at all. BookStack supports
OIDC the same way, as one option alongside SAML2/LDAP. This is a real,
proven simplification worth following rather than building full JWT
verification for a first pass.

### Clojure library confirmed for the client-side flow

**[`ring-oauth2`](https://github.com/weavejester/ring-oauth2)** (weavejester,
current on Clojars at `0.3.0`) is real, maintained Ring middleware for
exactly the authorization-code flow, confirmed from the actual README:
`ring.middleware.oauth2/wrap-oauth2` takes a Ring handler plus a map of
named profiles (`:authorize-uri`, `:access-token-uri`, `:client-id`,
`:client-secret`, `:scopes`, `:launch-uri`, `:redirect-uri`,
`:landing-uri`), supports `:pkce?` (Proof Key for Code Exchange, the current
security best practice for public/confidential clients alike), and lands
the resulting access token at `:oauth2/access-tokens` on the request map
after a successful round-trip. It requires `ring.middleware.params` before
it in the stack, and session/cookie support to carry state across the
redirect. It's OAuth2-only — no ID-token/userinfo handling — which is fine,
since the userinfo-endpoint approach above is what's being recommended
anyway.

### Confirmed: no new dependencies needed beyond `ring-oauth2` itself

- **Session middleware**: `ring.middleware.session` (cookie/memory stores)
  ships inside `ring/ring-core`, already a dependency (confirmed present in
  the `ring-core-1.9.5.jar` on this machine) — no new dependency.
- **Calling the userinfo endpoint**: `org.httpkit.client` ships inside
  `http-kit`, already a dependency (the same library the whole backend's web
  server is already built on) — no new HTTP client dependency either.

So the actual new surface is one library (`ring-oauth2`) plus real
integration work, not a pile of new dependencies.

### Discovery vs. manual endpoint config

Outline/BookStack ask the operator to paste 3-4 explicit URIs
(`OIDC_AUTH_URI`, `OIDC_TOKEN_URI`, `OIDC_USERINFO_URI`). OIDC has a
standard discovery document at `{issuer}/.well-known/openid-configuration`
that returns all of these (plus `jwks_uri`, scopes supported, etc.) as JSON.
Since Athens' backend already does startup-time network IO (connecting to
Fluree), fetching this once at `:oidc` component start and deriving the
`ring-oauth2` profile map from it is a clean improvement over the
manual-URI pattern — the operator configures one `:issuer` URL plus
`:client-id`/`:client-secret`, not four separate endpoints to copy
correctly.

## Proposed architecture

- **Config**: a new `:oidc` map in `CONFIG_EDN` — `{:issuer "https://..."
  :client-id "..." :client-secret "..." :scopes ["openid" "email"
  "profile"]}`. Absent (the default) = OIDC disabled, current shared-password
  behavior unchanged.
- **New `:oidc` component**: on start, if `:oidc` config is present, fetches
  the discovery document, builds the `ring-oauth2` profile map from it,
  registers `/oidc/login` (`:launch-uri`) and `/oidc/callback`
  (`:redirect-uri`) routes via `wrap-oauth2`. On successful callback, calls
  the discovered `userinfo_endpoint` with the access token, extracts
  `sub`/`email`/`name`, and stores the verified identity in the HTTP
  session (via `ring.middleware.session`) — this is the point where "OAuth2
  access token" becomes "Athens knows who you are."
- **WebSocket handshake change**: `web/presence.clj`'s `hello-handler`
  currently trusts a client-supplied `username`+`password` pair. With
  `:oidc` enabled, it instead needs to read the *already-established* HTTP
  session (available at WS-upgrade time, since the upgrade request carries
  the same cookies as the page that requested it) and use the session's
  verified identity as `username`, ignoring whatever the client claims in
  `:presence/hello` — the whole point is the server no longer trusts the
  client's self-reported name. This is a real, non-trivial change to
  `web.clj`'s `make-websocket-handler`/`close-handler` path (needs access to
  the Ring `request` at upgrade time, which the current
  `http/as-channel`-based handler doesn't thread through today) and to
  `presence.clj` (branch on whether OIDC is configured).
- **Frontend boot-flow change**: `athens.boot`'s `:boot` event (simplified
  in this session's Electron-removal pass to always auto-connect
  unconditionally) needs a new gate: if OIDC is enabled and there's no valid
  session yet, redirect the browser to `/oidc/login` *before* attempting to
  connect at all, and land back at `/` (or the original deep link) after
  `/oidc/callback` completes. **This is the biggest interaction with the
  boot simplification just shipped** — worth flagging explicitly since it
  reintroduces a real pre-connect step into a flow that was deliberately
  made unconditional. The frontend needs a cheap, unauthenticated way to
  know whether OIDC is enabled before deciding whether to redirect (e.g. a
  `GET /oidc/enabled` probe, or baking the flag into the served
  `index.html`).

## Deliverable this pass

This document only. Not implemented — deferred, same as the MCP server
design. Revisit both when there's a concrete deployment that actually needs
either (a team wanting SSO for OIDC, or a concrete AI-integration use case
for MCP).
