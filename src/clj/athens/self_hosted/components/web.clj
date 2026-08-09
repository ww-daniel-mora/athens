(ns athens.self-hosted.components.web
  (:require
    [athens.common-events                  :as common-events]
    [athens.common-events.schema           :as schema]
    [athens.common.logging                 :as log]
    [athens.self-hosted.auth               :as auth]
    [athens.self-hosted.clients            :as clients]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.secure-store       :as secure-store-domain]
    [athens.self-hosted.web.admin          :as web.admin]
    [athens.self-hosted.web.api-v1         :as api-v1]
    [athens.self-hosted.web.assets         :as web.assets]
    [athens.self-hosted.web.auth           :as web.auth]
    [athens.self-hosted.web.datascript     :as datascript]
    [athens.self-hosted.web.oidc           :as web.oidc]
    [athens.self-hosted.web.presence       :as presence]
    [athens.self-hosted.web.tokens         :as web.tokens]
    [athens.self-hosted.web.users          :as web.users]
    [com.stuartsierra.component            :as component]
    [compojure.core                        :as compojure]
    [datascript.core                       :as d]
    [iapetos.collector.ring                :as iapetos.ring]
    [muuntaja.middleware                   :as muuntaja.mw]
    [org.httpkit.server                    :as http]
    [ring.middleware.params                :as ring.params]
    [ring.middleware.resource              :as ring.resource]
    [ring.middleware.session               :as ring.session]
    [ring.middleware.session.memory        :as ring.session.memory]
    [ring.util.response                    :as ring.response]))


;; WebSocket handlers

(defn close-handler
  [channel status]
  (let [{:keys [username] :as session} (clients/get-client-session channel)]
    (clients/remove-client! channel)
    ;; Notify clients after removing the one that left.
    (presence/goodbye-handler session)
    (log/info "username:" (pr-str username) "!! closed connection, status:" (pr-str status))))


(defn- valid-event-handler
  "Processes valid event received from the client. http-session is the
  Ring session established at WS upgrade time (see make-websocket-handler)
  - :presence/hello and :op/atomic both need it, to resolve a trusted
  identity live against the db instead of a client-supplied or cached
  one, see web.presence/hello-handler and web.datascript/atomic-op-handler."
  [datascript fluree config secure-store channel username http-session {:event/keys [id type presence-id] :as data}]
  (cond
    (and (false? username)
         (not= :presence/hello type))
    (do
      (log/warn "Message out of order, didn't say :presence/hello.")
      (common-events/build-event-rejected id
                                          :introduce-yourself
                                          {:protocol-error :client-not-introduced}))

    (and presence-id (not= presence-id username))
    (do
      (log/warn "Message presence-id didn't match username")
      (common-events/build-event-rejected id
                                          :presence-id-mismatch
                                          {:presence-id presence-id
                                           :username    username}))

    :else
    (if-let [result (cond
                      (contains? presence/supported-event-types type)
                      (presence/presence-handler (:conn datascript) secure-store channel http-session data)

                      (= :op/atomic type)
                      (datascript/atomic-op-handler datascript fluree config secure-store channel http-session data)

                      :else
                      (do
                        (log/error (pr-str username) "-> receive-handler, unsupported event:" (pr-str type))
                        (common-events/build-event-rejected id
                                                            (str "Unsupported event: " type)
                                                            {:unsupported-type type})))]
      (merge {:event/id id}
             result)
      (log/error "username:" (pr-str username) ", event-id:" (pr-str id) ", type:" (pr-str type) "No result for `valid-event-handler`"))))


