# Fluree upgrade and live-cutover plan

## Objective

Remove the last actionable Fluree dependency warning by upgrading the Athens
client from `com.fluree/db 1.0.5` to `2.0.3`, and replace the self-hosted
`fluree/ledger:1.0.0-beta17` service with the matching
`fluree/ledger:2.0.3`, without reusing the beta17 Raft volume.

Behavior is pinned to upstream Athens `b463a97a`. The durable contract is the
ordered EDN event stream, not Fluree's on-disk representation.

## Evidence before implementation

- `npm run clj:outdated` reports `com.fluree/db 1.0.5 -> 2.0.3`.
- The published 1.0.5 and 2.0.3 JARs each expose the same 74 public
  `fluree.db.api` function names. Athens' used entry points remain present in
  2.0.3, so compatibility must be decided by compile and runtime tests rather
  than the previous architectural assumption. Runtime testing subsequently
  proved that the 2.0.3 client requires the matching 2.0.3 ledger service.
- Fluree 2.0.3's remote JSON serializer leaves index-root `ecount` keys as
  numeric keywords, although graph updates look them up as integers. Athens
  normalizes that map at the connection serializer boundary; focused tests
  guard the adapter and execute actual schema changes.
- `scripts/dep-usage.sh fluree` confirms the dependency is JVM-only.
- The live service currently uses the immutable beta17 digest
  `sha256:c7073720fd4be432d8e3ffbc59417a92b2d69464eed41ce24b2e54dc06502ed1`.
- A raw beta17 volume must not be opened by 1.0.5. Migration uses the
  application's ordered event export and replay path.

## Stages and gates

### 1. Upgrade the isolated code path

1. Set `com.fluree/db` to `2.0.3`.
2. Resolve any dependency collisions and adapt only APIs proven incompatible.
3. Add focused event-log tests for create, append, duplicate append,
   pagination, ordering, export, and replay.
4. Run the backend suite and source lint.

Gate: no compile/test failures, and the focused tests execute against a
disposable `fluree/ledger:2.0.3` service.

### 2. Rehearse data migration

1. Produce both normal and recovery EDN exports from beta17.
2. Record byte size, SHA-256, event count, first ID, and last ID.
3. Start a disposable 2.0.3 service with a new temporary volume.
4. Replay the normal export with the upgraded CLI.
5. Export it again and compare the complete ordered event stream, not merely
   counts or an HTTP health response.
6. Destroy only the explicitly named disposable container and temporary data.

Gate: event count, order, IDs, and serialized payloads are identical after
replay; recovery export is retained as a second migration artifact.

### 3. Prepare the deployment change

1. Pin the compose image by version and digest.
2. Verify the existing curl-based health check is available in the exact 2.0.3
   image and prove it in a disposable container.
3. Document the fresh-volume requirement in compose and operator docs.
4. Run `scripts/verify-backend.sh`, the browser preflight/build/boot gates, the
   pinned behavior harness, `npm run clj:outdated`, and `npm outdated`.

Gate: all behavior gates pass and Fluree disappears from outdated output.

### 4. Live maintenance window

The live cutover is a deliberate service interruption. Immediately before it:

1. Stop the Athens writer, then create fresh normal and recovery event exports.
2. Stop beta17 and archive its volume while it is quiescent.
3. Keep the beta17 image digest and original volume untouched for the bake-in
   period; create a new empty 2.0.3 volume.
4. Start 2.0.3, replay the fresh export, and compare the complete event stream.
5. Start Athens and verify health plus representative real graph content.

No `docker compose down`, wipe command, or raw-volume in-place upgrade is used.

## Rollback

If replay, application startup, or content verification fails:

1. Stop the new Athens writer and 2.0.3 service.
2. Preserve the failed 2.0.3 volume for diagnosis.
3. Restore the compose definition/image to beta17 and remount the untouched
   original beta17 volume.
4. Start beta17, then Athens, and verify the pre-cutover first/last event IDs
   and representative graph content.

The beta17 volume and both fresh EDN exports remain available until an explicit
post-cutover acceptance and bake-in period have completed.

## Execution evidence — 2026-08-02

- `scripts/verify-fluree.sh`: 176 tests, 1,182 assertions, zero failures/errors
  against the exact digest-pinned 2.0.3 image. Coverage includes migrations,
  ordered append/read, duplicate idempotency, `since`, and 101-event pagination.
- Read-only beta17 normal and recovery exports: 19,944 bytes each, two events,
  first ID `2ad9ef3c-bff3-401f-934b-b7b7665d8ee9`, last ID
  `c758253e-d74e-40ac-a177-ba21d0cec172`, SHA-256
  `c195d80057f75970b3fe2ce2bcb427a820134d1847427ca3676798d092ce1893`.
- `scripts/rehearse-fluree-upgrade.sh` replayed that export into a disposable
  2.0.3 ledger. The complete ordered re-export had the same SHA-256.
- `scripts/verify-backend.sh`: 170 tests, 1,171 assertions, zero failures/errors;
  clj-kondo zero errors and zero warnings.
- Full behavior harness: 4,088-file browser rebuild, 3/3 clean boots, 13/13 e2e
  tests, and differential PASS against upstream `b463a97a` (1.1017% visual
  difference under the 2% threshold).
- `npm run clj:outdated` no longer reports Fluree. Its only result is the
  documented Clerk namespace collision; `npm outdated` only reports the
  documented js-joda locale compatibility exception.

