# Pressure-testing `UNIFIED_REST_API_PLAN.md`: product value and technical design

This plan is **not yet implemented** (status: Deferred), so this is a design
review, not a code review — but it's held to the same bar as the SecureStore
pressure test: verify every load-bearing claim against the actual current
code and the actual running instance, not the document's own framing.

## Headline finding: the plan is built on a foundation that doesn't exist

The plan's CSRF model ("require the CSRF safe header when authority came
from a session cookie... PAT requests are exempt... browser
pre-authentication writes also require the safe header") is written as an
*extension* of existing behavior. It isn't one — it's a second layer on top
of a first layer that was designed but never built.

`CSRF_PROTECTION_PLAN.md` (repo root, dated 2026-08-07) is a complete,
ready-to-implement plan for `ring-anti-forgery`'s `:safe-header` mode. None
of it has been coded:

- `ring-anti-forgery` is not in `deps.edn`.
- `wrap-anti-forgery` doesn't appear anywhere in `make-handler`'s middleware
  chain (`components/web.clj`) — the actual chain is `wrap-oidc` →
  `wrap-instrumentation` → `wrap-format` → `wrap-params` → `wrap-session`.
  No anti-forgery wrapper.
- `effects.cljs`'s `:http` effect — the single choke point every
  state-changing browser request goes through — never adds the
  `X-Requested-With` header the plan calls for.
- Yet `api_v1.clj`'s own docstring describes `wrap-anti-forgery`'s scope as
  if it's live: *"outside wrap-anti-forgery's scope (Bearer tokens have no
  ambient-replay vector)..."* — a comment describing protection that
  doesn't exist, written as though it does.
- Commit `79d5a511`'s own message states the CSRF pass is *"not yet
  implemented."* No later commit implements it. This session's task list
  entry "API Phase 5: Verify CSRF plan interaction" doesn't correspond to
  any commit — whatever "verify interaction" meant, it wasn't "build and
  wire the middleware."

**Net effect**: today, every state-changing request on this live, running
instance — `/auth/logout`, admin actions, everything — is protected only by
the browser's implicit `SameSite=Lax` default, which the CSRF plan's own
document calls "fragile... not a guarantee the server makes." The unified
plan should either explicitly fold `CSRF_PROTECTION_PLAN.md` in as its own
prerequisite phase, or the two need to be sequenced together — right now
the unified plan silently assumes a foundation that isn't there.

## Correction: the *already-shipped* `/api/v1` is not itself a single, principled surface — even ignoring the WS/HTTP split entirely

My first pass credited the earlier "unified external API" commit (`ec2b4601`)
with "real, delivered value... a coherent Bearer-token/PAT external API."
That's too generous. Read `api_v1.clj` and `api_v1/schema.clj` directly and
the claim doesn't hold up on its own narrow terms, independent of whether
browser HTTP ever gets merged into it:

- **Every substantive response schema is untyped.** `v1-schema/document` is
  literally `[:map-of :keyword :any]` — "any map" — and it's the declared
  response shape for `/ops`, `/pages`, `/pages/:title`, `/blocks/:uid`,
  `/blocks/:uid/reactions`, `/comments`, and `/tasks`: every endpoint that
  returns real data. The schema's own docstring admits it "isn't fully
  typed yet." The namespace calls itself "OpenAPI-documented" — a spec does
  get generated — but it can't tell a client what fields to expect back
  from a single call. The documentation is structurally present and
  substantively empty.
- **The write path is a raw internal-protocol tunnel, not a REST contract.**
  `v1-schema/ops-body` is `graph-schema/atomic-op` reused verbatim — the
  exact same op vocabulary the WebSocket protocol speaks internally, with
  no translation layer. To create a page, a client sends
  `{"op/type": "page/new", "op/args": {"page/title": "..."}}` — this
  requires knowing Athens's internal atomic/composite op model and every
  op-type's argument shape. There is no `POST /pages`.
- **Reads and writes don't share a design language.** The GET routes are
  genuinely resource-shaped (`/pages`, `/blocks/:uid`, etc.) — real nouns,
  reasonable REST instincts. But nothing mutates them the same way; every
  write goes through the one generic `/ops` tunnel described above. A
  client reads resources and writes raw internal events — two different
  mental models bolted together.