(def ^:private forwardable-events
  #{:op/atomic})


(defn- make-receive-handler
  [datascript fluree config secure-store http-session]
  (fn receive-handler
    [channel msg]
    (let [username (clients/get-client-username channel)
          data     (common-events/deserialize msg)
          errors   (common-events/validate-serialized-event msg)]
      (cond
        ;; TODO: we should be able to validate the serialized event without deserializing it, but
        ;; we also need to build a rejected event to pass back to the client, and to do that we need
        ;; the :event/id, which we only get after deserializing the event.
        ;; I think this means that we should separate the :event/id from the payload itself.
        errors
        (do
          (log/warn "username:" username "Invalid serialized event received, errors:" errors)
          (clients/send! channel (common-events/build-event-rejected (:event/id data)
                                                                     "Invalid serialized event"
                                                                     errors)))

        (not (schema/valid-event? data))
        (let [explanation (schema/explain-event data)]
          (log/warn "username:" username "Invalid event received, explanation:" explanation)
          (clients/send! channel (common-events/build-event-rejected (:event/id data)
                                                                     (str "Invalid event: " (pr-str data))
                                                                     explanation)))

        :else
        (let [{:event/keys [id type]} data]
          (log/info "Received valid event" "username:" username ", event-id:" id ", type:" (common-events/find-event-or-atomic-op-type data))
          (metrics/inc! :athens/websocket-messages-total {:type (str type) :direction "in"})
          (let [{:event/keys [status]
                 :as         result} (valid-event-handler datascript fluree config secure-store channel username http-session data)]
            (log/debug "username:" username ", event-id:" id ", processed with status:" status)
            ;; forward to everyone if accepted
            (when (and (= :accepted status)
                       (contains? forwardable-events type))
              (log/debug "Forwarding accepted event, event-id:" (pr-str id))
              (clients/broadcast! data))
            ;; acknowledge
            (clients/send! channel result)))))))


(defn- make-websocket-handler
  "The Ring request is available here, before the upgrade to a channel -
  its :session (populated by wrap-session, see make-handler) is captured
  once per connection and closed over by the receive-handler, so
  :presence/hello can trust it instead of the client-supplied identity."
  [datascript fluree config secure-store]
  (fn websocket-handler
    [request]
    (http/as-channel request
                     {:on-close   close-handler
                      :on-receive (make-receive-handler datascript fluree config secure-store (:session request))})))


(defn- make-ws-route
  [datascript fluree config secure-store]
  (compojure/routes
    (compojure/GET "/ws" []
                   (make-websocket-handler datascript fluree config secure-store))))


(defn- healthy?
  "Cheap, read-only liveness check: DataScript is checked via a trivial
  query (proves the conn is actually queryable, not just non-nil); Fluree is
  checked by confirming its connection was established at startup - skipped
  entirely in :in-memory? mode, where there's no Fluree connection at all by
  design."
  [datascript fluree config secure-store]
  (let [in-memory?  (-> config :config :in-memory?)
        ds-ok? (try
                (some? (d/q '[:find ?e :where [?e :block/uid _]] @(:conn datascript)))
                (catch Exception ex
                  (log/error ex "health-check: DataScript query failed")
                  false))
        fl-ok? (or in-memory? (some? @(:conn-atom fluree)))]
    {:datascript   ds-ok?
     :fluree       fl-ok?
     :secure-store (secure-store-domain/healthy? secure-store)}))


(defn- make-health-check-route
  [datascript fluree config secure-store]
  (compojure/routes
    (compojure/GET "/health-check" []
                   (let [status (healthy? datascript fluree config secure-store)]
                     (if (every? true? (vals status))
                       {:status  200
                        :headers {"Content-Type" "text/html; charset=utf-8"
                                  "Access-Control-Allow-Origin" "*"}
                        :body    "ok"}
                       {:status  503
                        :headers {"Content-Type" "text/html; charset=utf-8"
                                  "Access-Control-Allow-Origin" "*"}
                        :body    (str "unhealthy: " (pr-str status))})))))


(defn wrap-no-cache
  "Static build assets (index.html, js/compiled/app.js, css) never change
  filename between deploys - no content hash, no version query string -
  so with no explicit cache directive, a browser's own heuristic caching
  can silently keep serving a stale build indefinitely after a deploy.
  This happened for real (see MODERNIZATION_LEARNINGS.md): a fixed bug
  looked unfixed because the browser never re-fetched app.js. `no-cache`
  (not `no-store`) still lets the browser keep a local copy, but forces
  it to revalidate with the server (a cheap conditional GET, answered
  from the existing Last-Modified support) before ever using it, so a
  new deploy is picked up on the very next request."
  [handler]
  (fn [request]
    (when-let [response (handler request)]
      (assoc-in response [:headers "Cache-Control"] "no-cache"))))


(compojure/defroutes web-client
                     (-> (compojure/GET "/" [] (ring.response/resource-response "public/index.html"))
                         (ring.resource/wrap-resource "public")
                         wrap-no-cache))


(defn make-metrics-handler
  "The handler for the SEPARATE metrics listener (see WebServer's start) -
  never mounted on the main :http port. Just iapetos'
  wrap-metrics-expose (serves the registry in Prometheus text format at
  GET /metrics, nothing else) - request instrumentation itself
  (wrap-instrumentation) stays on the main handler below, since RED
  metrics for the app's own traffic are worth collecting regardless of
  whether the scrape endpoint is enabled at all. Bearer-auth-gated when
  `token` is non-nil, reusing web.auth/constant-time-eq? rather than a
  second timing-safe-comparison implementation."
  [registry token]
  (let [not-found (fn [_request] {:status 404 :body "Not found"})
        exposed   (iapetos.ring/wrap-metrics-expose not-found registry {:path "/metrics"})]
    (if token
      (fn [request]
        (let [auth-header (get-in request [:headers "authorization"])
              provided    (when (and auth-header (.startsWith ^String auth-header "Bearer "))
                            (subs auth-header 7))]
          (if (web.auth/constant-time-eq? provided token)
            (exposed request)
            {:status 401 :body {:error "A valid Bearer token is required (Authorization: Bearer <token>)."}})))
      exposed)))


(defn make-handler
  "Wrapped with iapetos' wrap-instrumentation, which records
  http_requests_total/http_request_latency_seconds RED metrics for every
  request - but, deliberately, never wrap-metrics-expose: this handler
  (the main :http port) never serves GET /metrics itself. That's
  make-metrics-handler's job, on its own separate port (see WebServer's
  start and docs/OBSERVABILITY.md) - so \"don't publish/route that port\"
  is sufficient to keep metrics private, with no path to remember
  excluding from whatever fronts the main port. Also wrapped with
  ring.middleware.session (in-memory store - sessions don't survive a
  restart, an acceptable v1 tradeoff, see docs/AUTH_DESIGN.md) so
  /auth/login and /auth/complete-invite can establish an identity later
  requests, and the WS handshake (see make-websocket-handler), can read
  via (:session request), and (when :oidc is configured) with wrap-oidc,
  which needs both wrap-params (parses the ?code=/?state= callback query
  string) and wrap-session (persists OAuth2/PKCE state across the
  redirect) to have already run - both are applied outside/after it here.
  Also wrapped with muuntaja's wrap-format (JSON/EDN :body-params
  decoding), applied exactly once, here, rather than locally by each
  route group: muuntaja's decoder reads the request :body stream eagerly,
  and compojure/routes tries every route group in sequence via `some`
  regardless of whether it ends up matching, so a route group wrapping
  itself locally would silently exhaust the body before it ever reached
  a later group's own decode attempt. api-v1/make-handler (a
  reitit.ring/ring-handler, not a compojure route group) composes into
  this same fallthrough chain with no special wrapping - it returns nil
  for anything outside /api/v1, exactly like a non-matching compojure
  group would, and its own coercion reads from the :body-params this
  same global wrap-format already decoded, not a second body-read.
  The configured AssetStore (see web.assets/make-store) is constructed
  once here and threaded into both web.assets' own routes and api-v1's
  GraphApi, so :asset/create's existence guard (graph_api.clj) and actual
  upload/serving share the exact same store instance."
  [datascript fluree config metrics oidc secure-store invitation-mailer]
  (let [asset-store (web.assets/make-store (-> config :config :assets))]
    (-> (compojure/routes web-client
                          (make-health-check-route datascript fluree config secure-store)
                          (web.auth/make-routes secure-store config)
                          (web.admin/make-routes secure-store invitation-mailer)
                          (web.users/make-routes secure-store)
                          (web.tokens/make-routes secure-store)
                          (web.assets/make-routes datascript fluree config asset-store secure-store)
                          (web.oidc/make-routes secure-store config oidc)
                          (make-ws-route datascript fluree config secure-store)
                          (api-v1/make-handler datascript fluree config asset-store secure-store))
        (web.oidc/wrap-oidc oidc)
        (iapetos.ring/wrap-instrumentation (:registry metrics))
        muuntaja.mw/wrap-format
        ring.params/wrap-params
        (ring.session/wrap-session {:store (ring.session.memory/memory-store)}))))


