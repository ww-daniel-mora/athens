# 19. The provider gives programs access, and Athens checks it

## Status

Accepted.

## Context

Some AI agents, like the Claude apps, cannot be given a token. They ask for access with OAuth
2.1. Something has to show the person a page to agree on, give out tokens and renew them.

## Decision

- Athens is a resource server in the words of OAuth, and never an authorization server. The
  OpenID Connect provider that people sign in with gives out the access.
- Any provider that follows the standards will do. Athens knows none by name.
- Athens checks each access token itself, with a library for JWTs, and turns it into what a
  token of Athens is: an account, and `read` or `write`.
- The MCP server checks nothing itself. It only publishes the document of RFC 9728, which
  tells an agent where to ask. It is the door of Athens for agents: both are one resource
  with one address, so passing the token on from one to the other keeps it where it belongs.
- Without a provider everything works with the tokens of Athens.

## Consequences

The provider decides which programs can get a token for Athens. Athens does not look at which
program it was given to.

Whether a second factor is needed, and for how long access lasts, is the business of the
provider.

An access token stays valid until its end, usually an hour, after it is taken back at the
provider. Revoking the account in Athens works at once.
