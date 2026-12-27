# 13. The server tells clients what changed

Date: 2026-12-27

## Status

Accepted. Replaces the way clients got the graph and each other's edits in
`doc/adr/0020-rollback-optimizations.md`.

## Context

A client got every datom of the graph, and after that each edit as an operation. It
applied all of them itself, so it had to have the whole graph, with its past, and to
work out exactly what the server worked out. A client that has only some of the pages
cannot do that.

## Decision

- The server applies an edit and sends what is different afterwards, as records: one flat
  map for each block and page (`athens.features.records.core`). A record says all that
  there is to know of its block now, and nothing of its past.
- A client keeps the edits that the server has not answered for on top of the graph of
  the server (`athens.features.own-edits.core`). A change from the server goes under
  them: they are taken back, the graph gets the change, and they are made again.
- What a change says is what counts. A client never works out what others did.
- The server keeps the last 1,000 changes in memory, or fewer when they have more than
  20,000 records between them (`athens.self-hosted.changes`). A client that missed more,
  or was away since before a restart, gets the whole graph again.
- A client says which protocol it knows (`common-events/protocol`). A tab from an older
  version is refused, because it would go on without seeing what others write.
- What needs the past asks the server: the history of a page, and which blocks were
  edited on a day.

## Consequences

The first load of a graph is smaller the more its blocks were edited: for 100,000
blocks that were each made and edited once it is 36 MB in place of 82 MB. It still
grows with the graph. With 100,000 blocks a desktop browser needs about 5.5 s, about 1 s
more than before when the graph has hardly any past.

A new name of a page that many blocks link to is a large message, because each of those
blocks has a new text.

A client can now have a part of the graph. Loading only that part is a later step.
