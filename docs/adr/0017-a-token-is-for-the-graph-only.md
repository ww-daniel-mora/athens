# 17. A token is for the graph only

## Status

Accepted. Changes what [3](0003-unified-api-v1-root-with-dual-authentication.md) says
about tokens: a session can do more than a token.

## Context

A token could do all that its account can. One of an admin could invite people, take
away accounts and make more tokens. People give tokens to programs and to AI agents,
which read text that others wrote and can be led astray by it.

## Decision

- A token can read, or read and write. Whoever makes it says which.
- What it reads and writes is the graph and its files. No token can change accounts,
  invites, tokens or settings, whatever the role of the account. That takes a session.
- Each route says in its `:access` what a token needs. A route that says nothing refuses
  every token, so a new one is closed until someone opens it.
- `:read` and `:write` are the names for any other credential of a program, too.

## Consequences

Tokens from before this can read and write the graph, and no longer manage accounts.

A token still reads the whole graph, as every member does.
