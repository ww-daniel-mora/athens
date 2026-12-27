# 14. One way to read the graph

## Status

Accepted.

## Context

A page and a block came with all that is under them, as a tree, in one answer without a
limit. Lists had pages of items and a cursor. A client that has only a part of the graph
needs the same in another form: what is around the page on screen, the nearest first, and
as much of it as fits.

## Decision

- A single thing is flat: a page or a block without what is under it, and `childCount`.
- Everything else is a list with `limit` and `cursor`.
- The space around a page or a block is a filter on a list: a centre, how many links to
  go (`distance`), and how many levels down (`depth`). What is under a block is what is
  no link away from it. So reading a tree and exploring the graph is one question, and one
  function answers it (`athens.self-hosted.near`).
- A tree is a list, depth first or breadth first. A place in it is the block that was read
  last, and what follows is what comes after that block now. So it does not matter when
  the blocks beside it get other keys (ADR 12). A cursor has some of the blocks above it
  too, each with its key. When the block itself is gone, that finds the gap.

## Consequences

Clients put the tree together themselves, with `parent`.

A block that is moved while someone reads can be missed or come twice. So can others when
the block that was read last is removed and those beside it get other keys before the next
part. When everything that a cursor knows is gone, its tree starts over.

A list of what has a type, such as tasks, comes without the properties of each.
`GET /blocks` with `property` has all values of one, each with its `parent`.
