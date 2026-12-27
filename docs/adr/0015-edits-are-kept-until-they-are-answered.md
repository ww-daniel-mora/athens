# 15. Edits are kept on the device until the server has answered

Date: 2026-12-27

## Status

Accepted.

## Context

A client keeps the edits that the server has not answered for in memory
([13](0013-the-server-tells-clients-what-changed.md)). They were lost when the page was
loaded again, or closed by a phone, during an outage or an upgrade of the server.

## Decision

- What is in that list is in IndexedDB as well (`athens.features.kept-edits.core`), as the
  same events. When the page is loaded, they are read before the client connects, and go on
  top of the graph that comes. Then they are sent, like after any lost connection.
- They are kept for an account on a server. Another account never gets them. Who logs out
  takes them off the device, and is asked first when there are any.
- Tabs do not agree on who sends what. Two can send the same edit: the server knows the id
  of each event, and takes it once.

## Consequences

The page still needs the server to show the graph. Until pieces of the graph are kept on
the device too, what was written offline can be seen again only when there is a connection.

An edit can be sent long after it was made. As after any outage, the last one to arrive
decides what the text of a block is.

The text of the edits is on the device without encryption until the server has it.

Where the browser cannot keep them, the page says to keep it open, and asks before it is
left.
