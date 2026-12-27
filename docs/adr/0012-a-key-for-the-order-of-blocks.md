# A key for the order of blocks

`:block/order` and `:page/sidebar` are short texts. The children of a block are sorted by
them. A block that is new or moved gets a text between those of its neighbours, so one
edit writes one key, also in a list of thousands.

- The keys are those of [fractional indexing](https://github.com/rocicorp/fractional-indexing),
  made by `logseq/clj-fractional-indexing`. Jira orders its issues in a similar way, with
  [LexoRank](https://confluence.atlassian.com/adminjiraserver/managing-lexorank-938847803.html).
- **An operation says "after this block", and never a key.** Whoever applies the
  operation makes the key from the graph. The server applies operations one at a time
  and sends the keys that it made ([13](0013-the-server-tells-clients-what-changed.md)), so
  all have the same keys, and no two blocks under one parent have the same one.
- Keys get longer when much is put into one gap. When one would have more than 40
  letters, all children of that parent get new ones.
- The ledger says which format it has. Athens does not start with a ledger of another
  format, where some blocks would have a number and others a text. The events are the same
  in both, so `athens-cli save` and `load` make a ledger in the new format.
- `athens.common-events.resolver.order` is the only place that makes keys. No other code
  may read more from a key than which of two comes first.

## Considered

- **Numbers from 0.** A block at the top of 2,000 others changes 2,000 numbers, in memory,
  in Fluree and in what is sent.
- **Numbers with gaps, or fractions.** They run out of room between two neighbours.
- **A link to the block before.** One edit then changes two or three blocks, and a list
  can only be read from its start.
- **A random part in each key**, for two people who write at the same place at the same time. The
  server decides on the order here, so it would only make keys longer.
