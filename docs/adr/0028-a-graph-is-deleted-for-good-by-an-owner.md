# 28. A graph is deleted for good, by an owner

Date: 2026-12-29

## Status

Accepted. It changes where [ADR 24](0024-a-graph-is-the-boundary-of-access.md) keeps uploaded files.

## Context

A graph could be made and not deleted. The last owner could not leave it either, so a graph that was
made to try something stayed on the list.

Each graph had its own ledger, vectors and snapshots, but uploaded files were in one place for all
graphs, named by the hash of their content. Nobody could tell whose a file was. So it could not be
deleted with its graph, and whoever knew the hash of a file in another graph could put it in their
own and read it.

## Decision

- An owner of a graph deletes it, with a session and never with a token. In the app the owner
  types its name first. There is no way back and no time to think it over: a copy of the graph
  is what `athens-cli save` makes.
- The first graph of a server cannot be deleted. Whoever gets an account without an invite to
  another graph is in it.
- `DELETE /api/v1/graphs/{uid}` first takes everyone out of the graph and revokes the unused
  invites to it, in one transaction. From then on it is not there, as any graph that somebody is not
  in. Then its connections are closed.
- Then its log, vectors, snapshots and files are deleted. When Fluree or the file store does not
  answer, the graph is still deleted for everyone. Its content is tried again when the next graph
  is deleted and when Athens starts.
- Each graph has its own place for uploaded files: a folder on the disk, or a prefix in the bucket.
  Those of the first graph stay where they were.

## Consequences

The row of a deleted graph stays in the SecureStore without its name, because old invites
refer to it.

A file that is in two graphs is stored twice.

Files that were uploaded to a graph besides the first one with 3.0.0-beta.37 to beta.49 are not
found any more: they are still beside those of the first graph. Upload them again.

Backups of the disks keep what they had.
