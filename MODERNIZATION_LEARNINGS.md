# Modernization learnings log

Companion to `DEPENDENCY_MODERNIZATION_PLAN.md`. One entry per phase, written
when the phase actually lands — what changed, what broke and the real root
cause (not just "reverted"), what was verified and how. Findings worth a
future session knowing before touching the same area again also get written
as a Serena project memory (`mcp__serena__write_memory`); this file is the
human-readable narrative, the memories are the structured/greppable index.

Started 2026-08-01, after diagnosing why the first modernization pass
(`MODERNIZATION_PLAN.md`) under-delivered against its own "inviolate"
dependency-currency goal — see `DEPENDENCY_MODERNIZATION_PLAN.md`'s Context
section for the full retrospective.

---

## Phase A — GitHub Actions (DONE, 2026-08-01)

All version numbers verified live against each action's GitHub releases API
(`curl https://api.github.com/repos/<owner>/<repo>/releases/latest`) at
execution time, not assumed from the plan doc — `gh` itself had stale/bad
local credentials in this environment, unauthenticated REST calls worked
fine for these public repos.

Bumped, one family per commit: `actions/checkout` v2→v7 (8 occurrences),
`actions/cache` v2→v6 (4 occurrences across `build.yml` + both
`custom-actions/*`), `actions/upload-artifact` v2→v7 +
`actions/download-artifact` v2→v8 (bumped **together**, deliberately — v4+
of both moved to a new storage backend and can't interoperate with
artifacts from v2/v3 in the same run), `docker/{build-push,login,metadata,
setup-buildx,setup-qemu}-action` to current majors, `amondnet/vercel-action`
v20→v42, `actions/setup-java` v2→v5, `DeLaGuardo/setup-clojure` 3.5→13.6.1
(plus its own `cli:` parameter, the Clojure CLI launcher itself —
1.10.3.986→1.12.5.1664, separate from `deps.edn`'s `org.clojure/clojure`
library version).

**Real, previously-unflagged finding**: `custom-actions/node-env/action.yml`
used the `::set-output name=dir::...` workflow command, which GitHub fully
disabled for all workflows in mid-2023 (deprecated Oct 2022) unless a repo
opts back into `ACTIONS_ALLOW_UNSECURE_COMMANDS` (this one doesn't). This
step — the yarn-cache-dir lookup, feeding every job that uses `node-env`
(`test`, `e2e`, `build-app`, `release-server`) — has very likely been
silently erroring on every GitHub-hosted CI run for a long time. Fixed by
switching to the current `$GITHUB_OUTPUT` file mechanism; output name and
consumer (`steps.yarn-cache-dir-path.outputs.dir`) unchanged. This is
exactly the kind of thing `npm run clj:outdated`/`npm outdated` can't
surface at all — CI infra bugs don't show up in a dependency-outdated
report, only in actually reading the files.

**Deliberately left alone**: `ncipollo/release-action@v1` — already
tracking its current major (latest tag `v1.21.0`), no bump needed.
`DeLaGuardo/setup-clj-kondo@master` and its `version: '2022.03.09'`
parameter — left for Phase K, where the actual clj-kondo target version is
decided; pinning the action away from `@master` happens in the same phase
so both land together. `custom-actions/clojure-env`'s `java-version: '17'`
— left as-is; Phase D's shadow-cljs 3.4.11 needs Java 21 minimum, bumped
there when it's actually required rather than speculatively here.

**Verified**: `yq` (present on this machine) confirms all three touched
YAML files still parse correctly after every edit. No local script covers
GitHub Actions semantics (they only actually run on GitHub's own runners) —
this phase's real verification is a green run there, still pending since
these commits haven't been pushed yet.

8 commits, each independently revertable: checkout, cache, artifact pair,
docker family, vercel-action, setup-java+setup-clojure, the set-output
bugfix.
