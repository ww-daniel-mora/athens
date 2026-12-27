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
  The history and the graph in Fluree can therefore not differ. `athens.self-hosted.triples`
  says how a datom is written, `athens.self-hosted.op-log` how an event is.
- The transaction also names the pages that the event changed. That makes the history
  of a page one query. The page as it was after an event is read from Fluree as of
  that transaction.
- The transaction only applies when the log is where this server left it and does
  not have the event. Nothing is applied or sent to anyone before that.
- Every event first asks where the log is. What the log has and the graph in memory
  lacks is applied and sent out before the event is looked at. So an event can be
  sent again as often as it takes, and is saved once.
- An edit that Fluree did not save, for whatever reason, is not rejected: it may be
  saved, or can be later. The browser keeps it, connects again and sends it again.
  Only one that is too large for Fluree is rejected.
- A log that was not filled to the end, by an import or a first start that stopped,
  cannot be opened.
- DataScript is the graph in memory, which edits are checked against and what
  clients are sent is made from. A snapshot of it on disk makes a start quicker. Both can be rebuilt.
- Athens has no second store to fall back on. Without Fluree it takes no edits. It
  reports that it is not ready when Fluree does not answer questions.
- The token that Athens uses names no user. Athens decides who may do what
  (`SECURITY.md`), and accounts, credentials and roles stay in the SecureStore.

## Consequences

An installation has a second server to run, monitor and back up. `athens-cli save`
writes the events to a text file, and `athens-cli load` makes a ledger from
one and compares the result with what the events make.

An edit waits for Fluree, 3 to 10 ms on one machine. Fluree 5 is new, and its next
versions can change how it is called; `athens.self-hosted.fluree` is the only code
that calls it.

The history of a page is complete for a ledger that has the names of the changed pages
and a few lasting facts (`triples/lasting`) from its start. A ledger without them gets
both by `athens-cli save` and `athens-cli load` into a new one.
