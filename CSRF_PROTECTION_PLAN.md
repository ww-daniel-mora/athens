# CSRF protection for the REST API - ring-anti-forgery, safe-header mode

## Context

While reviewing the just-completed identity/auth-surface work (`AUTH_SURFACE.edn`'s
`POST /auth/logout` entry), a real gap surfaced: no endpoint in this app validates
anything beyond the session cookie itself, so a state-changing POST is vulnerable to a
classic cross-site form-POST CSRF - a malicious page auto-submitting a form to e.g.
`/auth/logout` while the victim is logged in, in another tab, gets the request through
with the victim's own cookie attached. Today this happens to be masked only by an
*implicit* browser default (an unset `SameSite` cookie is treated as `Lax`, which blocks
cross-site POST in current browsers) - not by anything this codebase explicitly enforces,
which is fragile (depends on every visitor's browser applying that default correctly, not
a guarantee the server makes).

Researched "what would make this correct by default for our stack": `ring-anti-forgery`
is the library `ring-defaults/site-defaults` itself bundles on *by default* (confirmed
from the actual source, not just docs - `site-defaults`' `:security` map has
`:anti-forgery {:safe-header "X-Ring-Anti-Forgery"}` live, not opt-in). That's the
idiomatic Clojure/ring answer, and specifically its `:safe-header` mode - not full
synchronizer-token threading - since Athens is a same-origin SPA+API (one client, one
server, no cross-origin embedding), and `:safe-header` is what `ring-defaults`' own
authors chose as *their* default too. `:safe-header` works by requiring a custom header
(any non-blank value) on the request: a same-origin `fetch`/XHR call can freely set
arbitrary headers, but a cross-site form POST (the actual attack vector) cannot set custom
headers at all - so requiring one closes the gap with a single client-side header, no
server-issued token to fetch/store/thread through every call.

Confirmed via direct source/dependency inspection (not assumed):
- `ring-anti-forgery` is not currently a dependency (`deps.edn` has `ring-core`,
  `ring-basic-authentication`, `ring-oauth2`, but not `ring-anti-forgery` or
  `ring-defaults`) - this is a new, small, single-purpose dependency add, not adopting
  the much larger `ring-defaults` bundle (Athens already hand-rolls its own middleware
  stack and doesn't need `ring-defaults`' other bundled features).
- Every state-changing HTTP call the ClojureScript client makes goes through exactly one
  place: the `:http` re-frame effect at `src/cljs/athens/effects.cljs:40-51`, which wraps
  `cljs-http.client`'s `http/post`/`get`/`put`/`delete`. Confirmed via repo-wide grep that
  nothing else in `src/cljs/` makes a raw `fetch`/`XMLHttpRequest`/`cljs-http` call - this
  is the single choke point, matching how `web.datascript/exec!` was the single choke
  point for the identity-authorization work. All current POST call sites route through
  it: `/auth/login`, `/auth/bootstrap`, `/auth/complete-invite`, `/auth/logout` (all in
  `events/auth.cljs`), `/api/admin/invite`, `/api/admin/users/:uid/role`,
  `/api/admin/users/:uid/revoke` (also `events/auth.cljs`). `/api/path/write` (the
  feature-flagged REST API) has no client call site at all - it's an external-integration
  endpoint, not used by Athens' own UI.
- `ring-anti-forgery`'s `:safe-header` mode needs no session-stored token and works
  identically whether or not a session already exists yet, so it doesn't create a
  chicken-and-egg problem for `/auth/login`/`/auth/bootstrap` themselves (unauthenticated
  requests that must still succeed) - it only checks "is this non-blank header present",
  nothing session-relative.

**Explicitly out of scope, flagged for a separate decision**: the WS `/ws` upgrade
handshake also carries cookies automatically and currently performs no `Origin` header
validation (confirmed via grep - no `Origin` check anywhere in `web.clj`/`presence.clj`).
That's a related but mechanically different problem (Origin-header allowlisting on a raw
WS upgrade, not HTTP CSRF tokens/headers) and is not part of this plan.

## Plan

