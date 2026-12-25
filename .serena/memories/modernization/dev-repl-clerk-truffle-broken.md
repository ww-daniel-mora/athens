# Dev (go)/(reset) REPL workflow currently broken — pre-existing, not caused by any Phase B bump

Discovered 2026-08-01 while trying to verify the `com.stuartsierra/component`
1.0.0→1.2.0 bump per the plan's "real (go)/(reset) cycle" requirement.

**Symptom**: `(require 'user) (in-ns 'user) (go)` (or `dev.clj`'s equivalent)
crashes with:
```
:error-while-loading nextjournal.clerk.hashing
Execution error (NoSuchMethodError) at com.oracle.truffle.api.library.LibraryFactory/ensureLibraryInitialized
'void sun.misc.Unsafe.ensureClassInitialized(java.lang.Class)'
```
right after `athens.self-hosted.core`'s "Building new system map" log line —
i.e. during/immediately after system startup, not during a later
`tools.namespace.repl/refresh`.

**Confirmed unrelated to the component/component.repl bump**: reproduced
identically with `component` pinned back to `1.0.0`/`component.repl` back to
`0.2.0` (the pre-bump versions). Same crash, same location, both ways.

**Likely cause, not fully chased down**: `dev/clj/dev.clj` requires
`com.stuartsierra.component.repl`; something in that require chain (or in
loading `user.clj`/`dev.clj` at all, since `io.github.nextjournal/clerk` is
a direct `deps.edn` dependency) ends up touching `nextjournal.clerk.hashing`,
which pulls in a GraalVM Truffle library whose expected `sun.misc.Unsafe`
method signature doesn't exist on whatever JDK this sandboxed dev
environment is actually running. Never isolated further than "not
component's fault" — worth a real investigation if the dev REPL workflow
(`(go)`/`(reset)`) is ever actually needed, or when clerk's own SHA gets
bumped in Phase L (see `plans/archive/DEPENDENCY_MODERNIZATION_PLAN.md`).

**Workaround used for backend verification throughout this pass**: boot the
system directly via `(alter-var-root #'athens.self-hosted.core/system
component/start)` in a scratch script (bypassing `user.clj`/`dev.clj`
entirely) instead of `(go)` - this path does NOT hit the clerk/Truffle
crash and has been used successfully all session for isolated-backend
checks.