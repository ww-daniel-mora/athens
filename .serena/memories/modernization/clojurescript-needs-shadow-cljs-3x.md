# ClojureScript 1.12.x requires shadow-cljs 3.x, not 2.28.23

Attempted to bump `org.clojure/clojurescript` 1.11.60 -> 1.12.145 alongside
`org.clojure/clojure` 1.11.1 -> 1.12.5 as part of Phase B.2's low-risk batch
(per the old plan draft, which grouped them). This breaks the build hard,
immediately, on the very first `shadow-cljs watch` invocation - not a
runtime issue, a classloading crash before any app code even compiles:

```
Execution error (NoSuchFieldError) at shadow.build.closure.JsInspector/getFileInfo (JsInspector.java:199).
Class com.google.javascript.rhino.Node does not have member field 'com.google.javascript.rhino.Node$Prop PARSE_RESULTS'
```

Root cause, confirmed via `clojure -Stree | grep -i closure`: ClojureScript
1.12.145 pulls a newer `org.clojure/google-closure-library` which pulls
`com.google.javascript/closure-compiler v20250820`. `thheller/shadow-cljs`
2.28.23 itself pins `com.google.javascript/closure-compiler-unshaded
v20240317`. Two different Closure Compiler artifacts (unshaded vs. not, and
~14 months apart) end up on the same classpath, both defining
`com.google.javascript.rhino.Node`, and the JVM loads whichever class file
wins - producing a field that doesn't exist on the other version's
expectations.

**This is exactly why the plan sequences Phase D (shadow-cljs 2.28.23 ->
3.4.11) before touching ClojureScript's own version** - discovered here a
phase earlier than planned, via a real crash instead of foresight, but it
confirms the ordering was right. Resolution taken: reverted
`org.clojure/clojurescript` back to `1.11.60` for now (kept
`org.clojure/clojure` alone at `1.12.5`, which has no Closure Compiler
dependency itself and rebuilt/booted clean in isolation). The
ClojureScript bump moves to land *together with* the shadow-cljs 3.4.11
bump in Phase D, not before it.

**Rule for Phase D**: when finally bumping shadow-cljs to 3.4.11, bump
ClojureScript to current latest in the same change and re-run
`clojure -Stree | grep -i closure` first to confirm only one
`closure-compiler*` version remains on the classpath before attempting a
rebuild.

See `mem:modernization/plan-v2-overview` and `plans/archive/MODERNIZATION_LEARNINGS.md`'s
Phase B section.
