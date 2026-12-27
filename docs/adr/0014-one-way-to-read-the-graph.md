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
- A tree is a list, depth first or breadth first. A place in it is the keys for the order
  of the blocks (ADR 12) from the top down, so a cursor stays good when blocks are added
  or removed, also when it is the one that was read last.

## Consequences

Clients put the tree together themselves, with `parent`.

A block that is moved while someone reads can be missed or come twice.

A list of what has a type, such as tasks, comes without the properties of each.
`GET /blocks` with `property` has all values of one, each with its `parent`.

A place in a page that is thousands of levels deep is long, as it has a key for each level.