- **"Resources" are internal implementation details, not designed
  concepts.** `comments-list-handler` defines a comment as "a block whose
  `:entity/type` property equals the literal string
  `\"[[athens/comment]]\"`" — a wiki-link-formatted magic string, an
  artifact of how Athens happens to model comments internally, exposed
  directly as the resource's identity. `tasks-list-handler` is a bare
  property-presence check (`:task/title`). Neither is a deliberately
  designed external resource concept; both are the internal representation
  showing through with a route on top.

**Revised conclusion**: the earlier work delivered real, useful pieces
(PATs, Bearer auth, removing an undocumented legacy Basic-Auth endpoint,
correctly reusing the internal op schema so WS and REST can't drift on
write semantics) but did not deliver "a single API surface for alternative
clients" in any meaningful sense — what exists is a thin, mostly-untyped
pass-through over internal representation and the internal event protocol,
with real REST shape only on the read side. This matters directly for
`UNIFIED_REST_API_PLAN.md`: that plan treats `/api/v1` as the stable target
surface to move browser routes into. If `/api/v1` itself needs a redesign
(typed per-resource schemas, a real write-side resource model instead of a
raw op tunnel, resource concepts that don't leak internal property-naming
conventions) before it's genuinely usable by a third party, then "move
browser routes under `/api/v1`" is consolidating onto a foundation that
isn't ready yet, not onto a proven one.

## Product value: no named consumer, and the framing doesn't say why now

- No real external consumer exists anywhere in this repo. `docs/MCP_SERVER_DESIGN.md`
  is explicitly scoping-only, nothing coded. No CLI tool, no third-party
  integration, no issue/ticket referencing a need for this. `/api/v1`, PATs,
  and the OpenAPI doc were all built in a single commit this session
  (`ec2b4601`, 2026-08-07) — speculative infrastructure, not a response to
  a request.
- The plan's own opening frames the goal in the abstract — "shared by the
  Athens browser and alternate clients" — without naming who an alternate
  client actually is or why unifying matters *now*. That's worth being
  explicit about before investing: is there a concrete near-term consumer
  (an Athens-side MCP server letting an agent read/write your own graph
  would be a genuinely strong reason, given this session's own interest in
  MCP tooling elsewhere — but the plan doesn't say this, and nothing in the
  repo commits to it)? Without a named "for whom, by when," this reads as
  engineering-driven scope rather than need-driven scope — the same pattern
  already found once this session in SecureStore's unrequested SMTP/email
  -delivery subsystem. Worth naming the actual consumer before building
  toward it, or explicitly deferring until one exists.
- Cost side of the value question is larger than the plan implies (see
  below) — a genuine rewrite of five route groups' auth, schema, and
  framework, not a routing tidy-up. That raises the bar for "is this worth
  doing without a named need" further.

## Technical design

### `exec!`/`submit-op!` merge: sound idea, but the plan's own justification for *why they're split today* is inaccurate

The split exists because `process-event!` (`web/datascript.clj`) returns
`evt` on acceptance or bare `nil` on rejection — no status, no reason —
while `submit-op!` (`graph_api.clj`) needs the full `{:event/status ...}`
result to build an HTTP response, so it replicates the same two steps
(validate, `exec!`, broadcast) inline rather than reuse a function whose
contract throws away the detail it needs.

This is a narrow, fully addressable reason — change `process-event!` to
always return the full result map, update its one real caller. But
`process-event!`'s own docstring claims to be *"the shared path for every
non-WS event source (admin routes, auth/invite completion, OIDC login)"* —
that's stale. `web/auth.clj` and `web/admin.clj` now route exclusively
through SecureStore (post-identity-migration) and reference neither `exec!`
nor `process-event!` at all. The only real remaining caller is
`web/assets.clj`'s upload handler, which is itself already an example of
this contract's cost — a rejection collapses to one generic 400 with no
real reason, exactly what the richer result would fix. The unified plan's
"Shared command boundary" phase should correct this stale docstring/caller
count as part of the merge, not carry the inaccurate premise forward.

### Route unification: this is a rewrite, not a move — the plan's "REST namespace" framing undersells it

Compared the two surfaces directly:

- **Different frameworks entirely.** `web/tokens.clj`, `web/users.clj`,
  `web/admin.clj`, `web/auth.clj`, `web/assets.clj` are hand-rolled
  Compojure, no schema validation, no OpenAPI. `web/api_v1.clj` is
  Reitit + Malli coercion + reitit-openapi with explicit request/response
  schemas. Moving the former "under `/api/v1`" means porting each to the
  latter's idiom from scratch — schemas for domains that have none today.
