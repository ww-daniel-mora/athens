# 29. The provider can decide who has an account

Date: 2026-12-30

## Status

Accepted.

## Context

A new account needs an invitation. Someone who keeps a list of people at an OpenID Connect
provider has to let each of them in twice: there, and in Athens.

Athens has to work without a provider, and with any provider. Providers name groups in
different ways.

## Decision

- A setting, `:allow-sign-up?` in `:oidc`, makes an account for everyone that the provider
  lets in. It is off by default.
- The first graph is the shared graph of the server. A new account joins it as a member, and
  can read and write there. Every server has exactly one, so there is no other setting.
- Everyone else's graphs stay closed. Their owners decide who is in them, as
  [ADR 26](0026-owners-decide-who-and-what-is-in-a-graph.md) says. The owner of the first graph
  can take people out, and signing in again does not bring them back.
- Where this is on, the page for adding people offers no invitation. It says that the person
  gets an account when they first sign in.
- The provider also decides the name and the email address of an account with single sign-on.
  Each sign-in takes them over, the address when it is verified and free. That name cannot be
  changed in Athens.
- A graph finds what belongs to a person by the page with their name. That page gets the new
  name first, in each of their graphs, and also when someone changes their name in Athens. When
  this fails, the person keeps the old name until the next sign-in.
- Athens reads no groups or roles from the provider.
- Removing an account in Athens is stronger than the provider: that person cannot sign up
  again with the same identity or address.

## Consequences

Whoever turns this on shares everything in the first graph with everyone at the provider.
Private notes belong in another graph.

With a provider that anyone can register at, anyone can do that, make graphs and use the
services for dictation and text.

Removing someone at the provider does not end their session in Athens, which lasts up to 30
days.
