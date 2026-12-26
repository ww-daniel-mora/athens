# 10. Fluree is the store of the graph

Date: 2026-12-26

## Status

Accepted. Replaces the SQLite op log of [9](0009-sqlite-op-log.md).

## Context

Athens needs the graph as it was at any moment, queries over that, more than one
graph on a server, and later clients that load pages instead of the whole graph.
A log of events in SQLite gives none of these: each would be built on top of it, as
a second copy of the graph that has to be kept in step. Fluree 5 has them, and is
one server that needs neither a coordinator nor much memory.

## Decision

- Fluree is the only store of the graph. One ledger holds one graph.
- One transaction writes an event, its number, and the triples that it changed.
  The history and the graph can therefore not differ. `athens.self-hosted.triples`
  says how a datom is written, `athens.self-hosted.op-log` how an event is.
- The transaction only applies when the log is where this server left it and does
  not have the event. Nothing is applied or sent to anyone before that.
- When a write gets no answer, the sender is told that it failed. The graph in memory
  follows the log: the next event first applies what the log has and the graph
  lacks.
- DataScript is the graph in memory, which edits are checked against and clients
  are sent. A snapshot of it on disk makes a start quicker. Both can be rebuilt.
- Athens has no second store to fall back on. Without Fluree it takes no edits and
  reports that it is not ready.
- The token that Athens uses names no user. Athens decides who may do what
  (`SECURITY.md`), and accounts, credentials and roles stay in the SecureStore.

## Consequences

An installation has a second server to run, monitor and back up. `athens-cli save`
writes the events to a text file, and `athens-cli load` fills an empty ledger from
one and compares the result with what the events make.

An edit waits for Fluree, 3 to 10 ms on one machine. Fluree 5 is new, and its next
versions can change how it is called; `athens.self-hosted.fluree` is the only code
that calls it.