### 1. Add the dependency
`deps.edn`: add `ring/ring-anti-forgery {:mvn/version "1.4.0"}` (current stable, confirmed
via the library's own repo) alongside the existing `ring/*` deps.

### 2. Wire `wrap-anti-forgery` into the middleware stack - applied globally, no exclusions
`src/clj/athens/self_hosted/components/web.clj`'s `make-handler`. Current order (outermost
to innermost, i.e. execution order): `wrap-session` -> `wrap-params` -> `wrap-format` ->
`wrap-metrics` -> `wrap-oidc` -> routes. `wrap-anti-forgery` needs `:session` already
populated (it's session-strategy-based even in `:safe-header` mode) - it must sit inside
`wrap-session`'s scope, so add it to the `->` chain closer to routes than
`ring.session/wrap-session` sits (e.g. right after `wrap-oidc`, before `wrap-metrics`).

Only checks unsafe methods (POST/PUT/PATCH/DELETE) by design, so it doesn't touch any GET
route (`/health-check`, `/metrics`, `/auth/session`, `/api/admin/users`, `/api/users`, the
`/ws` upgrade) at all. Applied to every route uniformly, including `(api/make-routes ...)`
(`/api/path/write`) - **no exclusion for the Basic-Auth external-API group.** (Earlier
draft of this plan proposed excluding it on the reasoning that Basic-Auth is for
non-browser clients; that reasoning doesn't hold - a browser that has ever authenticated
to that endpoint caches the Basic-Auth credential and auto-resends it on subsequent
same-origin requests, same ambient-credential property cookies have, and nothing in the
code prevents someone from reaching it via a browser even once. Excluding it would carve
out exactly the vulnerability class this plan exists to close, on an assumption the code
doesn't enforce.) Real-world cost of not excluding it is low: the endpoint is
feature-flagged off by default and has no current call site in Athens' own UI, so this is
a one-line addition (`-H "X-Requested-With: XMLHttpRequest"`) to `web/api.clj`'s own
doc-comment `curl` examples for any external script that does use it, not a breaking
change to anything live today. Configure:
```clojure
(anti-forgery/wrap-anti-forgery
  {:safe-header "X-Requested-With"
   :error-response {:status 403
                     :headers {"Content-Type" "application/json"}
                     :body    (json/write-str {:error "Missing or invalid CSRF header."})}})
```
(matching the existing JSON error-body convention used everywhere else in this API, not
ring-anti-forgery's default HTML "access denied" page). Use `"X-Requested-With"` as the
header name - a long-established convention for exactly this purpose (same header
Rails/Django-era CSRF-by-custom-header conventions used), recognizable and unambiguous.

### 3. Send the header from the client - one function, not nine call sites
`src/cljs/athens/effects.cljs`'s `:http` reg-fx (lines 40-51) is the single choke point
every state-changing call already funnels through. Merge the header into `opts` there,
once:
```clojure
(rf/reg-fx
  :http
  (fn [{:keys [url method opts on-success on-failure]}]
    (go
      (let [http-fn (case method
                      :post http/post :get http/get
                      :put http/put :delete http/delete)
            opts     (update opts :headers merge {"X-Requested-With" "XMLHttpRequest"})
            res      (<! (http-fn url opts))
            ...
```
No changes needed at any of the 9 individual `:http` dispatch call sites in
`events/auth.cljs`/`events/users.cljs` - this is the same "fix it once at the choke
point" shape as `exec!`/`authorized?` earlier in this session, not nine parallel edits.

### 4. Tests
New `test/athens/self_hosted/components/web_test.clj`, building the real, fully-wired
`make-handler` the same way `test/athens/self_hosted/web/auth_surface_test.clj`'s
`test-handler` already does (reuse that pattern/helper rather than re-inventing it):
- A POST to a real route (e.g. `/auth/login`, wrong credentials is fine - we're testing
  the CSRF gate fires *before* auth logic even runs) with no `X-Requested-With` header is
  rejected 403 with the JSON error body, regardless of session state.
- The same request WITH the header reaches the real handler logic (e.g. gets the normal
  401-invalid-credentials response, not a 403 CSRF rejection - proving the header
  requirement doesn't block legitimate unauthenticated flows like login itself).
- A GET request (e.g. `/auth/session`) is unaffected either way (confirms anti-forgery
  only gates unsafe methods, not reads).
- `POST /api/path/write` (with `:feature-flags :api` enabled, valid Basic-Auth
  credentials, no `X-Requested-With` header) is rejected 403 too - proves the gate is
  genuinely global, not silently skipping the Basic-Auth route group. The same request
  with the header succeeds (modulo whatever else the request needs to be valid) -
  confirms external API scripts aren't permanently locked out, just need the one header.

### 5. Manual/live verification (high blast radius - every POST changes behavior at once)
This touches literally every state-changing request the live app makes, including
`/auth/login` itself - a mistake here risks locking out real usage, not just a narrow
feature. Before considering this done:
- `npm run server:test` (full JVM suite) + `npm run lint` clean.
- `npm run client:dev-build` clean (shadow-cljs release build).
- Build + deploy a new image to the live instance (same process as the identity work:
  `npm run prod`, `npm run server:uberjar`, `docker build`, update `docker-compose.yml`'s
  tag, `docker-compose up -d`, confirm `/health-check`).
- Real end-to-end check against the live instance: log in via the actual web UI in a
  browser (not just curl), confirm login/logout/admin actions all still work normally -
  the same call sites enumerated above are what the manual/live check needs to actually
  exercise (login, logout, and at least one admin action, using throwaway test accounts
  the same way the identity-work smoke test did), plus a curl-based negative check (POST
  without the header -> 403) to prove the gate is real, not just "the UI happens to add it."

## Verification
- `npm run lint` (clj-kondo, `src` only, matches `npm run lint`'s actual scope).
- `npm run server:test` - full suite, including the new `web_test.clj` and no regression
  in the two existing test files that already build a real `make-handler`
  (`auth_surface_test.clj`, and confirm `auth_surface_test.clj`'s existing behavioral
  checks - which fire unauthenticated GET/POST requests against the real handler - still
  pass with the new middleware in the stack, i.e. still get 401/403 for their own reasons,
  not accidentally short-circuited by the new CSRF gate in a way that changes their
  asserted status code).
- `npm run client:dev-build` clean.
- Live smoke test: build, deploy, real browser login/logout/admin-action check, plus a
  curl negative check proving the header is actually required.
