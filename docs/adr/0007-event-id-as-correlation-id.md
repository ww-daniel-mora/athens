# `:event/id` is the correlation id across the client/backend boundary

[ADR-0006](./0006-self-hosted-only-client-telemetry.md) landed self-hosted
telemetry, and Sentry (never turned on, only ever inert scaffolding) was
then removed outright. Sentry's own transaction/span tracking
(`athens.utils.sentry`'s `tx-active`/`span-stack`,
`athens.common.sentry`'s `wrap-span`/`defntrace`) had been silently serving
one real purpose beyond the SDK it was bound to: giving developers a way to
tell, while reading logs, which lines belonged to the same client operation.
Removing it left a real gap worth closing, not just dead code worth
deleting.

## The id already exists — this is wiring, not invention

`:event/id` is already a client-generated UUID
(`athens.common.utils/gen-event-id`) assigned once per `:op/atomic` event in
`common_events.cljc`'s `build-atomic-event`, and it round-trips unchanged
through the WS protocol, the REST `/api/v1/ops` equivalent, and back on
accept/reject. The shared `.cljc` resolver
(`common_events.resolver.atomic/resolve-transact!`) already logs an
identical `"resolve-transact! event-id: ... took Xms"` line on *both* the
client and the server, since it's the same compiled source on both
runtimes. The backend's own diagnostic logging already carries `:event/id`
in most places (`web.clj`, `datascript.clj`). Closing the gap didn't need a
new id scheme — it needed the two remaining pieces to actually use the one
that was already there.

## Backend: SLF4J MDC, not hand-edited log call sites

The first version of this plan proposed manually appending
`", event-id:" id` to three specific `log/warn`/`log/error` calls in
`components/web.clj`'s `valid-event-handler` — the exact spots that, at the
time, were the only ones found to be missing it. That doesn't scale: it only
covers the call sites found by one grep, and silently misses any future log
line added anywhere else in the same call tree.

`clojure.tools.logging` auto-routes through SLF4J, and `logback-classic`
(already a dependency) is an SLF4J implementation with real MDC support.
`components/web.clj`'s `receive-handler` — which is the entire call tree for
one incoming WS message (`valid-event-handler` →
`presence-handler`/`atomic-op-handler` → the shared `.cljc` resolver) — runs
synchronously on a single thread; there's no `future`, `core.async` `go`, or
`agent` anywhere in that path that would break MDC's thread-local
semantics. So `receive-handler` binds `event-id` once via
`org.slf4j.MDC/put`/`.remove` around the whole message-processing body, and
`src/clj/logback.xml`'s pattern layout gained a `%X{event-id:-}` token
(the `:-` default keeps unrelated log lines, e.g. boot/health-check, from
printing a dangling `event-id=`). Every log line in that call tree — present
and future, not just the ones a grep happened to find — now carries the
correlation id for free.

## Client: an explicit tracker, not Telemere's own `*ctx*`

Telemere (the library backing `athens.lib.logging.core`'s CLJS
implementation, see ADR-0006) has an analogous per-signal context
mechanism: `taoensso.telemere/*ctx*`, a dynamic var whose value is baked
into every signal's `:ctx` field automatically. It was considered as a
direct client-side equivalent to the backend's MDC approach, and rejected
for a specific, verified reason: re-frame's async-flow tracking
(`events.cljs`'s `transact-async-flow`/`wait-for-rft`) spans multiple
separate event-loop ticks — an event is dispatched now, and its resolution
is driven by a *later*, separate re-frame dispatch. Dynamic-var bindings do
not survive across that gap in ClojureScript the way JVM thread-locals
survive a single-threaded synchronous call chain; there's no thread to
convey them across. Binding `*ctx*` around just the synchronous portion of
`:resolve-transact-forward` would not be in scope by the time a warn/error
fires from unrelated code later in that operation's lifecycle.

Instead, `athens.event-correlation` is a small, explicit tracker — the
direct, smaller-scoped successor to `athens.utils.sentry`'s
`tx-active`/`span-stack`, minus the SDK:

```clojure
(defonce in-flight (atom []))

(defn track!   [event-id] (swap! in-flight conj event-id))
(defn untrack! [event-id] (swap! in-flight (fn [ids] (vec (remove #{event-id} ids)))))
(defn current  [] (peek @in-flight))
```

It lives in its own leaf namespace rather than inside `athens.events` or
`athens.telemetry`, specifically to avoid a require cycle: `events.cljs`
needs to call into it, and `telemetry.cljs` needs to read from it, so
neither namespace can own it.

`events.cljs`'s `:resolve-transact-forward` calls `track!` at the start and
`untrack!` on every exit path (the invalid-event branch, the success
branch, and the exception branch) — the whole thing runs synchronously
within that one handler, and dispatching `:success-resolve-forward-transact`
does not represent a later network round-trip; it fires in the same tick.
`current` returns an ordered vector's most-recently-started still-in-flight
id — a best-effort guess, correct for the common 0-1-in-flight case, and
degrading gracefully (not incorrectly) when genuinely concurrent operations
overlap, matching why `wait-for-rft` itself keys state by `:event/id` rather
than event name.

`athens.telemetry`'s `base-entry` — the single place every telemetry entry
is built, whether from a `tel/log!` signal or a raw `window.onerror`
capture — reads `(event-correlation/current)` once. Every telemetry-emitting
call site already goes through this one function, so this is a single
injection point in the same spirit as the backend's MDC binding, even
though the underlying mechanism has to be different for the reason above.

## What "unify logging" ends up meaning

Not a redesign, and not a new correlation-id scheme. `:event-id=<id>` is now
the first, most grep-friendly token on both a client-forwarded telemetry
line (`api_v1/telemetry.clj`'s `format-entry`) and every backend log line
emitted while that same operation is being processed
(`logback.xml`'s `%X{event-id}`). One `grep event-id=<id>` across
`docker compose logs athens` surfaces both sides of one operation.
