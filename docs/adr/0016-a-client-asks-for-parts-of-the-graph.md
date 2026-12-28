# 16. A client asks for parts of the graph

## Status

Accepted.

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
- A part is sent under the lock, and its records are made again when someone wrote since
  they were made. So it has every change that the client was sent before it, and none that
  comes after.
- An answer has about as many records as was asked for. A block with more than that under it
  comes without, and what is under it is asked for when someone opens it.
- The records say how many blocks a page or a block holds, how many link to it, and how
  many are the value of a property. A client that has fewer knows that some are missing.
  It can drop any part at any time.
- Everyone is still sent every change. The server does not keep what a client has: the
  client leaves out what is about other parts (`records/for-part`).
- With `:uids` a client asks for blocks that it had before, as they are now.

In the app:

- `athens.features.graph` asks for what an answer misses, in the one function that all its
  reads go through (`impl/parts.cljc`). A view asks nothing itself. It can see whether an
  answer is complete (`loading?`), and shows grey lines until then.
- Counts say that something is missing, and not that nothing is. When one block goes and
  another comes, the count is what it was. So the app keeps which questions were answered,
  and with each the blocks that a change added to the answer since and that are not here.
  Only those are asked for, not the whole list again.
- What is missing is counted in the graph of the server, without the own edits. One of
  those can take away what the server still counts.
- An edit that reads more than what is on the screen says so, and is made once that is here
  (`athens.events.when-here`). Without a connection it is not made, and a message says why.
- A block that goes to where nothing is here keeps its uid, as other texts can link to it.
  So a block without a text is one that is not here, and one without a uid is gone.
- Who hears of a comment, a mention or an assignment is told apart from the edit itself.
  That can wait for a connection, and the edit does not wait for it.
- To delete, rename or merge something changes all that names it. Undo puts that back, and
  puts a block between those that were beside it. All of that has to be here first.
- What an edit and its undo read is worked out beside them (`resolver/undo.cljc`,
  `page_history/impl/restore.cljc`), and not where the app makes the edit. A test makes
  random edits and undoes them, once with a part of the graph and once with all of it. The
  two results have to be the same.
- A page on which all is here can take new blocks of others, also when it is empty.
- All views on the screen are drawn again when a part of an answer goes into the graph. So
  the parts wait until there is as much as went in before. They go in at once when the
  server says that something changed, as they are from before that.
- A number, such as how many blocks link to a page, comes from the counts and loads nothing.
  Long lists start closed, and load when they are opened.
- The pages one link away from an open page are asked for in idle time. That is a guess, so
  the first 500 blocks are enough.

## Consequences

Code that reads the graph without `athens.features.graph` gets what is here, and nobody
tells it that something is missing.

A change to what is under a block is also a change to the count of that block, so its
record is sent as well.

Someone who writes where nothing is loaded, such as in a list of links, can have to wait a
moment for what is around that block. It is asked for when the caret goes there.

A client that was away for too long gets the pages again, and asks for the blocks that it
has with `:uids`.
