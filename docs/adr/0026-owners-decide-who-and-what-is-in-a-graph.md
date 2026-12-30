# 26. Owners decide who and what is in a graph

Date: 2026-12-29

## Status

Accepted.

## Context

A graph besides the first one had only its maker in it, and access tokens did not reach it. To
share it, someone has to let others in, and it has to be clear who that is.

Administrators look after the server: accounts, invites and disk space. They need to know which
graphs there are. That is not a reason to read them.

An AI agent acts for one person. Whether that person wants it in a graph is another question
than whether others may be there.

## Decision

- The owners of a graph add and remove people, and make others owners. A graph with owners
  always keeps one. Anyone can leave.
- An owner adds a person by the email address of their account. There is no list of accounts to
  choose from. Someone without an account needs an invite, which only an administrator can
  make. Every invite names its graph, which the administrator must own, and the new account is
  in that graph only.
- An administrator sees the name, the color, the owners and the number of blocks of every graph,
  and cannot open it. They can name an owner for a graph that has none, and only someone who is
  in it.
- Each person says for each graph what agents may do there for them: nothing, read, or read
  and write. A new graph starts with nothing. A token does the lesser of what it was made
  for and what the graph allows.
- The MCP server does nothing when several graphs are open to an agent and it names none. It
  answers with the choices.

## Consequences

An owner can find out whether an address has an account on the server.

An agent of someone else in the graph can read what you write there. The switches are about your own
agents only.

A graph that nobody is in any more, because every account in it was revoked, cannot be opened by
anyone. Its ledger stays on the disk.

The switch is about all agents of a person at once. A token for one graph only would need a
choice when it is made.
