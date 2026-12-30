# 32. A directory can say who has an account

Date: 2026-12-30

## Status

Accepted. Where a directory is connected, it replaces points of two decisions:

- [ADR 29](0029-the-provider-can-decide-who-has-an-account.md): that an account is made at the
  first sign-in, and that someone who is removed at the provider stays signed in.
- [ADR 31](0031-groups-of-the-provider-open-graphs.md): that groups are read at a sign-in, and
  count for seven days.

## Context

Companies keep their people in a directory, such as Okta or Microsoft Entra. Whoever leaves has
to lose access to everything at once, without someone remembering each program.

OpenID Connect cannot do that. A provider says something only when a person signs in, and who has
left does not sign in. The standard for it is SCIM 2.0 (RFC 7643 and RFC 7644): the directory
calls each program when something changes.

## Decision

- Athens answers SCIM at `/scim/v2`, for people and groups. It is off until the configuration has
  a token. There is one directory for each Athens.
- The protocol comes from a library, the
  [SCIM SDK](https://github.com/Captain-P-Goldfish/SCIM-SDK) (BSD-3-Clause). It knows the filters
  and changes of SCIM, and where Entra departs from the standard. Athens gives it functions that
  read and write accounts and groups. `lib/scim` is the only code that knows the library.
- SCIM does not sign anyone in. That stays with OpenID Connect. The two meet at the first
  sign-in, by the id that the directory has for the person, or else by a verified email address.
- The directory sees every account. An account that was there before is taken over when the
  directory adds its email address. Otherwise the people who tried Athens first would be the ones
  that nobody can remove.
- Someone who is not active loses their sessions, tokens and connections at once, and gets
  the same account back later. Someone who is deleted loses the account for good. What they
  wrote stays, as it belongs to the graph.
- What the directory says about names, addresses and groups counts. What the provider of single
  sign-on says about them does not.
- The first account is still made with the setup token. The directory cannot remove the last
  administrator who has the role in Athens itself. So a wrong setting at the directory cannot lock
  everyone out.
- Athens keeps the name, the email address and the ids of a person. It does not read phone numbers,
  departments and the rest, so it never has to protect them.

## Consequences

The token can take accounts away and put people in the group of the administrators. It is as
sensitive as the password of an administrator.

A change of a name also renames a page in each graph of the person. When Fluree does not answer,
the name changes with the next change or sign-in, and everything else changes at once.

The library works on all people or groups in memory for a list or a filter. That suits
some thousands of people.

The library decides the type of its handlers by a generic superclass, which Clojure cannot write.
`lib/scim` makes that class when Athens starts.