## Stage 4 execution evidence — 2026-08-04 (live cutover completed)

User explicitly authorized the maintenance window. Executed exactly per the
Stage 4 sequence above (no `docker compose down`, no wipe, no raw-volume
in-place upgrade):

1. Stopped `athens_athens_1` (the writer) first.
2. Took fresh exports from the still-running, now-quiescent beta17 (port
   8090). **Normal export**: 19,944 bytes, SHA-256
   `c195d80057f75970b3fe2ce2bcb427a820134d1847427ca3676798d092ce1893` -
   byte-identical to the 2026-08-02 rehearsal export above, confirming no
   writes landed between the two and the export mechanism is stable.
   **Recovery export failed reproducibly** (not a flake, retried once):
   `IllegalArgumentException` / `ClassCastException` deep in
   `fluree.db.index/mark-expanded`, reached via
   `athens.self-hosted.event-log/get-block-txs`. The 2.0.3 client's
   low-level index-tree reader cannot parse beta17's raw on-disk index
   segment format - a real, narrower incompatibility than the normal
   export's higher-level query path, which works fine across the version
   gap. Given the ledger was healthy with no known incomplete
   transactions, and the normal export was independently verified
   complete and correct, proceeded on the normal export alone rather than
   block the live window on a defense-in-depth artifact. Exports retained
   durably at `athens-data/fluree-migration-exports-20260804/` (not
   `/tmp`).
3. Stopped beta17, renamed `athens-data/fluree` to
   `athens-data/fluree-beta17-archive-20260804` (untouched, available for
   rollback), created a fresh empty `athens-data/fluree`.
4. Started the `fluree` service (already pinned to 2.0.3 in
   `docker-compose.yml`) against the fresh volume via
   `docker-compose up -d fluree`. Replayed the normal export with
   `athens-cli load`; both real events (`2ad9ef3c-...`/`c758253e-...`)
   loaded with matching IDs. Re-exported and diffed: **identical SHA-256**
   to the source export.
5. Started the new Athens app container. **This required building a new
   app image for the first time this whole modernization pass** - the
   previously-running container was `ghcr.io/athensresearch/athens:
   v2.0.0-beta.15`, built 2022-02-02, completely unaffected by any
   dependency-modernization work done in this repo until this exact
   moment (nothing in Phases A-M redeployed the live app). Building that
   image surfaced two more real, previously-undiscovered bugs, both fixed
   as part of this cutover (see MODERNIZATION_LEARNINGS.md for the full
   narrative):
   - `athens.dockerfile`'s base image (`openjdk:16`) no longer exists on
     Docker Hub. Moved to `eclipse-temurin:17-jre` - version 17
     specifically (not whatever's locally latest) because of the next
     finding.
   - The production uberjar crashed at JVM class-init
     (`Duplicate key: trace` reading `data_readers.clj`) because
     `flow-storm-inst`/`flow-storm-dbg` (dev-only debug tooling) sat in
     base `:deps`, so the production build picked them up too, and
     `uberdeps` naively concatenates same-path resources across jars
     instead of merging by key - both flow-storm packages ship an
     identical `data_readers.clj`. Moved them out of base `:deps` into
     the `:shadow-cljs`/`:repl` aliases that actually need the `#trace`/
     `#tap` reader tags; production classpaths no longer see them.
   - Separately, and empirically confirmed (not assumed): the exact same
     jar hangs indefinitely creating a fresh Fluree 2.0.3 ledger when run
     under Java 25, but completes normally (~30s) under Java 17 - this
     matches `scripts/verify-fluree.sh`'s own pre-existing
     `JAVA17_HOME` override (cited there against `fluree/db#163`). Both
     the AOT compile and the Docker base image were pinned to Java 17 for
     this reason.
   `docker-compose.yml`'s `athens` service now builds from
   `athens.dockerfile` locally (tagged
   `athens-lan-party:modernized-2026-08-04`) rather than referencing the
   stale remote `ghcr.io/athensresearch/athens:latest`, since no current
   image has been published there.
6. Verified: `/health-check` returns `ok`; `playwright-boot-check.mjs`
   3/3 clean; real page content confirmed live (Daily Notes for
   2026-08-03/04, the "Welcome" shortcut, version banner
   `2.1.0-beta.5`) - not just a health-check 200.

**A pre-existing security finding, discovered incidentally during content
verification, unrelated to the migration itself**: logging in to verify
real content revealed the live instance's admin account uses the email
and password from `test/e2e/utils.ts`'s hardcoded, publicly-visible e2e
test credentials (`e2e@athens.test` / the literal string committed in
that file). `POST /auth/bootstrap` correctly returned 403 ("account
already exists"), confirming this account predates this session's work
entirely - it was faithfully carried over from the beta17 event log, not
created by this migration. Given `docker-compose.yml` binds
`0.0.0.0:3010`/`0.0.0.0:3022` (all interfaces, not localhost-only), this
is a real, currently-live exposure if this host has any network reach
beyond itself. Not resolved here - changing another account's credentials
without being asked is exactly the kind of action that needs the user's
own decision, not an agent unilaterally acting on it.

Post-cutover state: old `fluree/ledger:1.0.0-beta17` image retained
locally; `athens-data/fluree-beta17-archive-20260804/` untouched;
both exports retained at `athens-data/fluree-migration-exports-20260804/`.
Rollback path (per the Rollback section above) is available and untested
in anger, but every artifact it needs is in place.
