# Athens data pipeline and Fluree v5: design study

Written 2026-12-25 against branch `modernization`. Nothing in the repository was changed.
Spike scripts and raw numbers are beside this file (`spike/`, `results/`).

## Decision (2026-12-25)

The owner asked for one choice, with live multiplayer as the primary use case and time travel
wanted. The choice is option 2:

- **SQLite op log** is the system of record (stages 0 to 3, built first).
- **Fluree v5** is the graph and time-travel database, fed from the log (stage 4). It is not on
  the typing path and can be rebuilt from the log.

TerminusDB was the other candidate for the second role. It has the better licence (Apache-2.0)
and the fuller git model, and was passed over for three reasons, all from its documentation and
not measured: its docs describe reading or comparing one or two commits at a time, not a query across
history, and put fast document history in the paid edition; its backup and restore API is also paid;
and its change subscriptions, search and MCP server are only in the 12.1 release candidates.
Because the log is the record, changing this second choice later means writing a new projector,
not migrating data.

### Several graphs on one server

The owner wants one server to hold more than one graph. Today there is one of each: one DataScript
connection, one writer lock (`single-writer-guard`), one ledger name (`events/log`), one snapshot
folder and one map of connected clients. Each becomes part of a graph:

1. **A graph has an opaque id** that never changes; its name can. Accounts belong to the server.
   Which accounts belong to which graph, and with what role, is stored in the SecureStore.
2. **One op log file per graph,** with its own sequence numbers and writer lock. A graph can then
   be backed up, moved, exported or deleted as a unit, and a busy one does not hold up another.
3. **One Fluree ledger per graph,** and one asset folder per graph.
4. **Graphs load when first opened** and can be unloaded when idle, so memory follows use.
5. **`hello`, every op, API route, token and page link carries the graph id.** A connection serves
   one graph. Nothing falls back to a default graph: a missing id is an error.
6. **Links between graphs are out of scope.** `[[Page]]` always means a page in the same graph.

Stage 1 creates the log per graph, with a single graph in it, so nothing has to be split later.
Creating and switching graphs comes after stage 2. The permission question below becomes "can this
account see this page in this graph", and membership of the graph is checked first.

### Private pages: later, but designed for now

The owner wants to be able to add private pages later (section 13, item 3). The feature stays in
stage 6. Stage 2 must not make it impossible, so the new sync protocol is built to these rules
while every member can still see everything:

1. **One access question, asked in one place.** Every path that sends graph content to a person
   (snapshot, live stream, resume, search, queries, history, presence, export, MCP) asks the same
   server function whether that account can see that page. Until stage 6 it answers yes.
2. **Every logged op names the pages it touches,** worked out by the server when it validates the
   op. Without this the stream cannot be filtered, and old ops could not be classified later.
3. **A missing sequence number is not an error.** A filtered client will see gaps. The server
   sends "you are current up to `seq` N", and the client resumes from that. This replaces
   section 7's rule that a gap means the client asks for a resume.
4. **Snapshots are per account and can be loaded by page.** No client code may assume it holds the
   whole graph; a link to a page it does not have renders as unavailable.
5. **The local copy on a device belongs to one account** and is removed on sign-out or when access
   is withdrawn.

Who can see a page is stored in the SecureStore, never in the graph, the log or Fluree.

Two limits no design removes: content already sent to someone before a page became private has
been seen, and a public block that says `[[Secret plan]]` shows that title to everyone.

## 1. Recommendation

**Adopt Fluree v5, but as a native-graph read model fed from the op log, not as the system of
record and not as the client sync transport. Rewrite the sync pipeline first, on an ordered op log
kept in SQLite. Retire the Fluree v2 ledger either way.**

Three facts carry this:

1. **Fluree v5 has nothing for the editor's write side.** Its browser build is an unpublished
   `0.0.0-dev` package, about 9 MB of wasm, whose server-connected mode is read-only, and its own
   README reports about 4.7 s to first data (documented, section 3). Its events stream announces
   only the new head of a ledger, not what changed, and does not announce every commit (measured:
   44 of 50 commits got their own event). Instant typing, optimistic edits, rebase, offline and
   presence must be Athens code under every option.
2. **Fluree v5 is fast and capable on the server side.** Measured here on v5.0.3: 1.5 ms median
   durable commit for a block save, 430 commits/s from one writer, 1 ms backlinks and page-tree
   queries on a 300,000-block graph, restart to first answer in under a second, the changes between
   any two `t` values in one request (1,000 commits in 5.6 ms), policies that hide private pages
   from queries, and a working read-only MCP endpoint. Those are the things Athens lacks for MCP,
   REST, history and per-user visibility.
3. **The v5 line is about a month old and still moving.** Its last pre-release is dated 22 November and v5.0.1 3 December. Ten releases in six weeks, breaking changes
   listed in patch releases, index-format changes during the alphas, BSL 1.1 licence, one vendor,
   no JVM client, and no migration path from the v2 ledger Athens runs. A store that is that young
   should be one Athens can delete and rebuild from its own log in minutes. The repository already
   states the principle: "The durable contract is the ordered EDN event stream, not Fluree's
   on-disk representation" (`FLUREE_UPGRADE_PLAN.md`).

The defects users can actually hit today (a rejected edit that comes back, a composite that half
applies, two people losing each other's text in one block, a full graph download on every
connect) are all in the sync layer. No database choice fixes them. They are stages 0 to 3 below
and they come before Fluree.

If the owner wants Fluree as the system of record now, that is feasible (section 6, option 1b)
and the measurements support its speed. I advise against it only on maturity and exit cost, and
section 11 says what would change my mind.

