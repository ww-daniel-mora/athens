# Observability: Prometheus metrics design

> Written 2026-07-31. Design doc for Part 2 of the code-quality/observability/MCP
> initiative — implementation follows in subsequent commits, instrumented and
> verified in stages rather than all at once.

## Current state (confirmed by reading the code, not assumed)

- Web server: **http-kit** + **compojure**
  (`src/clj/athens/self_hosted/components/web.clj`). Routes: `GET /` (static
  client), `GET /health-check` (line 128 — returns a static 200 `"ok"`
  unconditionally, no actual Fluree/DataScript check — see "Bug fixed in this
  pass" below), `GET /ws` (the single WebSocket endpoint carrying all
  `:presence/*` and `:op/atomic` traffic), and a feature-flagged `/api/*`
  (`web/api.clj`, off by default via `config.default.edn`).
- **No cross-cutting middleware** wraps the handler today — no request
  logging, no timing, nothing metrics-shaped exists anywhere in the codebase.
- **No observability library present** in `deps.edn` (confirmed via grep — no
  metrics/prometheus/dropwizard/statsd/micrometer dependency).
- Connected clients: `src/clj/athens/self_hosted/clients.clj` — a single
  `defonce clients (atom {})` (channel → session), with `add-client!`/
  `remove-client!`/`get-client-sessions`. `(count @clients)` is a ready-made
  active-connections gauge source.
- Write/event throughput funnels through one choke point:
  `src/clj/athens/self_hosted/web/datascript.clj`'s `exec!` — Fluree
  event-log write, then DataScript apply, then optional disk persist, all
  under a single global lock (`single-writer-guard`). Reached from both the
  WebSocket path (`atomic-op-handler`) and the (currently-disabled) REST path
  (`api.clj`'s write handler). One call to `exec!` = one logical "event
  processed" unit, and it already distinguishes accepted vs. rejected via its
  return value.
- Fluree calls are thin, currently-uninstrumented wrappers in
  `self_hosted/fluree/utils.clj` (`transact!`, `query`).
  `event_log.clj`'s `add-event!` has its own retry/backoff loop already (see
  [`docs/CODE_QUALITY_FINDINGS.md`](./CODE_QUALITY_FINDINGS.md) — flagged
  there as clean, well-named code) — a natural place to add a retry counter,
  since the retry path is already a distinct branch, not new logic.
- Component wiring (`self_hosted/core.clj`): `:config → :fluree → :datascript
  → :webserver → :nrepl`. A new `:metrics` component slots in right after
  `:config`, gets `component/using`'d into `:webserver` (to wrap the handler
  and expose `/metrics`) and optionally into `:fluree`/`:datascript` for
  direct instrumentation at the source.
- Logging (`athens.common.logging`) is plain unstructured string
  concatenation today — no MDC/structured fields to correlate with metric
  labels. Not blocking for this pass, but worth knowing metrics and logs
  won't be joinable by request/event id yet.

## Library choice: `clj-commons/iapetos`

