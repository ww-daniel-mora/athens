# Phase A (GitHub Actions) — done 2026-08-01

All action pins bumped to current majors in `.github/workflows/build.yml`
and `.github/custom-actions/{node-env,clojure-env}/action.yml`. Full detail
in `plans/archive/MODERNIZATION_LEARNINGS.md`'s Phase A entry.

**Key finding for future CI work**: `custom-actions/node-env/action.yml` had
been using the `::set-output::` workflow command, which GitHub fully
disabled mid-2023 — that step (yarn-cache-dir lookup) was very likely
silently failing on every CI run before this fix. Fixed to use
`$GITHUB_OUTPUT`. If any *other* custom action or workflow step in this
repo is ever touched again, grep for `::set-output::`/`::save-state::`/
`::add-path::` (all deprecated the same way) before assuming it works.

**Deferred to Phase D**: `clojure-env`'s `java-version: '17'` needs bumping
to 21 minimum when shadow-cljs 3.4.11 lands (Closure Compiler requirement).

**Deferred to Phase K**: `DeLaGuardo/setup-clj-kondo@master` (floating,
should be pinned) and its `version: '2022.03.09'` parameter, landed
together with whatever clj-kondo target Phase K picks.

Not yet verified on a real GitHub Actions run (local YAML-parse check only,
via `yq` since Python's `yaml` module wasn't installed and `gh` had stale
local creds — unauthenticated `curl api.github.com` worked fine for public
repo release lookups instead).