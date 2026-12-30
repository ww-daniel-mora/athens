# 30. Groups of the provider open graphs

Date: 2026-12-30

## Status

Accepted. Where groups are used, it replaces two points of
[ADR 29](0029-the-provider-can-decide-who-has-an-account.md): that Athens reads no groups from
the provider, and how long someone stays signed in after they were removed there.

## Context

An owner adds people to a graph one by one. Whoever already keeps people in groups at an OpenID
Connect provider does that work twice, and has to remember to undo it twice.

A provider says what groups someone is in only when they sign in. It does not tell Athens when
that changes.

## Decision

- The setting `:groups-claim` in `:oidc` names the claim that lists the groups. Without it,
  nothing changes. Athens knows no provider by name.
- The owner of a graph lets a group in. The configuration does not map groups to graphs,
  because [owners decide](0026-owners-decide-who-and-what-is-in-a-graph.md) who is in a graph.
- An owner can only name a group that they are in themselves. Otherwise they could find out
  what groups there are. An administrator who owns the graph can name any group.
- People of a group are members, never owners. An owner is added by hand, so a change at the
  provider cannot leave a graph without one.
- Who is in through a group is worked out each time. It is not copied to the list of members.
- `:join-first-graph? false` keeps new accounts out of the first graph. Otherwise the only way
  to let a group into one graph would also open the first one to it. Any value other than
  `true` keeps them out, so a mistake does not open it.
- Groups count for seven days, and so does the session that brought them. The browser then
  goes to the provider by itself, once, and comes back to the same place.
- `:admin-group` makes the people of one group administrators. They do not count as the last
  administrator, whom Athens never removes.

## Consequences

Someone who leaves a group can keep its graphs for up to seven days. Taking the group out of
the graph, or revoking the account, works at once.

An owner cannot take one person of a group out of the graph while the group is in.

Agents of someone who is in a graph through a group can do nothing there until that person
allows it. The first graph is the exception, as it is for everyone.

When several tabs are open as a session ends, one goes to the provider. The others show the
login page until they are loaded again.

A group that gets another name at the provider is another group. The owner has to add it again.