[iapetos](https://github.com/clj-commons/iapetos) is the standard idiomatic
Clojure wrapper around the official Prometheus Java client, actively
maintained under clj-commons. Confirmed API surface (from the actual
README): `prometheus/collector-registry`, `prometheus/counter`/`gauge`/
`histogram`/`summary`, `prometheus/register`/`register-lazy`,
`prometheus/inc`/`observe`/`set`, the `prometheus/with-duration` macro for
wrapping a body with a histogram observation,
`iapetos.collector.ring/wrap-metrics` for automatic HTTP request/latency/
exception metrics on a Ring-shaped handler, `iapetos.export/text-format` for
the `/metrics` text response, `prometheus/subsystem` for scoped registries
(e.g. a `fluree` subsystem), and `iapetos.collector.jvm`/`iapetos.collector.ranger`
for standard JVM/process collectors.

**Caveat found in research, not assumed away**: iapetos' Ring collector
targets Ring-handler shape. That covers `/health-check` and `/` cleanly, but
Athens' `/ws` (raw http-kit `as-channel`, not Ring-shaped) and the
event-processing pipeline need hand-instrumentation at the `exec!`/
`add-event!` call sites directly — not auto-derived from middleware. This is
expected, not a blocker.

## Metrics design

Naming follows [Prometheus's own conventions](https://prometheus.io/docs/practices/naming/):
base units (`_seconds` not `_ms`, `_bytes` not `_kb`), `_total` suffix on
counters, and **bounded label cardinality only** — no user identifiers as
labels. This is a real, specific risk here: `clients.clj` sessions carry a
`username`, and it would be easy to accidentally label a metric by it. Every
label set below is drawn from a small fixed enum (event types, route names,
op names, HTTP status codes) — never a username, page title, or block uid.

**`athens_` prefix on Athens-specific metrics, no prefix on the generic
HTTP/RED metrics** (implementation-time correction from this doc's original
"every metric gets `athens_`" — confirmed against the real
`iapetos.collector.ring` source): `wrap-metrics`'s `http_requests_total`/
`http_request_latency_seconds`/`http_exceptions_total` names are hardcoded by
the library, not configurable via a prefix/subsystem option short of writing
custom collectors to replace the library's own convenience function — and
un-prefixed `http_*` names are themselves a standard, widely-recognized
Prometheus convention (Prometheus's own `job`/`instance` labels already
disambiguate which service a metric came from). Not worth fighting the
library for a cross-app dashboard's sake. The Athens-domain-specific metrics
(WebSocket, event-processing, Fluree, DataScript) keep the `athens_` prefix
since there's no pre-existing convention for them to follow instead.

Standard **RED** (Rate/Errors/Duration) metrics cover the request-shaped
surface; Athens-specific **USE** (Utilization/Saturation/Errors) metrics cover
its actual backing resources (the WebSocket connection pool, the Fluree
ledger, the DataScript in-memory graph).

### Standard / RED

| Metric | Type | Labels | Source |
|---|---|---|---|
| `http_requests_total` | counter | `path`, `method`, `status`, `statusClass` | `iapetos.collector.ring/wrap-metrics` |
| `http_request_latency_seconds` | histogram | `path`, `method`, `status`, `statusClass` | `iapetos.collector.ring/wrap-metrics` |
| `http_exceptions_total` | counter | `path`, `method` | `iapetos.collector.ring/wrap-metrics` |
| `jvm_*`/`process_*` (threads, GC, memory pools, CPU) | various | — | `iapetos.collector.jvm/initialize` |

### Athens-specific / USE

| Metric | Type | Labels | Source |
|---|---|---|---|
| `athens_websocket_connections_active` | gauge | — | `(count @clients)`, updated in `add-client!`/`remove-client!` |
| `athens_websocket_messages_total` | counter | `type`, `direction` (`in`/`out`) | existing `:event/type` enum in `web.clj`'s receive handler and `clients.clj`'s `send!` |
| `athens_event_processed_total` | counter | `status` (`accepted`/`rejected`) | wraps `web/datascript.clj`'s `exec!` — status is already `exec!`'s own return distinction |
| `athens_event_processing_duration_seconds` | histogram | — | wraps `exec!` |
| `athens_datascript_conn_datoms` | gauge | — | `(count (:eavt @conn))` — confirmed O(1) (persistent-sorted-set implements `Counted`), sampled on every `exec!` call rather than a fixed timer, which is actually more useful for this gauge (updates exactly when the graph changes) |
| `athens_fluree_operation_duration_seconds` | histogram | `op` (`transact`/`query`) | **declared, not yet wired up** — see "Deferred" below |
| `athens_fluree_write_retries_total` | counter | — | **declared, not yet wired up** — see "Deferred" below |

### Deferred: Fluree-specific instrumentation

`athens_fluree_operation_duration_seconds`/`athens_fluree_write_retries_total`
are registered (so they exist as a documented contract) but not yet
incremented anywhere. Instrumenting them properly means touching
`fluree/utils.clj`'s `transact!`/`query` — but those are *generic*,
widely-shared utilities called from many places across the backend (reads in
`common_db.cljc`, `event_log.clj`, etc.), not just the single-writer write
path. Threading a metrics call through there either means instrumenting
every caller's concern indiscriminately (reads and writes alike, most of
which aren't part of the USE story this metric is meant to tell) or
restructuring `event_log.clj`'s already-isolated `add-event!` retry loop in
a way that breaks its existing arity conventions and touches its handful of
callers (`web/datascript.clj`, `save_load.clj`, a test) for a signature
change unrelated to what those callers actually care about. Both are real
costs worth a separate, focused pass rather than folding into this one —
noted here explicitly rather than silently shipping less than designed.

## Bug fixed in this pass: `/health-check`

`web.clj`'s old `health-check-route` returned a static `200 "ok"` regardless
of whether Fluree or DataScript were actually reachable. Already flagged
independently in [`docs/CODE_QUALITY_FINDINGS.md`](./CODE_QUALITY_FINDINGS.md)
(finding #4) as a naming/correctness issue as much as an operational one — a
health check that doesn't check health. **Fixed**: `make-health-check-route`
now runs a cheap, read-only DataScript query (`d/q` against `:conn`, proving
the conn is actually queryable) and confirms Fluree's connection was
established at startup (`:conn-atom`, skipped entirely in `:in-memory?`
mode, where there's no Fluree connection at all by design) — returns `503`
with a body naming which dependency failed if either check fails.

## Implementation plan (separate, verified commits)

1. **Done.** Added `clj-commons/iapetos` to `deps.edn`, a `:metrics` Stuart
   Sierra component exposing the registry, wired into `:webserver`, a manual
   `GET /metrics` route. No metrics recorded yet — just the skeleton,
   registry, and route.
2. **Done.** Standard/RED metrics: `iapetos.collector.ring/wrap-metrics`
   now wraps the whole Ring handler (replacing the manual `/metrics` route —
   `wrap-metrics` serves it itself), plus the standard JVM/process
   collectors via `iapetos.collector.jvm/initialize`.
3. **Done** (except the deferred Fluree metrics above). Athens-specific/USE
   metrics instrumented at the call sites in the table; `/health-check` fixed
   to perform the real dependency check. The metrics registry is read via a
   `defonce` atom in `athens.self-hosted.components.metrics` set by the
   component's start/stop, rather than threaded as a function argument
   through every call site — matches the existing precedent of shared
   cross-cutting state in this codebase (e.g. `clients.clj`'s own bare
   `defonce` atom for connected-client tracking), and avoids a signature
   change cascading through several files just to pass a registry reference
   around. Every recording call site is nil-safe (`metrics/inc!` etc. no-op
   when the registry isn't set, e.g. in unit tests that never boot the full
   component system).

Each commit verified via the backend test suite (`npm run server:test`) plus
a real scrape check against an isolated backend instance, including a real
Playwright-driven WebSocket session (`scripts/playwright-boot-check.mjs`) to
confirm the WebSocket/event-processing metrics actually record real activity,
not just that the code compiles — matching the verification discipline
already established for the dependency-modernization work.
