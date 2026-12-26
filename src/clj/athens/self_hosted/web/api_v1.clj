(ns athens.self-hosted.web.api-v1
  "The unified, versioned, OpenAPI-documented API - both the browser and
  alternate clients, see docs/adr/0003-unified-api-v1-root-with-dual
  -authentication.md. Every route (except documentation) authenticates
  through api-v1.actor/wrap-actor - a live session cookie or a PAT Bearer
  token resolve to an identical actor map, checked live against
  SecureStore on every request, never cached.
  wrap-anti-forgery-except-bearer (components/web.clj) is what actually
  exempts Bearer requests from the CSRF header requirement - this
  namespace doesn't duplicate that decision, just relies on it.

  One write vocabulary, two transports: POST /api/v1/ops accepts the
  exact same atomic/composite operation JSON/Transit the WebSocket
  protocol speaks (athens.common-events.graph.schema/atomic-op), not a
  second, independently-designed REST resource model that could drift
  from it - see docs/adr/0002. Every other error response uses RFC 9457
  Problem Details (api-v1.problem, docs/adr/0004); /ops keeps its own
  :event/status shape, shared with WS.

  A reitit.ring/ring-handler, mounted alongside (not replacing) the
  existing compojure route groups in components/web.clj's make-handler -
  returns nil for anything outside /api/v1, so it composes with
  compojure/routes' `some`-based fallthrough with no special wrapping.
  Coercion reads from :body-params/:query-params/:path-params, already
  populated by the SAME global muuntaja.mw/wrap-format every other route
  already goes through - no second body-decoding step, no double-decode
  risk (see make-handler's own docstring on why that matters). That same
  global wrap-format already negotiates Transit (application/transit+json,
  application/transit+msgpack) and plain JSON out of the box - both are in
  muuntaja's own default format list, nothing extra to configure here;
  see docs/adr/0001 for why both are supported (Transit for real clients,
  JSON always available for generic tooling).

  Two /api/v1 subtrees: /openapi.json and /docs/* are unauthenticated
  (documentation, not data - see their route data for why), everything
  else requires a resolved actor. athens.self-hosted.auth-surface's reitit
  route walk discovers both, and AUTH_SURFACE.edn classifies every one -
  the same registry+sign-off discipline the compojure routes already go
  through, extended to cover this surface too."
  (:require
    [athens.self-hosted.graph-api           :as graph-api]
    [athens.self-hosted.tracing             :as tracing]
    [athens.self-hosted.web.api-v1.actor    :as actor]
    [athens.self-hosted.web.api-v1.admin    :as v1-admin]
    [athens.self-hosted.web.api-v1.assets   :as v1-assets]
    [athens.self-hosted.web.api-v1.auth     :as v1-auth]
    [athens.self-hosted.web.api-v1.instance-features :as v1-instance-features]
    [athens.self-hosted.web.api-v1.problem  :as problem]
    [athens.self-hosted.web.api-v1.schema   :as v1-schema]
    [athens.self-hosted.web.api-v1.telemetry :as v1-telemetry]
    [athens.self-hosted.web.api-v1.tokens   :as v1-tokens]
    [athens.self-hosted.web.api-v1.users    :as v1-users]
    [athens.self-hosted.web.assets          :as web.assets]
    [reitit.coercion.malli                  :as rcm]
    [reitit.openapi                         :as openapi]
    [reitit.ring                            :as ring]
    [reitit.ring.coercion                   :as rrc]
    [reitit.swagger-ui                      :as swagger-ui]))


(defn- whoami-handler
  "The actor-resolution proof-of-concept and a genuinely useful, permanent
  endpoint besides - lets any client (session or Bearer) confirm who it's
  authenticated as, the same way GitHub's GET /user does."
  [{:keys [actor]}]
  {:status 200 :body actor})


(defn- ops-handler
  [api]
  (fn [{:keys [actor parameters]}]
    (let [result (graph-api/submit-op! api actor (:body parameters))]
      {:status (if (= :accepted (:event/status result)) 200 400)
       :body   result})))


(defn- pages-list-handler
  [api]
  (fn [_request]
    {:status 200 :body {:pages (graph-api/list-pages api)}}))


(defn- no-page
  [title]
  (problem/not-found (str "No page titled \"" title "\".")))


(defn- page-read-handler
  [api]
  (fn [{:keys [parameters]}]
    (let [title (get-in parameters [:path :title])]
      (if-let [page (graph-api/read-page api title)]
        {:status 200 :body page}
        (no-page title)))))


(defn- page-versions-handler
  [api]
  (fn [{{{:keys [title]} :path query :query} :parameters}]
    (if-some [versions (graph-api/page-versions api title (merge {:limit 50} query))]
      {:status 200 :body {:versions versions}}
      (no-page title))))


(defn- page-version-handler
  [api]
  (fn [{{{:keys [title seq]} :path} :parameters}]
    (if-some [page (graph-api/read-page-version api title seq)]
      {:status 200 :body page}
      (problem/not-found (str "The page \"" title "\" has no version " seq ".")))))


(defn- block-read-handler
  [api]
  (fn [{:keys [parameters]}]
    (let [uid (get-in parameters [:path :uid])]
      (if-let [block (graph-api/read-block api uid)]
        {:status 200 :body block}
        (problem/not-found (str "No block with uid \"" uid "\"."))))))


(defn- block-reactions-handler
  "Reuses read-block wholesale rather than a bespoke query - the
  internal-representation shape read-block already returns includes
  every property a block has, :reactions among them, so this is just a
  narrower view of data already fully covered."
  [api]
  (fn [{:keys [parameters]}]
    (let [uid (get-in parameters [:path :uid])]
      (if-let [block (graph-api/read-block api uid)]
        {:status 200 :body {:reactions (get-in block [:block/properties ":reactions"] {})}}
        (problem/not-found (str "No block with uid \"" uid "\"."))))))


(defn- comments-list-handler
  [api]
  (fn [_request]
    {:status 200 :body {:comments (graph-api/list-blocks-by-property api ":entity/type" "[[athens/comment]]")}}))


(defn- type-blocks-handler
  "Every block of user-defined type `title` (ADR-0008) - :entity/type
  \"[[title]]\". Replaces the Task-only /tasks endpoint: Task is now an
  ordinary type, so /types/Task/blocks lists tasks."
  [api]
  (fn [{:keys [parameters]}]
    (let [title (get-in parameters [:path :title])]
      {:status 200 :body {:blocks (graph-api/list-blocks-by-property api ":entity/type" (str "[[" title "]]"))}})))


(defn make-router
  [datascript op-log config asset-store secure-store invitation-mailer]
  (let [api (graph-api/new-graph-api datascript op-log config asset-store)]
    (ring/router
      [;; Unauthenticated by design - the generated spec/docs describe the
       ;; shape of the API, they don't serve any account's data, and
       ;; requiring a token just to read documentation would defeat the
       ;; point of publishing an OpenAPI spec for the self-hosted-API
       ;; tooling ecosystem to consume. See AUTH_SURFACE.edn's :auth :none
       ;; sign-off for these two paths.
       ["/api/v1"
        {:coercion rcm/coercion}
        ["/openapi.json"
         {:get {:no-doc  true
                :handler (openapi/create-openapi-handler)}}]
        ["/docs/*"
         {:get {:no-doc  true
                :handler (swagger-ui/create-swagger-ui-handler
                           {:url "/api/v1/openapi.json"})}}]]

       ;; Unauthenticated by design, same as openapi.json/docs above but for
       ;; a different reason: there's no credential yet to resolve an actor
       ;; from (login/bootstrap/complete-invite establish one; session is
       ;; the one read of it that must work with none) - see
       ;; api-v1.auth's namespace docstring and docs/adr/0003's dual-auth
       ;; carve-out. Still coerced (bodies/responses are real, typed
       ;; shapes) and still CSRF-gated on the unsafe methods, just not
       ;; behind wrap-actor.
       ["/api/v1"
        {:middleware [tracing/wrap-route
                      rrc/coerce-exceptions-middleware
                      rrc/coerce-request-middleware
                      rrc/coerce-response-middleware]
         :coercion   rcm/coercion}
        (v1-auth/routes secure-store config invitation-mailer)]

       ["/api/v1"
        ;; wrap-actor MUST precede the coercion middlewares in this vector
        ;; (reitit applies :middleware left-to-right, outermost first) -
        ;; coercion is what turns a malformed/missing request body into a
        ;; 400, and an unauthenticated caller must get a 401 before that
        ;; check ever runs, not a schema-validation error disclosed ahead
        ;; of authentication. Verified directly: with coercion applied via
        ;; the router-level :data (outside every route's own :middleware)
        ;; instead, an unauthenticated POST /api/v1/ops with an empty body
        ;; got 400, not 401.
        {:middleware [tracing/wrap-route
                      [actor/wrap-actor secure-store]
                      problem/wrap-unavailable
                      rrc/coerce-exceptions-middleware
                      rrc/coerce-request-middleware
                      rrc/coerce-response-middleware]
         :coercion   rcm/coercion}

        ["/whoami"
         {:get {:summary   "Who the current session or Bearer token authenticates as."
                :responses {200 {:body v1-schema/account}}
                :handler   whoami-handler}}]

        ["/ops"
         {:post {:summary    "Submit an atomic or composite graph operation - the same op vocabulary the WS protocol speaks."
                 :parameters {:body v1-schema/ops-body}
                 :responses  {200 {:body v1-schema/ops-response}
                              400 {:body v1-schema/ops-response}
                              503 {:description "Fluree did not answer. The change may be saved: look before you send it again."}}
                 :handler    (ops-handler api)}}]

        ["/pages"
         {:get {:summary   "List every page in the graph."
                :responses {200 {:body [:map [:pages [:vector v1-schema/page-summary]]]}}
                :handler   (pages-list-handler api)}}]

        ["/pages/:title"
         {:get {:summary    "Read a page's full internal-representation document."
                :parameters {:path v1-schema/title-path}
                :responses  {200 {:body v1-schema/document}
                             404 {:body v1-schema/problem-response}}
                :handler    (page-read-handler api)}}]

        ["/pages/:title/history"
         {:get {:summary    "The changes to a page, newest first. `before` asks for those before a change."
                :parameters {:path v1-schema/title-path :query v1-schema/versions-query}
                :responses  {200 {:body [:map [:versions [:vector v1-schema/version]]]}
                             404 {:body v1-schema/problem-response}}
                :handler    (page-versions-handler api)}}]

        ["/pages/:title/history/:seq"
         {:get {:summary    "A page as it was right after a change: any one, not only one to that page."
                :parameters {:path v1-schema/version-path}
                :responses  {200 {:body v1-schema/document}
                             404 {:body v1-schema/problem-response}}
                :handler    (page-version-handler api)}}]

        ["/blocks/:uid"
         {:get {:summary    "Read a block's full internal-representation document."
                :parameters {:path v1-schema/uid-path}
                :responses  {200 {:body v1-schema/document}
                             404 {:body v1-schema/problem-response}}
                :handler    (block-read-handler api)}}]

        ["/blocks/:uid/reactions"
         {:get {:summary    "The reaction tree for a single block."
                :parameters {:path v1-schema/uid-path}
                :responses  {200 {:body [:map [:reactions v1-schema/document]]}
                             404 {:body v1-schema/problem-response}}
                :handler    (block-reactions-handler api)}}]

        ["/comments"
         {:get {:summary   "Every block tagged as a comment (:entity/type \"[[athens/comment]]\")."
                :responses {200 {:body [:map [:comments [:vector v1-schema/document]]]}}
                :handler   (comments-list-handler api)}}]

        ["/types/:title/blocks"
         {:get {:summary    "Every block of a user-defined type (:entity/type \"[[title]]\")."
                :parameters {:path v1-schema/title-path}
                :responses  {200 {:body [:map [:blocks [:vector v1-schema/document]]]}}
                :handler    (type-blocks-handler api)}}]

        (v1-tokens/routes secure-store)
        (v1-admin/routes secure-store invitation-mailer datascript op-log config)
        (v1-instance-features/routes secure-store)
        (v1-users/routes secure-store)
        (v1-telemetry/routes)
        (v1-assets/routes datascript asset-store api
                          (or (-> config :config :assets :max-upload-bytes)
                              web.assets/default-max-upload-bytes))]])))


(defn make-handler
  [datascript op-log config asset-store secure-store invitation-mailer]
  (ring/ring-handler (make-router datascript op-log config asset-store secure-store invitation-mailer)))
