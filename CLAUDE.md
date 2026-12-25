# Athens — Claude Code working guide

Athens is a self-hosted knowledge graph: a Clojure/http-kit backend and a
ClojureScript (shadow-cljs, re-frame, Reagent) browser client. DataScript is
the application graph; Fluree is the durable event log.

This file is the Claude-Code-specific counterpart to `AGENTS.md` (the Codex
working guide). Project context, safety boundaries, and verification scripts
are documented there — read it too, and keep the two in sync in spirit, same
tools and safety rules, when either changes. This file's job is narrower:
**which tool to reach for**, so sessions don't default to generic
Read/Grep/Bash when a project-configured MCP tool is a better fit.

## Tools this project configures for you

Three project-scoped MCP servers auto-start when Claude Code opens this
repository (see `.mcp.json`, enabled via `.claude/settings.local.json`):
`clojure-mcp`, `shadow-cljs-mcp`, `clojars-deps`. Serena runs alongside them
as a separate, user-scoped MCP connection (`.serena/project.yml` holds this
project's config either way).

### Serena — code navigation and editing (use this first for any `.clj`/`.cljs`/`.cljc`/`.tsx` work)

Call `mcp__serena__initial_instructions` at the start of a coding task if you
haven't already this session — its own onboarding manual is stricter than
this summary and takes precedence. The short version:

- **Discovery**: `get_symbols_overview` a file before reading it whole;
  `find_symbol` (with `include_body: true` once you know what you need) beats
  a blind `Read`. `Grep`/`Glob` are fine for locating candidates, not for
  understanding a symbol you're about to edit.
- **Editing**: `replace_symbol_body`, `insert_after_symbol`,
  `insert_before_symbol` for whole-symbol changes; `replace_content` (regex
  or literal) for a few lines inside a larger symbol; `replace_in_files` for
  the same edit repeated across many files (has a `dry_run` preview).
  `rename_symbol` / `safe_delete_symbol` are reference-aware — trust them
  without re-verifying every call site by hand.
- **Cross-file relationships**: `find_referencing_symbols` before changing a
  function's signature or deleting something that looks unused.
- **Project memory**: `list_memories` / `read_memory` before starting
  nontrivial work — this project has ~18 memories under `modernization/`
  covering real gotchas already hit once (fluree upgrade, Chakra v3
  migration, nREPL classpath isolation, the behavior harness, etc.). Write a
  new one (`write_memory`) when you learn something durable that isn't
  already in `MODERNIZATION_LEARNINGS.md`.

Plain `Read`/`Edit` are still fine for non-code files (`.md`, `.edn` config,
scripts) and for genuinely tiny, already-in-context edits — Serena's own
guidance carves out that exception. Don't reach for it reflexively on every
file; reach for it when you're about to understand or change a symbol you
haven't already read in full this turn.

### clojure-mcp — REPL-verify, don't theorize from source

The project profile is `.clojure-mcp/config.edn` (`:cli-assist`): file/grep/
bash are deliberately disabled here since Claude Code's own tools cover
those — this server exists specifically for what those tools *can't* do.

- **`clojure_eval` is the single highest-leverage tool in this repo for
  anything involving macros, `.cljc` cross-platform behavior, or "does this
  actually do what I think it does."** Concrete lesson from this project's
  own history: a `.cljc` macro's visibility across files (does a bare
  `defmacro` need a self-`:require-macros`, does a `#?(:clj ...)`-guarded
  one work the same way) is *not* reliably answerable by reading source and
  reasoning about ClojureScript's self-host compilation model — two
  plausible-looking theories were wrong in a row that way. One
  `(macroexpand-1 '(the-form))` at a live REPL settled it immediately. If
  you notice yourself constructing a theory about macro expansion, `.cljc`
  reader-conditional behavior, or anything where "should work" and "does
  work" could diverge — stop and check it in the REPL before writing more
  code on top of the theory.
  - Discover the running nREPL with `list_nrepl_ports` first — shadow-cljs's
    is on **8777** once `npm run client:watch` (or `client:test`'s
    build) is running; the backend nREPL is **off by default** and only
    listens on **8877** if `CONFIG_EDN` sets `{:nrepl {:port 8877}}` and
    `(go)` has been called in a `server:repl` session.
  - A CLJS nREPL needs a JS runtime attached before it can evaluate
    anything (not just macroexpand at the REPL, which also needs one, per
    this session's own experience) — a browser tab open to the dev build
    (`http://localhost:3000` once `client:watch` is running) attaches one;
    the shadow-cljs REPL then needs `(shadow.cljs.devtools.api/repl :app)`
    to switch into CLJS mode.
  - Interactive REPL macro visibility has its own quirks separate from real
    file compilation (a bare `require` at the `cljs.user` REPL namespace
    doesn't behave identically to a real `ns` form's `:require`) — if a
    REPL check disagrees with a real `npx shadow-cljs compile app`, trust
    the real compile, and reproduce the REPL check inside an actual `(ns
    ...)` form to get a clean signal.
- `clojure_edit` / `clojure_edit_replace_sexp` are **fallbacks** for when
  the `Edit` tool (or Serena's editing tools) fail with a "string not
  found"-style error on a `.clj`/`.cljs`/`.cljc`/`.edn` file — try the
  normal tool first, drop to these only on that specific failure, then go
  back to normal tools for the next edit.
- `paren_repair` after any edit that leaves unbalanced parens (e.g. a
  multi-step manual edit that got interrupted mid-way) — don't hand-count
  parens across a large form when this exists.
- `deps_list` / `deps_grep` / `deps_read` for "what does this library
  actually do" questions — reading the real dependency source beats
  guessing from a version number or changelog snippet.

### shadow-cljs-mcp — cheap post-edit build check

`get_last_build_status` after editing `.cljs`/`.cljc` files, before paying
for a full `npx shadow-cljs compile app` round-trip. Cheap enough to call
after every meaningful CLJS edit, not just at the end of a batch.

### clojars-deps — never guess a version

`get_clojars_latest_version` / `check_clojars_version_exists` /
`get_clojars_history` **before** editing `deps.edn` or suggesting a
dependency bump. `npm run clj:outdated` / `npm outdated` are the bulk
equivalents for a full audit; this MCP is for a single targeted lookup.

## What's already been learned

- `.serena/memories/modernization/*` — 18 memories from the dependency
  modernization work, each on one specific gotcha.
- `MODERNIZATION_LEARNINGS.md` — the running narrative log (bugs found and
  fixed, live-deploy incidents, root causes) for the whole modernization
  effort. Read the relevant section before assuming a class of bug is new.
- `DEPENDENCY_MODERNIZATION_PLAN.md` — current dependency-upgrade state and
  plan; read before touching `deps.edn`/`package.json` versions.
- `MOBILE_EXPERIENCE_PLAN.md` — current mobile plan: principles and their
  checks, decisions and tickets. Mobile means Android (Firefox first, then
  Chrome). Read it before mobile or touch work.
  `MOBILE_READINESS_ROADMAP.md` is retired history.
- `BETA_COMPLETION_ROADMAP.md` — per-feature-flag graduation status, plus a
  "Known bugs found along the way" section for things noticed but
  deliberately deferred.
- `docs/adr/*` and `doc/adr/*` — architecture decision records (the former
  is this project's own, the latter inherited from upstream Athens before
  it went dark; both still get new entries).

## Safety and verification

See `AGENTS.md`'s "Safety boundaries" and "Verification" sections — they
apply identically here (don't touch `docker-compose.yml`/Fluree without
approval, use `scripts/isolated-backend.sh` for local verification, run the
targeted Playwright/e2e test for interaction changes, a successful compile
is not proof of runtime behavior). Any UI change with new or changed
interaction also needs the mobile-device Playwright pass (`npm run
client:e2e:mobile`: the `mobile-chrome`, `android-tablet` and `firefox-touch`
projects of `playwright.mobile.config.ts`) — see
`doc/adr/0028-mobile-responsive-web.md`, `MOBILE_EXPERIENCE_PLAN.md` and the
`athens-ui-design-loop` skill's review checklist.
