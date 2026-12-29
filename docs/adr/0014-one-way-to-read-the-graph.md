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
- Several pages can be the centre. They come first, in the order in which they are named, so
  reading several pages is one list with one cursor.
- A tree is a list, depth first or breadth first. A cursor is a place in it, and what
  follows is what comes after that place now. The place is known by the key of the block
  that was read last ([12](0012-a-key-for-the-order-of-blocks.md)), so reading goes on
  there when that block is moved or removed. All blocks beside it can get new keys as well.
  Then the place is where that block is now. A cursor has the keys of some blocks that come
  later, which tell one from the other. It has the same for the blocks above.

## Consequences

Clients put the tree together themselves, with `parent`.

A block that is moved while someone reads can be missed or come twice, with all that is
under it. Others can come twice, when so much is changed at once that the place is not
found. They are missed only when all have new keys and those that a cursor knows were moved
too, and are still in the same order. A cursor has the 20 lowest levels only: when a block above those is
moved, reading goes on where it is now, and what it passed is missed.

A list of what has a type, such as tasks, comes without the properties of each.
`GET /blocks` with `property` has all values of one, each with its `parent`.