(defrecord WebServer
  [config httpkit metrics-httpkit datascript fluree metrics oidc secure-store invitation-mailer]

  component/Lifecycle

  (start
    [component]
    (if httpkit
      (do
        (log/warn "Server already started, it's ok. Though it means we're not managing it properly.")
        component)
      (let [;; select only the fields we care about for the startup log
            printable-config (-> config :config (select-keys [:http :fluree :datascript :nrepl :metrics]))
            metrics-config   (-> config :config :metrics)]
        (log/info "Starting WebServer with config:" (pr-str printable-config))
        ;; Pi-hole-style first-run gate (see auth/bootstrap-token's docstring):
        ;; only worth printing when bootstrap is actually still reachable (no
        ;; account exists yet) and no operator-pinned CONFIG_EDN override
        ;; already makes this log line redundant.
        (when (and (not (auth/any-users? secure-store))
                   (not (-> config :config :bootstrap-token)))
          (log/warn "No accounts exist yet. To create the first (admin) account, POST /auth/bootstrap with bootstrap-token:" auth/bootstrap-token))
        (cond-> (assoc component :httpkit
                       (http/run-server (make-handler datascript fluree config metrics oidc secure-store invitation-mailer)
                                        (-> config :config :http)))
          ;; A separate listener, only started at all when explicitly
          ;; enabled - no open socket for /metrics otherwise. :token falls
          ;; back to METRICS_TOKEN, the same env-var-fallback pattern
          ;; web.assets/make-s3-client already uses for S3 credentials -
          ;; never baked into CONFIG_EDN itself, see config.default.edn's
          ;; own comment on :metrics.
          (:enabled? metrics-config)
          (assoc :metrics-httpkit
                 (http/run-server (make-metrics-handler
                                    (:registry metrics)
                                    (or (:token metrics-config) (System/getenv "METRICS_TOKEN")))
                                  {:port (:port metrics-config)}))))))


  (stop
    [component]
    (log/info "Stopping WebServer")
    (when httpkit (httpkit :timeout 100))
    (when metrics-httpkit (metrics-httpkit :timeout 100))
    (assoc component :httpkit nil :metrics-httpkit nil)))


(defn new-web-server
  []
  (map->WebServer {}))
