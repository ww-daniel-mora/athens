# Fluree 2.0.3 upgrade

- Athens now targets `com.fluree/db 2.0.3` and matching `fluree/ledger:2.0.3` digest `sha256:c066eecae7200a83bcf960a1705476f10050b8dedd43cd806488e4d518e4d3b3`.
- Direct inspection found the same 74 public `fluree.db.api` names in 1.0.5 and 2.0.3. Runtime tests proved client 2.0.3 does not work with ledger 1.0.5; use the matching server.
- Fluree 2.0.3 remote JSON deserialization returns index-root `:ecount` with numeric keyword keys (for example `:0`) while graph updates expect integer keys. `athens.self-hosted.fluree.serde/NormalizingJsonSerializer` delegates the StorageSerializer protocol and normalizes only this map. Every production/test connection must use `serde/json-serde`.
- `scripts/verify-fluree.sh` runs integration tests against an exact disposable image and never compose/live data. Latest result: 176 tests, 1,182 assertions, zero failures/errors, including duplicate writes and a 101-event pagination boundary.
- Migrate beta17 only by ordered EDN export/replay into a fresh volume. Never open/reuse beta17 Raft data with 2.0.3. `scripts/rehearse-fluree-upgrade.sh` proves complete ordered equality.
- 2026-08-02 read-only live export: 2 events, 19,944 bytes, first `2ad9ef3c-bff3-401f-934b-b7b7665d8ee9`, last `c758253e-d74e-40ac-a177-ba21d0cec172`, SHA-256 `c195d80057f75970b3fe2ce2bcb427a820134d1847427ca3676798d092ce1893`. Disposable replay re-export was byte-identical.
- Live beta17 stack/volume remained untouched. Follow `plans/archive/FLUREE_UPGRADE_PLAN.md`; require explicit maintenance-window approval before stopping writers or using docker compose.
- `npm run clj:outdated` no longer reports Fluree. Clerk remains pinned because newer Clerk and Fluree both provide `alphabase.bytes`.