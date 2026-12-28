# 21. An installed Athens needs its server

Date: 2026-12-28

## Status

Accepted.

## Context

Athens can be installed on a phone or a computer. An app that is opened from its icon shows
the browser's own error when the server is away, and says nothing about the notes.

A service worker could keep the app and pieces of the graph on the device, so that Athens
opens without a connection. Notes would then stay, without encryption, on each device that
someone ever used.

## Decision

- The service worker (`resources/public/service-worker.js`) keeps nothing. It answers only
  the request that opens Athens, and only when the server cannot be reached or a proxy says
  that the server is away. The answer is a page that says so and opens Athens when the
  server is back.
- Every other request goes to the server as if there were no worker.
- The only text of a graph that stays on a device is that of edits without an answer
  ([15](0015-edits-are-kept-until-they-are-answered.md)).

## Consequences

Athens does not open without a connection. A page that is open goes on working.

A browser keeps a worker when the server no longer has the file, as after going back to an
older release. This one does no harm there.
