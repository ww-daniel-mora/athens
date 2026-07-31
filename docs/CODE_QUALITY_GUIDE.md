# Athens Code Quality Guide

> Compiled 2026-07-31. Every rule below is sourced from a real, cited piece of
> Clojure-community guidance — this is not a list of personal opinions. Where a
> source is quoted or paraphrased, the link is inline. Use this as a checklist
> when writing or reviewing Clojure/ClojureScript code in this repo, and as the
> rubric behind the audit findings in this same document.

## Sources

- **[The Clojure Style Guide](https://guide.clojure.style/)** — the
  community-maintained successor to bbatsov's original guide, and the basis for
  `clj-kondo`'s default lint rules (which this repo already runs — `npm run
  lint`). Referred to below as **"Style Guide."**
- **[Stuart Sierra — "Do's and Don'ts"](https://stuartsierra.com/tag/dos-and-donts/)**
  — a series of short, opinionated essays by the author of the
  `com.stuartsierra/component` library this backend is built on. Referred to
  below as **"Sierra."**
- **[Elements of Clojure](https://elementsofclojure.com/manuscript/elements_of_clojure.pdf)**
  by Zach Tellman — a design (not style) book about names, indirection, and
  abstraction. Referred to below as **"Tellman."**
- **[Rich Hickey — "Simple Made Easy"](https://www.infoq.com/presentations/Simple-Made-Easy/)**
  — the foundational Clojure design talk on *complecting* (braiding together
  things that should be independent). Referred to below as **"Hickey."**
- **[Clojure Applied](https://pragprog.com/titles/vmclojeco/clojure-applied/)**
  by Ben Vandgrift & Alex Miller — practical guidance on structuring a real
  application: model your domain with data, transform with pure functions,
  isolate state, use components. Referred to below as **"Clojure Applied."**

None of these sources agree on everything (the Style Guide is about
consistency, Tellman and Hickey are about design judgment) — where they'd give
different advice, that's noted explicitly rather than papered over.

---

## 1. Solidity

**Reuse standard exception types; use `ex-info` for anything with structured
context** (Style Guide). Don't invent a custom exception class when
`ex-info`/`ex-data` already lets you attach a map of context to a generic
`ExceptionInfo` — callers that don't care about your specific error still know
how to catch and log it.

**Never combine laziness with side effects** (Sierra, *"Don't: Lazy Effects"*)
— a lazy sequence's side effects run whenever something forces realization, not
when the code "looks like" it runs. This is a real, specific risk in a codebase
with `core.async` `go` blocks and `map`/`for` over sequences that also call
`swap!`/dispatch/IO — check that any side-effecting `map`/`for` is wrapped in
`doall`/`dorun` or restructured as an explicit `doseq`/`run!`.

**Prefer `with-open` over manual `finally` cleanup** (Style Guide) for any
resource that implements `java.io.Closeable` — guarantees cleanup on the
exception path with less boilerplate than a hand-written `try/finally`.

**Use `when`, not a single-branch `if`** (Sierra, *"Don't: Single-branch
if"*) — `(if x y)` silently returns `nil` on the false branch in a way that
reads as accidental; `when` makes "no else branch, on purpose" explicit.

**Pre/post-conditions over inline validation checks** (Style Guide) for
functions where an invariant should hold on every call — declarative,
composable with tooling (e.g. `:pre`/`:post` show up in stack traces distinctly
from a hand-rolled `(when-not valid? (throw ...))`).

## 2. DRY — and where DRY doesn't apply

**"It's better to have 100 functions operate on one data structure than 10
functions operate on 10 data structures"** (Style Guide) — the strongest form
of the DRY argument in Clojure: prefer a shared data shape with many small
functions over many small bespoke data shapes.

**The actual test for "should I extract this," per Tellman: do the two
call sites share a data scope?** *"All functions in a namespace should operate
on a common data type and/or data scope"* (Tellman). Two blocks of code that
*look* similar but operate on different domains (e.g. one processes a
WebSocket event, the other processes an HTTP request, and they happen to share
three lines of validation logic) are **not** automatically a DRY violation —
extracting a shared helper can accidentally couple two domains that should stay
independent, which is a worse outcome than a few duplicated lines. This is a
real nuance worth stating explicitly: **DRY is about knowledge duplication, not
text duplication.** If the duplicated *logic* would need to change for the same
reason in both places, extract it. If it would only look similar by
coincidence, don't.

**Don't hand-write a mapped/collection version of an operation that already
composes with `map`** (Sierra, *"Don't: Redundant map"*) — if you find yourself
writing `(defn foos [xs] (map foo xs))` as a wrapper, just call `(map foo xs)`
at the call site instead of adding a second public function.

## 3. Domain clarity — does a namespace make sense?

**Hickey's complecting test, made concrete**: for each namespace, ask whether
it does exactly one of **{model data, transform data, cause an effect,
orchestrate other namespaces}** — or whether it braids two of those together
(e.g. a namespace that both defines *what a valid event looks like* and *how to
send one over the wire* is complecting model and effect; splitting those apart
is usually a real improvement, not busywork).

**Tellman's model/interface framing**: a well-bounded namespace has an honest
answer to five questions — what's the **model** (its data), what's the
**interface** (how callers interact with it), what's outside its
**environment** (what it deliberately doesn't handle), what **assumptions**
does it make about its inputs, and what **invariants** does it guarantee never
break. A namespace that can't answer "what do you assume about your caller" is
usually the one that's hardest to change safely.

**"Broad assumptions means smaller models means simpler code"** (Tellman) —
over-engineering often comes from a namespace trying to stay valid for cases it
will never actually see. If a function defends against an input shape nothing
in the codebase ever produces, that defensiveness is itself a code-quality
issue, not a virtue.

**Namespace naming**: `domain.component-name` pattern, avoid single-segment
namespaces (global collision risk) and avoid more than ~5 segments (Style
Guide). Athens already follows this well (`athens.self-hosted.web.datascript`,
`athens.common-events.graph.atomic`) — worth holding new namespaces to the same
bar.

## 4. Naming

**Names should be narrow and consistent** (Tellman) — narrow: specific enough
that the name excludes what the thing *isn't*, not so generic it could mean
five different things in five files. Consistent: the same name should mean the
same thing everywhere in its scope — a `conn` in one namespace shouldn't be a
DataScript connection in one file and an HTTP connection in another within the
same domain.

**Function naming depends on purpose** (Tellman): functions that *retrieve*
data should be named for what they return (`get-page`, not `fetch-and-parse-
page`); functions that *transform* should avoid verbs describing mechanism
(`internal-representation`, not `convert-to-internal-representation-via-walk`);
functions with side effects should describe their outcome, and by strong
convention end in `!` (Style Guide).

**Predicate suffix `?`, dynamic-var earmuffs `*like-this*`** (Style Guide) —
Athens already follows both consistently; hold new code to the same standard.

## 5. Function shape

**Keep functions short — a good target is under 10 lines** (Style Guide); if a
function is doing three distinct things, it's usually three functions with one
of them calling the other two.

**Limit positional parameters to 3-4; use an options map beyond that** (Style
Guide) — a 6-argument function is a sign the caller is passing configuration,
not identity; a map makes call sites self-documenting and future-proof against
adding another optional parameter.

**Sort multi-arity functions from fewest to most arguments** (Style Guide) —
makes the "what does calling with fewer args default to" relationship
scannable at a glance.

## 6. Testing

**One concept per `deftest`, `testing` blocks for context** (Style Guide) — a
test that fails should tell you what broke from its name/testing-string alone,
without reading the assertions.

**Keep `with-redefs` minimal** (Style Guide) — heavy reliance on `with-redefs`
to fake collaborators is a sign the code under test isn't actually decoupled
from its dependencies; prefer passing collaborators as arguments (dependency
injection) where the design allows it. Athens' own `component`-based backend
already supports this well (see `athens.self-hosted.components.fluree` — tests
can construct a fresh component rather than redefining a var).

---

## Applying this guide

The findings from running this checklist against Athens' current codebase are
in [`docs/CODE_QUALITY_FINDINGS.md`](./CODE_QUALITY_FINDINGS.md) (kept as a
separate document since the guide above is general/reusable and the findings
are Athens-specific and will go stale as the code changes). That document
flags, it does not fix — deciding what's worth actually changing is a separate
step.
