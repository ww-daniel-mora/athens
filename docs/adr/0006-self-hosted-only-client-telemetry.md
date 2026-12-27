# Client telemetry stays self-hosted, never a third-party sink

Sentry was fully wired into the client (`core.cljs`'s `init-sentry`, spans
throughout `events.cljs` via `interceptors/sentry-span`) at the point this
ADR was first written, but only ever deliberately inert — `SENTRY_DSN`
defaulted to `""`, and the SDK no-ops when the DSN is empty. Turning it on,
even pointed at a self-hosted Sentry-compatible instance (GlitchTip,
self-hosted Sentry itself), was explicitly rejected: this app already runs
as a single Docker container plus Fluree, and standing up a whole second
service just to receive some client logs contradicts that design, not just
the letter of "self-hosted." Once this telemetry system existed as the real
replacement, the Sentry wiring itself was removed outright rather than left
inert indefinitely — see
[ADR-0007](./0007-event-id-as-correlation-id.md) for what replaced its
transaction-tracking role.

Instead, client-side warn/error events are forwarded to this app's own
existing backend and land in the exact same place every other server log
line already goes: stdout, captured by `docker compose logs athens` /
`docker logs`, via the logback `ConsoleAppender` already configured in
`src/clj/logback.xml`. No new service, no new dependency, no new log sink
to operate or secure.

## Endpoint and auth

`POST /api/v1/telemetry` is classified `:dual-auth` (session cookie or PAT,
same as every other real `/api/v1` data route — see
[ADR-0003](./0003-unified-api-v1-root-with-dual-authentication.md)), not
`:none`. This codebase has no rate-limiting or request-body-size middleware
anywhere — an unauthenticated telemetry sink would be a new, unbounded,
attacker-reachable free-text write surface with nothing to bound it beyond
this endpoint's own malli schema. The accepted cost: telemetry for errors
that happen before login, or after a session has just expired, is dropped
client-side rather than sent. That's acceptable for what this exists to
observe — bugs affecting authenticated mid-session use, not the login
screen itself.

## Logger name, not a new storage engine

Each entry is forwarded through `clojure.tools.logging`'s 4-arity `log`
macro with an explicit logger name, `"athens.client"`, rather than a name
inferred from the handler's own namespace. Every client-originated line is
therefore trivially distinguishable from server-originated ones with a
plain `grep athens.client` over the existing log stream — no new table, no
new query surface, no dashboard. `docker logs` is the intended way to read
this; a real telemetry UI is out of scope unless a concrete need for one
shows up later.

## Warn/error only, not every debug line

Only `:warn`/`:error`-level client signals are ever sent individually.
Debug/info-level signals populate a bounded in-memory breadcrumb buffer on
the client instead, attached as trailing context on the next warn/error.
This isn't just a volume judgment call: the backend's own logback root
level is `info` (`logback.xml`), so even if debug-level entries were
forwarded, they'd be silently dropped below the configured threshold on
arrival — forwarding them individually would be dead weight, not merely
noisy.

## Library choice: Telemere, not a bespoke transport or Timbre

The client-side implementation uses [Telemere](https://github.com/taoensso/telemere)
(taoensso's actively-maintained, stable-as-of-2025 successor to Timbre) —
pure Clojure/Script, no JS interop boundary for the logging API itself. Its
handler model (`add-handler!` with per-handler `:min-level` filtering and a
built-in `:limit` rate-limit option) replaces what would otherwise be
hand-rolled level-branching and rate-capping logic. `athens.lib.logging.core`'s
existing public API (`warn`/`error`/`debug`/`info`) is unchanged, so none of
the many existing call sites across the codebase needed to change — only
its `:cljs` implementation now delegates to Telemere internally instead of
raw `js/console.*`.
