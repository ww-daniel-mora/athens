# Observability metrics — Plan D (USER_SETTINGS_PLAN_V3.md Section 5)

**Status: Implemented and verified.** All four items in "Proposed scope
for this pass" below have landed: Fluree write-path duration/retries,
page/block/reference creation counts, auth outcome counts, and the
instance-version gauge (backed by a build-time version resource, see
`scripts/generate-version-resource.mjs` and
`athens.self-hosted.version`). Each was confirmed against a real scrape
of a running backend, not just compiled. Avatar/Gravatar metrics remain
explicitly deferred, blocked on Plan C.

Builds directly on `docs/OBSERVABILITY.md` ("Part 2 of the
code-quality/observability/MCP initiative") rather than starting fresh —
that doc's 3-step staged plan is now fully Done, including the item it
had left deferred.

## What already exists (verified by reading the code, not assumed)

`src/clj/athens/self_hosted/components/metrics.clj` is a real,
already-shipped `iapetos`-based Prometheus registry: a Stuart Sierra
component, a nil-safe `registry-atom` + `inc!`/`observe!`/`gauge-set!`
helper pattern, wired into `:webserver`, serving `/metrics` via
`iapetos.collector.ring/wrap-metrics`. Currently registered:
`athens/websocket-connections-active` (gauge), `athens/websocket-messages-total`
(counter, `:type`/`:direction`), `athens/event-processed-total` (counter,
`:status`), `athens/event-processing-duration-seconds` (histogram),
`athens/datascript-conn-datoms` (gauge), `athens/invitation-email-deliveries-total`
(counter, `:status`/`:error`), `athens/invitation-email-retries-total`
(counter). Standard `http_*`/`jvm_*`/`process_*` metrics come free from
`iapetos.collector.ring`/`iapetos.collector.jvm`.

**One item is explicitly deferred, not done**: `athens/fluree-operation-duration-seconds`
(labels `:op`) and `athens/fluree-write-retries-total` are *declared* in the
registry but never incremented anywhere. `OBSERVABILITY.md`'s own reasoning
for the deferral: `fluree/utils.clj`'s `transact!`/`query` are generic,
shared by many callers beyond the single-writer write path (reads in
`common_db.cljc`, `event_log.clj`, etc.) — instrumenting there
indiscriminately covers reads that aren't part of the intended USE story,
or requires restructuring `event_log.clj`'s already-isolated `add-event!`
retry loop and touching its few callers for an unrelated signature change.

The single-writer choke point (`web/datascript.clj`'s `exec!`) is already
instrumented for `event-processed-total`/`event-processing-duration-seconds`
and already distinguishes accepted vs. rejected via its own return value —
this is the natural, already-proven hook point for the new page/block
-creation metrics below, not new plumbing.

## What V3 Section 5 adds beyond the existing design

- Page/block/reference creation counts, "derived from pre-transaction
  state and incremented only after acceptance" — extends the *existing*
  `exec!` hook, doesn't need a new one. Bounded labels only (op type, not
  titles/uids).
- Authentication outcome counts (success/failure by classified reason,
  never username/email).
- Avatar upload/processing/rejection/cleanup duration and outcomes, and
  Gravatar success/not-found/transient-failure/retry counts — **blocked on
  Plan C (avatars/Gravatar) existing**; there's nothing to instrument yet.
  Scope these out of this plan's first pass explicitly rather than leaving
  them as unaddressed bullets.
- Instance build/version info (a single `info`-style gauge with a fixed
  `version` label — the simplest item here, sourced the same place
  `athens.util/athens-version` already reads from client-side, but this is
  a backend metric, so it needs its own backend-side version constant or
  build-time inject, not a reuse of the frontend `goog-define`).

## Proposed scope for this pass (unblocked work only)

1. **Fluree instrumentation** (the deferred item) — **decided: scope
   narrowly to `event_log.clj`'s `add-event!` write/retry path only**
   (option 2 — write-path health, not general Fluree call volume; read
   latency stays uninstrumented). Concrete hook points, confirmed by
   reading `add-event!` (`event_log.clj:131-166`):
   - `athens/fluree-write-retries-total` — `metrics/inc!` once inside the
     `:timed-out` cond branch (lines 148-156), right before the
     `(recur (dec retries-left))` — one increment per backoff-and-retry
     cycle, not per final outcome.
   - `athens/fluree-operation-duration-seconds` (`:op "add-event"`) —
     wrap only the actual blocking call, `(async/<!! (athens.async/with-timeout
     ch timeout :timed-out))` (line 144), via `prometheus/with-duration`
     (confirmed available per `OBSERVABILITY.md`'s iapetos API notes) — not
     the whole retrying loop, since that would fold artificial backoff
     sleep time into what's meant to be a genuine operation-duration
     signal.
2. **Page/block/reference creation counts** — extend the `exec!` wrapper
   to also derive and record these from the accepted op's pre-transaction
   diff (the same `graph-ops/ops->new-page-titles`/`ops->new-block-uids`/
   `structural-diff` functions the old client-side reporting code used to
   call for an equivalent count — those functions themselves were never
   removed, only their client-side call sites for PostHog dispatch; reuse
   them server-side here where the signal actually belongs).
3. **Auth outcome counts** — hook into the existing session/PAT
   verification path(s), classified status only.
4. **Instance version gauge** — simplest item, no dependencies.
5. Explicitly defer avatar/Gravatar metrics to land alongside Plan C.

## Verification

- `npm run server:test`.
- Real scrape check against an isolated backend (`scripts/isolated-backend.sh`),
  confirming each new metric actually increments from real activity — not
  just that the code compiles — matching `OBSERVABILITY.md`'s own stated
  verification discipline (a real Playwright-driven session via
  `scripts/playwright-boot-check.mjs` for the event-processing-linked
  metrics).
- Confirm no bounded-label violation: grep the diff for any label sourced
  from a title/uid/email/username before landing.
