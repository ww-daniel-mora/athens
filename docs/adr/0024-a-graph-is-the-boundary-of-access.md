# 24. A graph is the boundary of access

Date: 2026-12-29

## Status

Accepted. [ADR 26](0026-owners-decide-who-and-what-is-in-a-graph.md) replaces what it says about access
tokens, administrators, and who is in the first graph. [ADR 28](0028-a-graph-is-deleted-for-good-by-an-owner.md)
adds deleting a graph, and a place of its own for the uploaded files of each.

## Context

People want to keep some notes to themselves and share others. Everyone with an account could
read and edit everything on a server.

Access could stop at a page or at a graph. Links, references, embeds, queries and search
show the text of one page in another. With rights per page, each of them, and the live
connection, has to leave out what the reader may not see, and a title in a link already says
something.

A second server for each graph would separate them too, with an account and an address each.

## Decision

- Access stops at the graph. Whoever is in a graph reads and edits all of it. There are no
  rights for a page.
- An account is for the server, and a person is in any number of graphs. Each graph has at
  least one owner, who can change its name and color. A new graph has only its maker in it.
  Every account is in the first graph.
- To anyone else a graph is not there. Administrators are no exception, and the answer is
  the same as for an address that never existed.
- The first graph stays at `/`. Any other is at `/g/{uid}/`, with its own API and live
  connection there. Links from before go on working, and no request needs to say in another
  way which graph it is about.
- Going to another graph is a page load. The browser never holds two graphs at once.
- Each graph has its own Fluree ledger, its own copy in memory and its own files on the
  disk. The SecureStore holds the names of graphs and who is in them, so neither is in a graph.
- A graph is loaded when someone first asks for it, and stays loaded until Athens stops. A
  graph with 10,000 blocks takes about 20 MB, and a small one 7 MB.
- Access tokens work in the first graph only.

## Consequences

Nobody can read a graph without being able to edit it. That would be a role beside owner
and member.

A link, a search and a query stay inside their graph.

Memory grows with the number of graphs that were opened since the start.

Going back to an older release leaves the other graphs where they are, and shows only the
first one.
