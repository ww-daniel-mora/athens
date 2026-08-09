(ns athens.self-hosted.web.api-v1
  "The unified, versioned, OpenAPI-documented external API - see
  CSRF_PROTECTION_PLAN.md's sibling plan for why this surface sits
  outside wrap-anti-forgery's scope (Bearer tokens have no ambient-
  replay vector, unlike cookies or cached Basic-Auth) and the approved
  plan for why this exists as a second *transport* for the SAME op
  vocabulary the WS protocol speaks (POST /api/v1/ops), not a second,
  independently-designed API surface that could drift from it.

  A reitit.ring/ring-handler, mounted alongside (not replacing) the
  existing compojure route groups in components/web.clj's make-handler -
  returns nil for anything outside /api/v1, so it composes with
  compojure/routes' `some`-based fallthrough with no special wrapping.
  Coercion reads from :body-params/:query-params/:path-params, already
  populated by the SAME global muuntaja.mw/wrap-format every other route
  already goes through - no second body-decoding step, no double-decode
  risk (see make-handler's own docstring on why that matters).

  Two /api/v1 subtrees: /openapi.json and /docs/* are unauthenticated
  (documentation, not data - see their route data for why), everything
  else requires a Bearer token. athens.self-hosted.auth-surface's reitit
  route walk discovers both, and AUTH_SURFACE.edn classifies every one -
  the same registry+sign-off discipline the compojure routes already go
  through, extended to cover this surface too."
  (:require
    [athens.self-hosted.auth               :as auth]
    [athens.self-hosted.graph-api          :as graph-api]
    [athens.self-hosted.web.api-v1.schema  :as v1-schema]
    [reitit.coercion.malli                 :as rcm]
    [reitit.openapi                        :as openapi]
    [reitit.ring                           :as ring]
    [reitit.ring.coercion                  :as rrc]
    [reitit.swagger-ui                     :as swagger-ui]))


(defn- wrap-bearer-auth
  "Resolves the caller's account live, from the raw Authorization header,
  on every single request - same 'never trust a cache' discipline
  active-session-user already established for cookie sessions. Rejects
  outright (401) with no fallback if the header is missing, malformed,
  or names a revoked token/account."
  [handler secure-store]
  (fn [request]
    (let [auth-header (get-in request [:headers "authorization"])
          raw-token   (when (and auth-header (.startsWith ^String auth-header "Bearer "))
                        (subs auth-header 7))
          sender      (some->> raw-token (auth/active-api-token-account secure-store))]
      (if-not sender
        {:status 401 :body {:error "A valid Bearer token is required (Authorization: Bearer <token>)."}}
        (handler (assoc request :sender sender))))))


(defn- ops-handler
  [api]
  (fn [{:keys [sender parameters]}]
    (let [result (graph-api/submit-op! api sender (:body parameters))]
      {:status (if (= :accepted (:event/status result)) 200 400)
       :body   result})))


(defn- pages-list-handler
  [api]
  (fn [_request]
    {:status 200 :body {:pages (graph-api/list-pages api)}}))


(defn- page-read-handler
  [api]
  (fn [{:keys [parameters]}]
    (if-let [page (graph-api/read-page api (get-in parameters [:path :title]))]
      {:status 200 :body page}
      {:status 404 :body {:error "Page not found."}})))


(defn- block-read-handler
  [api]
  (fn [{:keys [parameters]}]
    (if-let [block (graph-api/read-block api (get-in parameters [:path :uid]))]
      {:status 200 :body block}
      {:status 404 :body {:error "Block not found."}})))


(defn- block-reactions-handler
  "Reuses read-block wholesale rather than a bespoke query - the
  internal-representation shape read-block already returns includes
  every property a block has, :reactions among them, so this is just a
  narrower view of data already fully covered."
  [api]
  (fn [{:keys [parameters]}]
    (if-let [block (graph-api/read-block api (get-in parameters [:path :uid]))]
      {:status 200 :body {:reactions (get-in block [:block/properties ":reactions"] {})}}
      {:status 404 :body {:error "Block not found."}})))


(defn- comments-list-handler
  [api]
  (fn [_request]
    {:status 200 :body {:comments (graph-api/list-blocks-by-property api ":entity/type" "[[athens/comment]]")}}))


(defn- tasks-list-handler
  [api]
  (fn [_request]
    {:status 200 :body {:tasks (graph-api/list-blocks-by-property api ":task/title" nil)}}))


(defn make-router
  [datascript fluree config asset-store secure-store]
  (let [api (graph-api/new-graph-api datascript fluree config asset-store)]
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

       ["/api/v1"
        ;; wrap-bearer-auth MUST precede the coercion middlewares in this
        ;; vector (reitit applies :middleware left-to-right, outermost
        ;; first) - coercion is what turns a malformed/missing request
        ;; body into a 400, and an unauthenticated caller must get a 401
        ;; before that check ever runs, not a schema-validation error
        ;; disclosed ahead of authentication. Verified directly: with
        ;; coercion applied via the router-level :data (outside every
        ;; route's own :middleware) instead, an unauthenticated POST
        ;; /api/v1/ops with an empty body got 400, not 401.
        {:middleware [[wrap-bearer-auth secure-store]
                      rrc/coerce-exceptions-middleware
                      rrc/coerce-request-middleware
                      rrc/coerce-response-middleware]
         :coercion   rcm/coercion}

        ["/ops"
         {:post {:summary    "Submit an atomic or composite graph operation - the same op vocabulary the WS protocol speaks."
                 :parameters {:body v1-schema/ops-body}
                 ;; Both branches return the same {:event/status ...} shape
                 ;; exec!/submit-op! already produce (:accepted or :rejected,
                 ;; the latter with :reject/reason and :reject/data) - not the
                 ;; {:error string} shape the 404 routes below use, so this
                 ;; reuses the loose `document` schema for both statuses
                 ;; rather than declaring a mismatched one.
                 :responses  {200 {:body v1-schema/document}
                              400 {:body v1-schema/document}}
                 :handler    (ops-handler api)}}]

        ["/pages"
         {:get {:summary   "List every page in the graph."
                :responses {200 {:body v1-schema/document}}
                :handler   (pages-list-handler api)}}]

        ["/pages/:title"
         {:get {:summary    "Read a page's full internal-representation document."
                :parameters {:path v1-schema/title-path}
                :responses  {200 {:body v1-schema/document}
                             404 {:body v1-schema/error-response}}
                :handler    (page-read-handler api)}}]

        ["/blocks/:uid"
         {:get {:summary    "Read a block's full internal-representation document."
                :parameters {:path v1-schema/uid-path}
                :responses  {200 {:body v1-schema/document}
                             404 {:body v1-schema/error-response}}
                :handler    (block-read-handler api)}}]

        ["/blocks/:uid/reactions"
         {:get {:summary    "The reaction tree for a single block."
                :parameters {:path v1-schema/uid-path}
                :responses  {200 {:body v1-schema/document}
                             404 {:body v1-schema/error-response}}
                :handler    (block-reactions-handler api)}}]

        ["/comments"
         {:get {:summary   "Every block tagged as a comment (:entity/type \"[[athens/comment]]\")."
                :responses {200 {:body v1-schema/document}}
                :handler   (comments-list-handler api)}}]

        ["/tasks"
         {:get {:summary   "Every block carrying a :task/title property."
                :responses {200 {:body v1-schema/document}}
                :handler   (tasks-list-handler api)}}]]])))


(defn make-handler
  [datascript fluree config asset-store secure-store]
  (ring/ring-handler (make-router datascript fluree config asset-store secure-store)))
