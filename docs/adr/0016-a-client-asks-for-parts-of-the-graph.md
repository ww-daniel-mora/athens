# 16. A client asks for parts of the graph

## Status

Accepted. The server answers. The app does not ask yet, and gets the whole graph.

## Context

The first load grows with the graph. With 10,000 pages and 100,000 blocks it is 26 MB, of
which someone reads a few pages. A client can follow a part of the graph
([13](0013-the-server-tells-clients-what-changed.md)), but could not ask for one.

## Decision

- A client that says `:pages-only?` in its hello gets the records of all pages and no
  blocks: 1 MB for the same graph. Links, search by name and new pages need all names.
- With `:graph/read` it asks for blocks, with the questions of `GET /blocks`
  ([14](0014-one-way-to-read-the-graph.md)), a limit, and what to go on after. The answer
  is a `:graph/part`: records, as of an entry of the log.
- The blocks that a text has in it come along, and all that a block is under. Without
  them nothing of it can be shown.
- A part is found without the lock and its records are made and sent under it. So it has
  every change that the client was sent before it, and none that comes after.
- The records say how many blocks a page or a block holds, how many link to it, and how
  many are the value of a property. A client that has fewer knows that some are missing.
  So it does not keep a list of what it asked for, and can drop any part at any time.
- Everyone is still sent every change. The server does not keep what a client has: the
  client leaves out what is about other parts (`records/for-part`).
- With `:uids` a client asks for blocks that it had before, as they are now.

## Consequences

A change to what is under a block is also a change to the count of that block, so its
record is sent as well.

Counts do not say which blocks have a certain value for a property, or were edited on a
day. A client has to ask for those again when a change could be about them.

A client that was away for too long gets the pages again, and asks for the blocks that it
has with `:uids`.