## 2. Requirements

Numbers are targets I can justify; "today" columns come from the code unless marked.

| # | Requirement | Target | Today |
|---|---|---|---|
| R1 | Keystroke to paint | under 16 ms, no network on the path | Met: text lives in a local atom (`types/default/view.cljs`) |
| R1 | Structural edit (enter, indent, move) to paint | under 50 ms on a mid-range Android phone, no network | Local DataScript transact; not measured on a phone |
| R1 | Offline or bad connection | Editing continues; pending edits survive a reload | Pending edits live in memory only; lost on reload |
| R2 | Remote edit visible to others | p95 under 250 ms on a normal connection; server share under 20 ms | Server share not measured; a Fluree v2 append sits in it, with a 5 s timeout and three retries (`event_log.clj`) |
| R2 | Same-block concurrent edits | No text silently lost | Lost: `:block/save` carries the whole string, sent 2 s after typing stops; last save wins |
| R2 | Server refuses an optimistic edit | Edit removed locally, user told, text recoverable | Defect: the edit stays and returns on the next server event (reviewer finding 1) |
| R2 | Composite operation | All or nothing | Defect: logged before validated and applied part by part (reviewer finding 2) |
| R2 | Presence | Under 150 ms, never stored | Met in design: in memory, same socket |
| R3 | Order | One total order per graph, visible to clients as a number | Ordered by a lock, but clients get no sequence number |
| R3 | Resume after disconnect | Transfer proportional to missed ops | Full graph dump on every hello (`presence.clj`) |
| R3 | Server boot | Independent of log length | Snapshot every 100 events plus tail replay; full replay if the snapshot is unusable |
| R3 | Client boot | Returning client: local snapshot plus delta. First visit: proportional to graph size, not to edit history | Whole DataScript db over the WebSocket, including one event entity per op, so it grows with edit history |
| R4 | Local and instant (under 50 ms) | Page render, backlinks of open pages, title and block autocomplete, query blocks, inline search | All local in DataScript |
| R4 | May ask a server (under 300 ms) | Global search, graph view, all-pages table, agent queries | No server-side query or search exists (`docs/API.md`) |
| R5 | Security data | None in the graph, the log, or anything sent to clients | Met: SecureStore in SQLite; the graph carries only an opaque actor uid |
| R6 | Agents and scripts | Server-side query, same write validation as the UI, attribution, scoping, change feed | Writes yes (`POST /api/v1/ops`); query, search and change feed missing |
| R7 | Operations | One person, small k3s cluster; backup is a file copy; upgrades need no cutover; no history lost | Fluree v2 pins JDK 17; the August upgrade needed an export and replay cutover |
| R8 | Cost of failure | Any store other than the op log can be thrown away | The op log itself is inside Fluree v2 |

Facts measured from the code that shape the design:

- The graph schema declares 24 attributes across `v1-schema` to `v7-schema` (`common_db.cljc`),
  plus unschema'd scalars such as `:block/string`, `:block/open`, `:block/order`.
- There are 13 atomic op types (`graph/schema.cljc`); the server accepts 12 plus
  `:composite/consequence`. A serialized event is capped at 1 MB.
- Every op adds an event entity to the graph (`resolve-event-tx`: `:event/uid`, `:event/time`
  pointing at a time entity, `:event/user`) and a `:block/edits` ref. A synthetic graph in that
  shape has 9.3 datoms per block before any edit history. The client dump therefore grows with
  the number of edits ever made, not only with content.
- Loading that dump (JVM DataScript 1.7.8, measured; a browser is slower):

  | Blocks | Datoms | Dump as EDN | `db-with` load |
  |---|---|---|---|
  | 5,000 | 46,654 | 1.4 MB | 0.41 s |
  | 100,000 | 933,798 | 30.3 MB | 6.3 s |

- The live log was 2 events and 19,944 bytes at the August cutover (`FLUREE_UPGRADE_PLAN.md`).
  I did not read live data, so I do not know its size now. The graph is small today; the
  design should not cost much at that size.

## 3. What Fluree v5 offers for this use case

**M** = measured in this study on v5.0.3 (official Linux binary, checksum verified, localhost,
file storage on NVMe, machine under load from other work, everything at `nice 15`).
**D** = documented by Fluree, not tested. **I** = my inference.

### Shape of the product