- **No shared auth middleware to point both credential forms at.** Three
  near-identical `wrap-require-user` implementations exist today, each
  independently hand-copied (`web/tokens.clj`, `web/users.clj`,
  `web/assets.clj`), plus `web/admin.clj`'s own `wrap-require-admin` and
  `web/api_v1.clj`'s wholly separate `wrap-bearer-auth`. None of these five
  share code. The plan's "one authenticated REST middleware that resolves
  an actor from either credential form" has to be built new — there's
  nothing partially there to extend.
- **No consistent JSON convention even within one surface today**, so
  there's no clean "browser uses X, external uses Y, converge on one"
  story. Browser request bodies use plain unnamespaced keys, but their
  *response* bodies are namespaced (`:api-token/uid`, `:user/display-name`,
  etc.) — the "browser routes use plain keys" premise is only half true.
  `/api/v1` itself mixes plain wrapper keys with the namespaced graph-op
  vocabulary in nested payloads. The plan needs to *decide* a wire
  convention, not converge toward one that already exists.
- The plan's phase list (2–4: actor resolver, canonical wire format,
  route-by-route migration) does implicitly acknowledge real work is
  needed, but the "REST namespace" section's own language — "Move
  browser-consumed HTTP resources under `/api/v1`" — reads like a
  relocation. It isn't one; budget and scope this as the framework port it
  actually is.

### "No compatibility aliases" (Phase 4) carries the same risk class as SecureStore's D17

The plan states deletion of old routes needs no compatibility path "because
Athens has not had a production consumer of these routes." Checked this
directly, the same way the SecureStore pressure test did:

- The live, currently-running instance (`athens-athens-1`, `athens-fluree-1`,
  both up and healthy right now) has a real `SecureStore` account
  (`admin@athens.local`) actively depending on `/auth`, `/api/tokens`,
  `/api/admin` in their *current* shape for login/session/token management.
- `/api/v1` and PATs weren't purely theoretical either: commit `ec2b4601`'s
  own message records *"Verified live against the real deployed instance:
  ... real token round-trips through create-page/create-block/read-back via
  curl"* — a real PAT was used to write real graph data against the same
  ledger that's still running today.
- So "no production consumer" is accurate only in the narrow sense of "no
  consumer outside this development process" — it is not accurate in the
  sense the phrase is being used to justify (that these routes are inert
  and safe to delete without a migration story). This is the identical gap
  found in `SECURE_STORE_PLAN_V2.md`'s D17: a confidently-stated "nothing
  real depends on this" claim that doesn't hold up against the actual
  running instance.

## Recommendation

1. Don't schedule this without naming a real, concrete consumer (or
   explicitly deciding to build it as forward infrastructure for a stated
   near-term one, e.g. an Athens MCP server) — right now it's
   engineering-driven scope with no named "for whom."
2. **Fix `/api/v1`'s own design before extending it.** The original
   unification goal — one principled surface for alternative clients —
   wasn't achieved even within the surface that already shipped. Give
   every resource a real typed response schema (replace `document`'s
   `[:map-of :keyword :any]`), design an actual write-side resource model
   (`POST /pages`, `PATCH /blocks/:uid`, etc.) instead of routing every
   mutation through a raw internal-op tunnel, and define resource concepts
   (comment, task) independent of the internal property-naming conventions
   that happen to implement them today. Moving more routes onto this
   surface before fixing it just spreads the same unprincipled shape
   further.
3. If it proceeds anyway, sequence `CSRF_PROTECTION_PLAN.md`'s actual
   implementation as an explicit prerequisite phase (or Phase 0 of this
   plan) rather than assuming it silently.
4. Correct `process-event!`'s stale docstring/caller-count claim before
   using it to justify the command-boundary merge.
5. Re-scope the "route consolidation" phases as a genuine framework port
   (Compojure → Reitit/Malli, new shared auth middleware, a JSON-convention
   decision, new schemas for five domains) rather than a routing move —
   the effort estimate implied by the current wording is too low.
6. Add an explicit live-instance verification/rollback step to Phase 4,
   mirroring what the SecureStore work should have done for its own
   live-data assumption — confirm the actual running instance's
   login/session/token flows survive the cutover before deleting the old
   routes, not just "no compatibility aliases are required" by assumption.
