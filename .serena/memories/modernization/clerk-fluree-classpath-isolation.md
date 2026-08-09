# Clerk/Fluree classpath isolation

Latest Clerk (`83248053c8a55234c64fa1899d4b1b55e65b0893`) and `com.fluree/db 2.0.3` cannot share Athens' normal JVM classpath: both dependency graphs publish incompatible `alphabase.*` resources. With both present, Fluree's `alphabase.bytes` wins and latest Clerk fails compiling `multiformats/hash.cljc` with `No such var: b/from-string`.

Clerk is used only in `dev/notebooks`. Keep it out of top-level `:deps`; compose `:notebooks-deps` with `:replace-deps` and `:replace-paths` so notebook commands contain only Clojure, Instaparse, current Clerk, `src/cljc`, and `dev/notebooks`. Verify `clojure -A:notebooks-deps -Spath` contains mvxcvi/alphabase but no Fluree.

Current Clerk custom viewer lists must use `(clerk/add-viewers [...])` to retain collection/default viewers, and browser `:render-fn` values must be quoted forms. Use `clerk/build!`, not deprecated `build-static-app!`. `npm run notebooks:static` is the executable compatibility check.