| Claim | Basis |
|---|---|
| v5.0.3 released 21 Dec 2026; v5.0.1 on 3 Dec, after a pre-release on 22 Nov (the v5.0.0 date was not on the page I read); v4.2 still patched; 10 releases in 6 weeks; 406 open issues, 584 stars | D: [releases](https://github.com/fluree/db/releases), GitHub API |
| Rust, one binary (177 MB), HTTP API under `/v1/fluree`, Docker image `fluree/server` | M (binary), D ([README](https://raw.githubusercontent.com/fluree/db/main/README.md)) |
| No JVM or Clojure client. Athens would use HTTP | D: docs list Rust, Python, wasm only |
| Licence BSL 1.1; each version becomes Apache 2.0 four years after release; the restriction is on offering Fluree as a hosted database to third parties | D: `LICENSE` in the release archive. Self-hosting Athens looks permitted (I; not legal advice) |
| No migration from the v2 ledger. The upgrade guide covers 4.2 only | D |
| Patch releases list breaking changes (v5.0.3 lists 8) | D: release notes as summarized by the fetch tool; I did not read each item |

### Writes

| Claim | Basis |
|---|---|
| One-triple insert: p50 1.1 ms, p95 4.2 ms | M |
| Block save (delete old string, insert new): p50 1.5 ms, p95 3.8 ms, p99 7.8 ms | M |
| New block with 10 triples: p50 1.4 ms, p95 3.6 ms | M |
| 1,000 saves in a row from one connection: 2.3 s, 434 commits/s | M |
| 8 concurrent writers: 572 commits/s, p50 11.5 ms, p95 27.9 ms, none failed | M |
| Same save on a 300,000-block ledger: p50 7.6 ms, p95 34.7 ms, max 307 ms | M |
| A transaction is atomic and returns `t`, a tx id and a commit hash | M |
| Each commit is one file (365 bytes for a small save) plus 7 metadata flakes; 3,251 small commits used 29 MB on disk before index garbage collection | M |
| Commits are durable before acknowledgement | D |
| An update whose `WHERE` matches nothing returns 200 with `t` unchanged, which gives compare-and-swap | M |
| Request body limit 50 MB | D |

### How a reader follows changes

| Claim | Basis |
|---|---|
| `GET /events` (SSE) sends the ledger's new head (`commit_t`, commit id, index id). It does not send commit contents | M, D |
| The event arrives a median 3.1 ms after the write was sent | M |
| Not every commit gets an event: 44 of 50 did. Heads can skip | M |
| A commit's contents: `GET /show/<ledger>?commit=t:N`, 0.6 ms, 520 bytes for a save | M |
| Everything between two `t` values: one history query. 50 commits 3.8 ms and 9 KB; 1,000 commits 5.6 ms and 180 KB; 3,251 commits 30 ms and 970 KB | M |
| A query can wait until the server has reached a given `t` (`Fluree-Min-T`), capped at 5 s by default | D |
| Query as of an old `t`: 12 ms | M |

### Reads

Synthetic Athens-shaped graph (generator in `spike/gen.py`): pages, nested blocks with parent and
order key, page links and block refs, property blocks, typed blocks.

| | 5,000 blocks | 300,000 blocks |
|---|---|---|
| Flakes | 32,311 | 1,937,042 |
| Bulk load from Turtle | 0.5 s | 24 s (61 MB) |
| Disk | 2 MB | 171 MB |
| Server memory | about 0.5 GB | 3.1 GB during load with the default cache (35% of RAM); 168 MB after restart with the cache capped at 512 MB |
| Restart to healthy, then first query | | 0.5 s, then 0.33 s |
| Backlinks of a page | 0.4 ms | 1.1 ms |
| One page's block tree | 1.0 ms | 1.0 ms |
| Typed blocks with status "todo" | 0.6 ms (50 rows) | 13 ms (2,688 rows) |
| Same, sorted, first 100 | 1.0 ms | 18 ms |
| Count per status | 0.7 ms | 40 ms |
| Substring search over all block text | 2.6 ms | 276 ms |
| BM25 full-text, top 20 | 4.9 ms | 304 ms |
| Page-title prefix | 12 ms | 24 ms |
| Graph view (page-to-page edges) | 2.7 ms (1,457 rows) | 306 ms (87,493 rows, 11.7 MB) |
| Every triple as JSON | 61 ms, 6.6 MB | 8.8 s, 395 MB |
| N-Quads export | 58 ms, 3.8 MB | 4.7 s, 232 MB |

All M, medians of 3 to 7 runs. For comparison, JVM DataScript scans 100,000 block strings for a
substring in 20 ms, so Fluree's search is not a speed gain at this scale. I did not tune the
full-text index or confirm it was used rather than a scan.

### Access control

Tested with two pages, one private with a member list, and policies passed inline with each
request (`spike/spike_policy.py`).

| Claim | Basis |
|---|---|
| A non-member's queries omit private blocks, private page titles, backlinks coming from private blocks, and counts | M |
| A non-member creating a block on the private page gets 403 | M |
| A non-member updating a private block changes nothing and gets 200 with `t` unchanged | M |
| Asking for a private block by id returns only the id that was asked for | M |
| Policy overhead on a small query: 0.29 ms to 0.74 ms | M |
| `GET /show` (commit contents) returned every flake to the non-member when policy was passed in headers on a server with authentication off | M. Fluree documents filtering by bearer-token identity; I did not test that mode |
| The events stream tells any subscriber that something changed, with no content | M |
| Policies and identity records are normally stored in the ledger as data; they can instead be sent per request | D, M (inline form) |
| The raw storage tier used by browser peers serves "full ledger content without policy filtering"; the filtered tier is described as future transport | D |

### Browser and agents

| Claim | Basis |
|---|---|
| `@fluree/db-wasm` is `0.0.0-dev`, name "a placeholder", not on npm | D ([package README](https://raw.githubusercontent.com/fluree/db/main/fluree-db-wasm/js/README.md)), M (npm lookup) |
| Two modes: an in-memory playground that loses data when the worker restarts, and a peer that is read-only | D |
| About 9 MB of wasm; 1.3 s to fetch and compile; a further 3.4 s to the first answer regardless of data size; warm re-query 49 to 182 ms | D ([fluree-react README](https://raw.githubusercontent.com/fluree/db/main/fluree-react/README.md)) |
| No time travel in peer mode. Tested by Fluree in headless Chrome only. Module workers need Firefox 114 or later | D |
| `@fluree/react` live queries do "not work against a released Fluree server yet" | D |
| Server `/mcp`: two read-only tools, `get_data_model` and `sparql_query`. Worked against the 300,000-block ledger in 6 ms. No authentication by default | M |

I did not build or run the wasm package. That needs a wasm C toolchain and a large Rust build on
a machine that was short of memory. Everything about it rests on Fluree's own documents, which
are candid about its state.

## 4. State of the art for collaborative outliners

Sources read through search summaries, not in full, unless I say otherwise.

- **Figma** keeps the server as the authority instead of using a full CRDT: last writer wins per
  property of an object, the server defines order, a child stores a pointer to its parent and a
  fractional position, and the server rejects a reparent that would form a cycle
  ([Figma](https://www.figma.com/blog/how-figmas-multiplayer-technology-works/),
  [ordered sequences](https://www.figma.com/blog/realtime-editing-of-ordered-sequences/)).
- **Linear** keeps a full local replica in IndexedDB, applies changes locally, queues
  transactions, and follows an ordered server log by a global `lastSyncId`; a client that is
  behind asks for the missing delta ([Linear](https://linear.app/blog/scaling-the-linear-sync-engine),
  [study](https://github.com/wzhudev/reverse-linear-sync-engine)).
- **Replicache and Zero** call the model server reconciliation: pending mutations are replayed on
  top of each new authoritative state, and the server's result wins
  ([Replicache](https://doc.replicache.dev/concepts/how-it-works)).
- **Tree CRDTs** (Kleppmann's move operation, implemented by Loro) make moves safe without a
  server by ordering all moves and skipping those that would form cycles, with fractional indexes
  for sibling order ([Loro](https://loro.dev/blog/movable-tree)).
- **Logseq's database version** keeps DataScript as the in-memory query layer over SQLite and adds
  its own sync layer on top ([forum](https://discuss.logseq.com/t/why-the-database-version-and-how-its-going/26744/24)).
- Text CRDT libraries (Yjs, Automerge) are the usual answer for long rich-text documents. That is
  from my own background knowledge, not checked in this study.

Athens already follows the Figma, Linear and Replicache family: a server-ordered log of intent
operations, optimistic local application, rollback and reapply (`events/remote.cljs`). That is the
right family for a self-hosted app with one server. Its gaps against the family are specific: no
sequence number on the wire, no resume, no persistent queue, whole-string saves, renumbered
integer sibling order, and the two reported defects. A CRDT would buy serverless merging, which
Athens does not need, at the price of metadata in every block.

## 5. Options compared

| | 1. Fluree as system of record, native graph | 2. Op log plus Fluree native read model (recommended) | 3. Fluree wasm in the browser | 4. SQLite op log, no Fluree (baseline) |
|---|---|---|---|---|
| System of record | Fluree commits | SQLite op log | Fluree commits | SQLite op log |
| Typing and optimistic edits | Athens code, DataScript | Athens code, DataScript | Not possible: peer is read-only | Athens code, DataScript |
| Durable write on the hot path | Fluree, 1.5 ms p50 (M) | SQLite, 0.3 ms p50 (M) | Fluree | SQLite, 0.3 ms p50 (M) |
| Stream and resume | Athens socket; resume from Fluree history, 5.6 ms per 1,000 commits (M) | Athens socket; resume from SQLite, 1.7 ms per 1,000 ops (M) | Head events, then refetch | Same as 2 |
| Server-side query | SPARQL on native graph | SPARQL on native graph | n/a | Datalog on server DataScript, hand-written endpoints |
| History and time travel | Native | Native in the read model | None in peer mode | Replay the log to a point |
| Per-user visibility | Fluree policy for queries; Athens filters the stream | Same | Raw tier is unfiltered | Hand-written filters everywhere |
| MCP | Athens adapter; SPARQL tool | Same | n/a | Athens adapter; fixed tools only |
| If Fluree breaks or stops | Editing stops; export and replay to leave | Queries and history degrade; editing unaffected; rebuild or drop | App does not load | Nothing |
| Upgrade of Fluree | Risk to the only copy | Delete and rebuild | Risk to the only copy | n/a |
| Existing ops and resolvers | Kept (1b) or rewritten as SPARQL (1a) | Kept | Rewritten | Kept |
| Extra running parts | Fluree | Fluree | Fluree | None; Fluree v2 container removed |
| Verdict | Feasible; too early for the only copy | Recommended | Not viable now | The floor; ship it first as stages 0 to 3 |

### Option 1: Fluree as the system of record

Two variants.

**1a, Fluree validates.** Each op becomes one SPARQL update whose `WHERE` reads the state it
depends on. The server holds no DataScript. Boot is instant. But the op semantics (relative
positions, link extraction from text, page merge) would exist twice: in the shared `.cljc`
resolvers the client needs for optimistic edits, and again in SPARQL. Two implementations of one
vocabulary is the drift ADR-0002 exists to prevent. Rejected.

**1b, Athens validates, Fluree records.** The server keeps DataScript as its resolver. For each
op it computes the resulting datoms, writes them to Fluree as one transaction together with the
op itself as commit metadata, and only then applies and broadcasts. One atomic write holds both
intent and effect. Clients sync from the Athens socket and use Fluree's `t` as their cursor.
Performance is fine (1.5 ms). Leaving means reading the ops back out in order and replaying them,
which is the August procedure again. This is the design to promote to if the conditions in
section 11 are met.

### Option 2: op log plus Fluree read model (recommended)

Section 7.

### Option 3: Fluree in the browser

Not viable today: read-only against a server, in-memory only when standalone, unpublished, 9 MB,
4.7 s to first data by Fluree's own measurement, no historical queries, and untested on Firefox
for Android, which is the owner's phone browser. Replacing DataScript would also mean rewriting
every client query and the reactive layer (`reactive.cljs`). Worth another look when the peer can
write and work offline.

### Option 4: SQLite op log, no Fluree

The same sync rewrite, and the server's DataScript answers API and MCP reads through hand-written
endpoints, as `docs/MCP_SERVER_DESIGN.md` proposes. It satisfies R1 to R3 and R7 to R8 in full.
It falls short where agents need open-ended queries, where history should be queryable, and
where per-user visibility must hold for queries nobody anticipated. Option 2 is option 4 plus a
store that can be removed, so nothing is lost by building 4 first.

## 6. The decision that matters: what is the unit of truth

Athens ops are intent ("move this block after that one"). Fluree commits are effect (these
triples added, those removed). Clients need intent, because they re-resolve their pending ops
against each new server state. A database of effects cannot replace the log of intents; it can
sit beside it. Hence one ordered op log as the contract, and every other store derived from it:

```
                      op log (ordered, append-only)        <- the only thing that must never be lost
                       |             |             |
        server DataScript      client DataScript     Fluree v5 native graph
        (validates ops)        (renders, queries)    (SPARQL, history, policy, MCP)
        rebuildable            rebuildable            rebuildable
```

## 7. Recommended architecture

### Write path

```
 browser                                  Athens server (JVM)                       stores
 -------                                  -------------------                       ------
 keystroke -> local atom (paint)
 300-500 ms idle, blur, or structural key
   op = {id, base-seq, type, args}
   apply to local DataScript (optimistic)
   append to pending queue (IndexedDB)
   send over WebSocket  ----------------> authenticate (SecureStore), stamp actor uid
                                          dedupe by op id
                                          take writer lock
                                          db' = with(db, whole composite)   <- nothing written yet
                                          invalid?  -> reject{id, reason}
                                          valid?    -> seq = next
                                                       append {seq,id,actor,ts,op} ---> SQLite op_log (fsync)
                                                       swap server db to db'
                                          release lock
   <------------------------------------- ack{id, seq} to sender
   others <------------------------------ op{seq, id, actor, op} in seq order
                                          enqueue tx-data for projector ---------------> Fluree v5 (async, about 2 ms later)
```

Changes from today, each tied to a requirement:

- **Validate, then log, then apply** (R2). The whole composite is resolved against a database
  value first. A failing op is never logged and never half applied. This is reviewer finding 2's
  suggested fix, made the shape of the path.
- **Sequence numbers** (R3). The log's primary key is the order. Clients see it.
- **Idempotent resubmission** (R1). The op id is unique in the log. A client that reconnects
  resends its queue; duplicates are acknowledged with their existing `seq`.
- **SQLite on the hot path** (R2, R7). Measured append with full fsync: p50 0.32 ms, p95 2.8 ms,
  about 1,450 per second. SQLite is already a dependency. The log lives in its own file,
  separate from the SecureStore file, so a graph backup never contains credentials.
- **Fluree is off the hot path.** A slow or absent Fluree delays queries, never typing.

### Read path

```
 first visit:      GET /api/v1/snapshot  (compressed, chunked, HTTP)  -> DataScript -> IndexedDB (snapshot + seq)
 returning visit:  IndexedDB snapshot at seq N  ->  hello{last-seq N}  ->  ops N+1..head  ->  apply
 steady state:     op{seq,...} messages in order; local queries in DataScript; reactive views as today
 server queries:   global search, graph view, history, agent queries -> Athens API -> Fluree (or server DataScript)
```

- The snapshot moves from the WebSocket to HTTP, so it can be compressed, chunked and cached.
- Event entities leave the client graph. A block keeps four scalars instead
  (`created-by`, `created-at`, `edited-by`, `edited-at`). The dump then tracks content, not edit
  count. Full edit history is a server question, answered from Fluree.
- Above roughly 50,000 blocks a first-visit snapshot becomes slow (30 MB and 6 s on a JVM at
  100,000). The next step is page-scoped loading: titles and an index first, pages on demand.
  That is a large client change, needed only for large graphs or per-user visibility (section 9).

### Sync and resume protocol

Client state is a confirmed database at `seq N` plus a pending queue. What the user sees is
confirmed plus pending reapplied. This is the existing rollback and rollforward model, kept.

| Message | Direction | Meaning |
|---|---|---|
| `hello {last-seq, log-id}` | client to server | `log-id` names the log lineage, so a restored or replaced log is detected |
| `resume {from, to}` then ops | server to client | Sent when `last-seq` is in the log |
| `reset {snapshot-url, seq}` | server to client | Sent when the lineage differs or the gap exceeds a limit |
| `submit {id, base-seq, op}` | client to server | |
| `ack {id, seq}` | server to sender | |
| `reject {id, reason, detail}` | server to sender | |
| `op {seq, id, actor, op}` | server to everyone | Strictly increasing; a gap means the client asks for a resume |
| `presence {...}` | both | Ephemeral, never logged, throttled to about 10 per second |

*As built (stage 2a, 2026-12-25).* The first message is still the event `:presence/hello`; it
carries `last-seq` and `log-id`. The server answers with the missed ops, or with the whole graph
over the socket when the lineage differs or too much was missed. There is no separate `resume`
message. Everyone receives an op before its sender gets the `ack`. When the connection returns,
the client sends every edit that has no answer yet, with its old id, and the server logs an id
only once. The HTTP snapshot, the smaller client graph and IndexedDB are the rest of stage 2;
until IndexedDB, unsent edits live only as long as the page does.

**A refused optimistic edit** (R2). On `reject` the client undoes its pending transactions from
the saved tx-data, drops the rejected op from the queue *without resolving it again*, and
reapplies the rest. Pending ops that no longer resolve because they depended on it are dropped
with it. The user sees which edit was refused and why, and any text in it goes to a
recoverable place (clipboard notice or a "refused edits" list) instead of vanishing. Today's
handler re-resolves the op it should remove and is handed a rejection packet it cannot resolve
(reviewer finding 1).

### Conflict semantics

| Case | Rule |
|---|---|
| Two people edit different blocks | Independent. Order is the log's |
| Two people edit the same block's text | Stage 3a: a save carries the version it was based on. If the block changed since, the server does a three-way merge. If the merge is clean the merged text is logged. If not, the later text wins and the earlier text is kept as a child block marked as a conflict. Nothing is lost. Stage 3b, optional: saves become splices (position, deleted, inserted) and the server transforms each against splices logged since its base, which gives live character-level merging through one shared `.cljc` function |
| Insert or move among the same siblings | Fractional order keys: a move writes one value on one block. This replaces integer `:block/order` and the renumbering of siblings |
| Move under own descendant | Rejected by the server; the client rolls back |
| Move relative to a block that was deleted | Falls back to "last child of the intended parent", which the op also names |
| Edit of a block that was deleted | Rejected with reason; text goes to the recoverable place |
| Page rename or merge against concurrent edits | Server order decides; ops address pages by uid, not title, so later ops still resolve |

The save delay drops from 2,000 ms to about 300 to 500 ms when someone else is present on the
same page, which narrows the window in which conflicts can arise at all.

### Presence

Unchanged in kind: same socket, held in server memory, never written to the log or to Fluree.
If per-user visibility is adopted, presence on a page is sent only to people who can see it.

### The Fluree read model

A projector thread takes each accepted op's DataScript tx-data, maps entities to IRIs by uid, and
writes one Fluree transaction per op: the retractions, the assertions, the op's id, actor and type
as commit metadata, and a watermark triple holding `seq`. On restart it reads the watermark and
continues from the next `seq`, so each op is applied exactly once. A rebuild is: create an empty
ledger, bulk-load an export of the server's DataScript (24 s per 300,000 blocks, measured), set
the watermark. A rebuild from the log itself, one commit per op, keeps full history and runs at
about 430 ops/s.

Reads that must see a write just made wait for the watermark, using Fluree's `Fluree-Min-T`
with the `t` the projector recorded for that `seq`.

Athens talks to Fluree over HTTP on the cluster network. Fluree is not exposed outside it.
Cap its cache (`FLUREE_CACHE_MAX_MB`); the default is 35% of the machine's memory.

### Queries and search

| Query | Where it runs |
|---|---|
| Page tree, block refs, backlinks of open pages, autocomplete, query blocks, inline search | Client DataScript, as today |
| Query block over a graph too large to hold locally | Compiled to SPARQL by the server from the block's stored conditions (13 to 40 ms at 300,000 blocks) |
| Global search | Server. Start with a scan of the server's DataScript (20 ms per 100,000 blocks); move to Fluree BM25 if ranking matters |
| Graph view | Server, from Fluree (306 ms for 87,000 edges), paged |
| Block and page history, "as of" views | Fluree |
| Undo and redo | Client, as ADR-0021 designs it: inverse ops sent as new ops. History in Fluree adds "restore this block as it was" as a separate feature |

## 8. Data model

One ledger per graph. Content in the default graph. IRIs are built from the uid Athens already
gives every page and block, so a rename never changes identity.

```json
{ "@context": { "ath": "https://athens.example/ns/", "n": "https://athens.example/ns/n/",
                "u": "https://athens.example/ns/u/" } }
```

A page:
```json
{ "@id": "n:9f3kQ0aXz", "@type": "ath:Page", "ath:title": "Fluree design",
  "ath:createdBy": {"@id": "u:7c1e..."}, "ath:createdAt": "2026-12-25T10:00:00Z" }
```

A nested block. The child points at its parent; order is a fractional key; `ath:page` is the
page it sits on, stored on every block so that policies and page-scoped sync need one hop:
```json
{ "@id": "n:b7Yt2LmQp", "@type": "ath:Block",
  "ath:string": "Commit latency is fine, see [[Fluree design]] and ((c81HsW0de))",
  "ath:parent": {"@id": "n:a55PoXc1r"}, "ath:order": "a0V", "ath:open": true,
  "ath:page": {"@id": "n:4kLw8RtYu"},
  "ath:refs": [{"@id": "n:9f3kQ0aXz"}, {"@id": "n:c81HsW0de"}],
  "ath:editedBy": {"@id": "u:7c1e..."}, "ath:editedAt": "2026-12-25T10:02:11Z" }
```

A block ref is the `ath:refs` edge to another block, derived from the text by the existing
linkmaker. Backlinks are that edge read backwards.

A property is a block that belongs to its owner under a key, as in ADR-0026. The key is a page:
```json
{ "@id": "n:p3Zr9VbNm", "@type": "ath:Block",
  "ath:propertyOf": {"@id": "n:b7Yt2LmQp"}, "ath:key": {"@id": "n:statusPgUid"},
  "ath:string": "todo", "ath:page": {"@id": "n:4kLw8RtYu"} }
```

A typed block is a block whose `:entity/type` property names a type page (ADR-0008). The
projector also writes the type as a direct edge, because nearly every query starts from it:
```json
{ "@id": "n:b7Yt2LmQp", "ath:instanceOf": {"@id": "n:taskPgUid"} }
```
```sparql
SELECT ?b ?text WHERE {
  ?b ath:instanceOf n:taskPgUid ; ath:string ?text .
  ?p ath:propertyOf ?b ; ath:key n:statusPgUid ; ath:string "todo" }
```

A query block is an ordinary block whose properties hold the query (`athens/query/select`,
`.../layout`, `.../sort/by`, and `.../where` with one child per condition). Stored exactly as
other properties. The server can translate it to the SPARQL above.

Commit metadata per op: `ath:opId`, `ath:seq`, `ath:actor` (uid only), `ath:opType`. Never
stored in Fluree: names, emails, password hashes, sessions, tokens, invitations, roles.

## 9. Security and per-user visibility

**The rule stays absolute.** The op log, both DataScript copies and Fluree carry an opaque uid
and nothing else about a person. The API resolves uids to display names from SecureStore when it
answers. The op log gets its own SQLite file.

Whether members can have private pages is the owner's call. What each answer implies:

**No: every member sees the whole graph (today).** No policies. Fluree sits behind Athens. Agent
tokens can still be scoped to read-only or read-write by Athens. This is the cheap answer and
everything in stages 0 to 5 assumes only this.

**Yes: private pages and per-page sharing.** Four things follow.

1. *Where the access list lives.* In SecureStore. On each request Athens compiles the caller's
   access into an inline Fluree policy, so nothing about access is stored in the graph. I tested
   inline policies bound to an identity; I did not test them with a list of allowed pages, so
   that form is inferred.
2. *Queries.* Fluree enforces it: rows, counts and backlinks from private pages disappear
   (measured). This is the one place where a database-level policy is clearly better than
   hand-written filters, because agents will ask queries nobody anticipated.
3. *The stream.* Fluree does not help. The Athens server must filter every op by page before
   sending it, clients must hold partial graphs, and page-scoped loading becomes mandatory. A
   link to a private page must render as unavailable. Composite ops that span pages must be
   split per recipient.
4. *The past.* The log never forgets. A page made private later has already been delivered to
   clients and stays in history. Making that go away needs erasure, which Fluree documents and
   I did not test, and which the op log would need separately.

Item 3 is the largest change in this document. If the answer is yes, stage 6 is bigger than
stages 1 to 5 together.

## 10. MCP and REST

Keep the shape in `docs/MCP_SERVER_DESIGN.md`: a thin adapter that speaks MCP to the agent and
`/api/v1` to Athens with a personal access token. Agents never reach Fluree directly; its own
`/mcp` endpoint works (measured) but has no authentication by default and knows nothing of
Athens accounts.

| Need | How |
|---|---|
| Writes with the UI's validation | `POST /api/v1/ops`, the same path as the socket (ADR-0002). An agent's op gets a `seq`, is attributed to the token's account, and is broadcast like any other |
| Open-ended read | New `POST /api/v1/query`: SPARQL `SELECT` only, sent to Fluree with the caller's policy and a fuel limit |
| Schema discovery | New endpoint wrapping Fluree's data-model description, so an agent learns types and properties first |
| Search | New `GET /api/v1/search` |
| Backlinks, history | New `GET /api/v1/pages/{title}/backlinks`, `GET /api/v1/blocks/{uid}/history` |
| Following changes | New `GET /api/v1/changes?since=<seq>` as SSE, read from the op log. This is the change feed `docs/API.md` lists as missing |
| Scoping | Token scopes held in SecureStore: read, write, and later a page set, compiled into the same inline policy as for people |
| Read your own write | The write returns `seq`; a query may pass `min-seq` and waits for the projector |

## 11. Migration

Each stage ships alone and can be backed out. No stage needs the next.

| Stage | What | Back out | Measure before moving on |
|---|---|---|---|
| 0 | Fix the two defects in the current pipeline: reject handler; validate the whole composite before logging | Revert the commit | The reviewers' harnesses (`review-blind/jvm/reject.clj`, `exec.clj`) pass; a two-client e2e test for a refused edit |
| 1 (done 2026-12-25, without the double-write period; see [ADR 9](adr/0009-sqlite-op-log.md)) | `OpLog` protocol with a SQLite implementation and `seq`. Write to both Fluree v2 and SQLite, read from v2. Then export from v2, compare, switch reads. Then remove v2 and its JDK 17 pin | Reads stay on v2 until the comparison passes; v2 volume kept through a bake period | Ordered export from both stores is byte-identical (the SHA-256 method of `FLUREE_UPGRADE_PLAN.md`); server-side op time p95 under 10 ms |
| 2 | Protocol with `seq`, resume, idempotent resubmit, HTTP snapshot, event entities out of the client graph, IndexedDB snapshot and queue | Old protocol kept behind a version in `hello` for one release | Bytes sent on reconnect proportional to missed ops; cold and warm boot at 5,000 and 100,000 synthetic blocks in Firefox and Chrome on Android; edits made offline survive a reload |
| 3 | Fractional order keys; versioned saves with keep-both (3a); splices (3b, optional) | 3a and 3b are additive op types; keys migrate by one logged op per parent | Two clients typing in one block lose nothing over 1,000 randomized trials; concurrent inserts converge |
| 4 | Fluree v5 read model: container, projector, rebuild command, parity checker | Turn the projector off; delete the ledger | Rebuild time; projector lag p95 under 50 ms; sampled parity between server DataScript and Fluree is exact; memory within the set cap over a week; one Fluree version upgrade done by rebuild |
| 5 | Query, search, history and change-feed endpoints; MCP adapter | Remove routes | Latencies against the table in section 3 on the real graph; an agent session end to end |
| 6 | Only if wanted: per-user visibility | Feature flag | A test suite that tries to read a private page through every path: query, stream, snapshot, search, backlinks, history, presence |
| 7 | Decide whether Fluree becomes the system of record (option 1b) | Keep the SQLite log for a bake period | See "what would change the recommendation" |

History is preserved throughout because every stage keeps or rebuilds from the same ordered log.
The v2 ledger's contents move by the export and replay path Athens already has.

## 12. Risks, and what would change the recommendation

| Risk | Effect | Mitigation |
|---|---|---|
| Fluree v5 breaks format or API in a point release | Read model down | It is rebuildable; pin the image by digest; upgrade by rebuild |
| Fluree, the company or the project, stops | Read model frozen at a version that turns Apache 2.0 after four years | Data leaves as standard RDF (N-Quads export, 4.7 s per 300,000 blocks); the log never depended on it |
| Projector bug makes Fluree disagree with the graph | Wrong answers to agents | Parity checker; rebuild |
| Memory on a small cluster | Fluree took 3.1 GB during a bulk load with default settings | Cap the cache; measured 168 MB idle with a 512 MB cap. Behaviour under the cap during a large load was not measured |
| One file per commit | Many small files over years | Not measured over a long run; watch in stage 4 |
| The three-way text merge surprises users | Unexpected merged text | Keep-both on any overlap; stage 3b if it matters |
| The sync rewrite is the big job, not Fluree | Schedule | Stages 0 to 3 are ordered by user-visible benefit and each stands alone |

I would recommend **Fluree as system of record (1b)** instead if: v5 goes three months without a
storage-breaking release; stage 4 has run for a month with exact parity; a restore from Fluree's
own backup has been rehearsed; and the owner values one store over two more than the ability to
throw Fluree away.

I would recommend **no Fluree (option 4)** instead if: the owner does not want open-ended agent
queries, queryable history, or per-user visibility. Without those three, the server's DataScript
does everything Fluree would, with one less container.

I would revisit **Fluree in the browser** when its peer can write, works offline, is published,
and has been run on Firefox for Android.

## 13. Decisions for the owner

1. **Should the op log, not Fluree, be the system of record?** Recommended: yes, in SQLite, in
   its own file.
2. **Should Fluree v5 be adopted as a read model once the sync rewrite is in?** Recommended: yes,
   if agents are to query the graph freely or history is wanted; otherwise stop at stage 3.
3. **Do members get private pages and per-page sharing?** No recommendation; it is a product
   choice. "No" keeps the plan as written. "Yes" adds stage 6, which is the largest piece of
   work here, and should then be decided before stage 2 so page-scoped loading is designed in.
4. **Should concurrent edits in one block merge character by character (3b), or is "merge when
   clean, otherwise keep both" (3a) enough?** Recommended: 3a first.
5. **May the client keep a copy of the graph in IndexedDB on each device?** Recommended: yes; it
   is what makes offline and fast return visits possible. It does put graph content at rest on
   phones.
6. **Should the Fluree v2 container be removed at the end of stage 1, before any v5 work?**
   Recommended: yes.
7. **Should agents get a raw SPARQL endpoint, or only fixed tools?** Recommended: SPARQL
   `SELECT` behind Athens tokens, with a fuel limit.

## 14. What I could not determine

- The size of the live graph and log today. I did not read live data; the last recorded figure is
  2 events in August.
- The current server-side latency of an op, including the Fluree v2 append. It needs the running
  system's metrics.
- Browser numbers of any kind. DataScript load times are from a JVM; Android will be slower by a
  factor I did not measure. No Playwright or shadow-cljs runs were allowed.
- Anything about the wasm build beyond Fluree's own documents.
- Whether `/show` filters by policy when bearer-token authentication is on. With it off, it did
  not.
- Policies driven by a per-request list of allowed pages, erasure, Raft clusters, query peers,
  S3 storage, backup and restore with Fluree's pack format, signed transactions, SHACL, vector
  search, and GraphQL. All documented, none tested.
- Fluree under a long soak: index garbage collection, disk growth from one file per commit, and
  the 307 ms worst-case commit seen once on the large ledger.
- Whether BM25 search used its index in my test. The 304 ms figure may be improvable.
- The exact content of the breaking changes in v5.0.1 to v5.0.3; I have the release-page summary.
- The licence's reach for anything beyond self-hosting. Read it with counsel if Athens is ever
  offered as a hosted service.
- How well a three-way merge of short block text behaves in practice. It needs the stage 3
  trials.

## 15. Files

| Path | Content |
|---|---|
| `spike/gen.py` | Synthetic Athens-shaped graph generator (Turtle) |
| `spike/spike_latency.py`, `results/latency.json` | Commit latency, bursts, SSE events, commit fetch |
| `spike/spike_graph.py`, `results/graph5k.json`, `results/graph300k.json` | Load and query timings |
| `spike/spike_policy.py`, `results/policy.json` | What a policy hides |
| `results/history_*.json` | Delta between two `t` values |
| `spike/spike_sqlite.py`, `results/sqlite_baseline.json` | SQLite op-log baseline |
| `spike/ds/ds_baseline.clj`, `results/datascript_baseline.txt` | DataScript whole-graph baseline |
| `docs/` | Fluree's documentation as fetched (`llms-full.txt`) and the wasm and react READMEs |
| `dl/` | The v5.0.3 release archive, its checksum, and the extracted binary |
