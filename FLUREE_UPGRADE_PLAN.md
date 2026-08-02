# Fluree upgrade and live-cutover plan

## Objective

Remove the last actionable Fluree dependency warning by upgrading the Athens
client from `com.fluree/db 1.0.5` to `2.0.3`, and replace the self-hosted
`fluree/ledger:1.0.0-beta17` service with the last 1.x ledger image,
`fluree/ledger:1.0.5`, without reusing the beta17 Raft volume.

Behavior is pinned to upstream Athens `b463a97a`. The durable contract is the
ordered EDN event stream, not Fluree's on-disk representation.

## Evidence before implementation

- `npm run clj:outdated` reports `com.fluree/db 1.0.5 -> 2.0.3`.
- The published 1.0.5 and 2.0.3 JARs each expose the same 74 public
  `fluree.db.api` function names. Athens' used entry points remain present in
  2.0.3, so compatibility must be decided by compile and runtime tests rather
  than the previous architectural assumption.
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
disposable `fluree/ledger:1.0.5` service.

### 2. Rehearse data migration

1. Produce both normal and recovery EDN exports from beta17.
2. Record byte size, SHA-256, event count, first ID, and last ID.
3. Start a disposable 1.0.5 service with a new temporary volume.
4. Replay the normal export with the upgraded CLI.
5. Export it again and compare the complete ordered event stream, not merely
   counts or an HTTP health response.
6. Destroy only the explicitly named disposable container and temporary data.

Gate: event count, order, IDs, and serialized payloads are identical after
replay; recovery export is retained as a second migration artifact.

### 3. Prepare the deployment change

1. Pin the compose image by version and digest.
2. Replace the curl-based health check with a command available in the 1.0.5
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
   period; create a new empty 1.0.5 volume.
4. Start 1.0.5, replay the fresh export, and compare the complete event stream.
5. Start Athens and verify health plus representative real graph content.

No `docker compose down`, wipe command, or raw-volume in-place upgrade is used.

## Rollback

If replay, application startup, or content verification fails:

1. Stop the new Athens writer and 1.0.5 service.
2. Preserve the failed 1.0.5 volume for diagnosis.
3. Restore the compose definition/image to beta17 and remount the untouched
   original beta17 volume.
4. Start beta17, then Athens, and verify the pre-cutover first/last event IDs
   and representative graph content.

The beta17 volume and both fresh EDN exports remain available until an explicit
post-cutover acceptance and bake-in period have completed.
