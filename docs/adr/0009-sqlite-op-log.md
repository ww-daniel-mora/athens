# 9. The op log is a SQLite file

Date: 2026-12-25

## Status

Accepted. Replaces the Fluree 2 ledger. Stage 1 of
[FLUREE_NATIVE_ADOPTION_DESIGN.md](../FLUREE_NATIVE_ADOPTION_DESIGN.md).

## Context

Athens keeps every accepted change, in order, and builds its graph from that
record. The record was a Fluree 2 ledger holding each event as one string, so
none of what Fluree offers was used, while its costs were paid: a second
container with 3 GB of memory, a client that only runs on Java 17, retries for
writes that time out, and an Athens that does not start while the ledger is
down.

## Decision

- One SQLite file per graph holds the record: a sequence number, the event id and
  the event. Triggers refuse updates and deletes.
- A change is written to disk before it is applied and sent to anyone. An event
  id that is already in the log is accepted without applying it again.
- Everything else is a view that can be deleted and rebuilt: the DataScript
  graph, its snapshots, and later a Fluree 5 graph for time travel.
- Accounts, credentials and roles stay in the SecureStore, a separate file.
- In-memory mode uses the same code with a temporary file.
- There was no period of writing to both stores. No running instance held data
  worth keeping; older graphs come over with `tools/fluree-v2-export`.

## Consequences

One container, one volume, any current Java version. A backup is one file, made
with `athens-cli save` or SQLite's own backup. One process writes a graph, which
was already so. Time travel needs the later stages; the record they need is
being kept from now on.
