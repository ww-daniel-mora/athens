# ClojureScript 1.12.x requires shadow-cljs 3.x, not 2.28.23

Attempted to bump `org.clojure/clojurescript` 1.11.60 -> 1.12.145 alongside
`org.clojure/clojure` 1.11.1 -> 1.12.5 in one change. This breaks the build hard,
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

**ClojureScript's version moves together with shadow-cljs's, never before it.**

**Rule**: when bumping shadow-cljs, bump
ClojureScript to current latest in the same change and re-run
`clojure -Stree | grep -i closure` first to confirm only one
`closure-compiler*` version remains on the classpath before attempting a
rebuild.
