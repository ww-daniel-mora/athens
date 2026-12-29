# 19. Agents come in through an MCP server of its own

## Status

Accepted.

## Context

AI agents use tools over the Model Context Protocol. Athens has an API that any program can
use, and tokens that can be limited to reading.

## Decision

- The MCP server is a small program of its own, in `mcp/`, with its own image. It uses the
  official SDK for TypeScript, which serves old and new versions of the protocol.
- It uses the public API like any other program and keeps nothing. It passes on the token of
  whoever asks, so Athens alone decides what each may do.
- It has few tools, made for what an agent does, and answers with an outline of text. It has
  none that deletes.
- A tool that reads a graph answers with one list of the API, and has its `limit` and its
  `cursor` ([14](0014-one-way-to-read-the-graph.md)). What needs two lists is two tools. The
  code that shows a list also says how to go on, so no tool can leave that out.
- An edit names the text that the agent read. The API refuses it when the block has another.
- The Helm chart starts it only when asked to.

## Consequences

Athens works the same without it. Whatever the server can do, any program can do through the
API.

It is one more container. It asks Athens about the token at each request, so a token that is
revoked stops working at once.
