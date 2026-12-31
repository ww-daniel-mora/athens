(ns athens.self-hosted.components.web
  (:require
    [athens.common-events                  :as common-events]
    [athens.common-events.schema           :as schema]
    [athens.features.accounts.core         :as accounts]
    [athens.features.graph-access.core     :as graph-access]
    [athens.features.provider-groups.core  :as provider-groups]
    [athens.features.provisioning.core     :as provisioning]
    [athens.features.sign-in.core          :as sign-in]
    [athens.features.single-sign-on.core   :as single-sign-on]
    [athens.lib.logging.core               :as log]
    [athens.lib.problem.core               :as problem]
    [athens.lib.scim.core                  :as scim]
    [athens.lib.secrets.core               :as secrets]
    [athens.self-hosted.clients            :as clients]
    [athens.self-hosted.components.graphs  :as graphs]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.components.oidc    :as oidc]
    [athens.self-hosted.directory          :as directory]
    [athens.self-hosted.health             :as health]
    [athens.self-hosted.reading-directory  :as reading-directory]
    [athens.self-hosted.renaming           :as renaming]
    [athens.self-hosted.tracing            :as tracing]
    [athens.self-hosted.web.api-v1         :as api-v1]
    [athens.self-hosted.web.datascript     :as datascript]
    [athens.self-hosted.web.errors         :as web.errors]
    [athens.self-hosted.web.graph-address  :as graph-address]
    [athens.self-hosted.web.graph-read     :as graph-read]
    [athens.self-hosted.web.presence       :as presence]
    [athens.self-hosted.web.session        :as session]
    [clojure.string                        :as str]
    [com.stuartsierra.component            :as component]
    [compojure.core                        :as compojure]
    [iapetos.collector.ring                :as iapetos.ring]
    [muuntaja.core                         :as muuntaja]
    [muuntaja.middleware                   :as muuntaja.mw]
    [org.httpkit.server                    :as http]
    [ring.middleware.anti-forgery          :as anti-forgery]
    [ring.middleware.content-type          :as ring.content-type]
    [ring.middleware.gzip                  :as ring.gzip]
    [ring.middleware.not-modified          :as ring.not-modified]
    [ring.middleware.params                :as ring.params]
    [ring.middleware.resource              :as ring.resource]
    [ring.middleware.x-headers             :as ring.x-headers]
    [ring.util.response                    :as ring.response])
  (:import
    (java.net
      URI)
    (java.util.concurrent
      Executors
      ScheduledExecutorService
      TimeUnit)
    (org.slf4j
      MDC)))


;; WebSocket handlers

(defn close-handler
  [channel status]
  (let [{:keys [username] :as session} (clients/get-client-session channel)]
    (clients/remove-client! channel)
    ;; Notify clients after removing the one that left. Not everyone said hello.
    (when session
      (presence/goodbye-handler session))
    (log/info "username:" (pr-str username) "!! closed connection, status:" (pr-str status))))


(defn- valid-event-handler
  "Processes valid event received from the client. http-session is the
  Ring session established at WS upgrade time (see make-websocket-handler)
  - :presence/hello, :graph/read and :op/atomic need it, to resolve a trusted
  identity live against the db instead of a client-supplied or cached
  one, see web.presence/hello-handler and web.datascript/atomic-op-handler."
  [datascript op-log secure-store channel username http-session {:event/keys [id type presence-id] :as data}]
  (cond
    ;; A channel is registered only by an accepted :presence/hello, which
    ;; checks the HTTP session against the SecureStore. Until then nothing
    ;; else is handled. This must ask the registry: get-client-username
    ;; returns the string "<unknown>" for an unregistered channel, never
    ;; false, so a test on the username lets every event through.
    (and (nil? (clients/get-client-session channel))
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
                      (presence/presence-handler (:conn datascript) (:connection op-log) secure-store channel http-session data)

                      (= :graph/read type)
                      (graph-read/handler datascript op-log secure-store channel http-session data)

                      (= :op/atomic type)
                      (datascript/atomic-op-handler datascript op-log secure-store channel http-session data)

                      :else
                      (do
                        (log/error (pr-str username) "-> receive-handler, unsupported event:" (pr-str type))
                        (common-events/build-event-rejected id
                                                            (str "Unsupported event: " type)
                                                            {:unsupported-type type})))]
      (merge {:event/id id}
             result)
      (log/error "username:" (pr-str username) ", event-id:" (pr-str id) ", type:" (pr-str type) "No result for `valid-event-handler`"))))


(defn- make-receive-handler
  [datascript op-log secure-store http-session]
  (fn receive-handler
    [channel msg]
    (let [username (clients/get-client-username channel)
          data     (try (common-events/deserialize msg) (catch Exception _ nil))
          errors   (when data (common-events/validate-serialized-event msg))
          ;; Bound for the whole cond below, not just the :else branch's own
          ;; log calls - every log/* call anywhere in this call tree
          ;; (valid-event-handler, presence-handler, atomic-op-handler, the
          ;; shared .cljc resolver) picks it up automatically via SLF4J MDC
          ;; and src/clj/logback.xml's %X{event-id} pattern token, without
          ;; each call site needing to pass it explicitly. See
          ;; docs/adr/0007-event-id-as-correlation-id.md.
          event-id (:event/id data)]
      (when event-id (MDC/put "event-id" (str event-id)))
      (try
        (cond
          (nil? data)
          (throw (ex-info "This is not a message" {:type :unreadable-message}))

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
            ;; The explanation quotes the event, which can hold text from the graph.
            (log/warn "Invalid event received, event-id:" (:event/id data))
            (clients/send! channel (common-events/build-event-rejected (:event/id data)
                                                                       (str "Invalid event: " (pr-str data))
                                                                       explanation)))

          :else
          (let [{:event/keys [id type]} data]
            (log/info "Received valid event" "username:" username ", event-id:" id ", type:" (common-events/find-event-or-atomic-op-type data))
            (metrics/inc! :athens/websocket-messages-total {:type (str type) :direction "in"})
            (let [{:event/keys [status]
                   :as         result} (tracing/with-span "receive event" {:athens.event/id   (str id)
                                                                           :athens.event/type (str (common-events/find-event-or-atomic-op-type data))}
                                                          (valid-event-handler datascript op-log secure-store channel username http-session data))]
              (log/debug "username:" username ", event-id:" id ", processed with status:" status)
              ;; acknowledge
              (clients/send! channel result))))
        (catch Exception ex
          ;; The client waits for an answer and there is none. A closed
          ;; connection is one: it connects again and sends what had no answer.
          (log/error "Closing a connection, its message failed with" (.getName (class ex)) (pr-str (:type (ex-data ex))))
          (http/close channel))
        (finally
          (when event-id (MDC/remove "event-id")))))))


(defn- same-origin?
  "Browsers send the page's origin with a WebSocket request, and the session
  cookie along with it, whichever site the page is from. CSRF headers cannot be
  set on such a request, so this check takes their place. Programs that are not
  browsers send no origin."
  [{:keys [headers]}]
  (let [{:strs [origin host]} headers]
    (or (nil? origin)
        (= host (.getRawAuthority (URI/create origin))))))


(defn- make-websocket-handler
  "The Ring request is available here, before the upgrade to a channel -
  its :session (populated by wrap-session, see make-handler) is captured
  once per connection and closed over by the receive-handler, so
  :presence/hello can trust it instead of the client-supplied identity."
  [datascript op-log secure-store]
  (fn websocket-handler
    [request]
    (if (same-origin? request)
      (http/as-channel request
                       {:on-close   close-handler
                        :on-receive (make-receive-handler datascript op-log secure-store (:session request))})
      {:status 403 :body {:error "This origin may not connect."}})))


(defn- refuse-websocket
  "Opens a connection that refuses every message. A browser does not tell the client why
  the server did not open one, so the client would go on trying."
  [request]
  (if (same-origin? request)
    (http/as-channel request
                     {:on-receive (fn [channel message]
                                    (if-some [id (:event/id (try (common-events/deserialize message) (catch Exception _ nil)))]
                                      (clients/send! channel (presence/unauthenticated id))
                                      (http/close channel)))})
    {:status 403 :body {:error "This origin may not connect."}}))


(defn- make-ws-route
  [datascript op-log secure-store]
  (compojure/routes
    (compojure/GET "/ws" []
                   (make-websocket-handler datascript op-log secure-store))))


(defn- make-health-check-route
  [datascript op-log secure-store]
  (compojure/routes
    (compojure/GET "/health-check" []
                   (let [status (health/check datascript op-log secure-store)]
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
  "Makes the browser ask before it uses its copy of a client file. The files
  keep their names from one version to the next, so without this a browser
  could go on using an old one. An unchanged file is answered with 304 and no
  body: see `web-client`."
  [handler]
  (fn [request]
    (when-let [response (handler request)]
      (assoc-in response [:headers "Cache-Control"] "no-cache"))))


(def csrf-safe-header
  "Any non-blank value on this header proves the request came from
  same-origin JS (a cross-site form POST - the actual CSRF attack vector -
  cannot set custom headers), so ring-anti-forgery's :safe-header mode
  accepts it in place of a server-issued token. A client on the
  same origin needs no more."
  "X-Requested-With")


(def ^:private json-only
  "The API has one format, so that every client gets what the reference says."
  (muuntaja/create (update muuntaja/default-options :formats select-keys ["application/json"])))


(defn wrap-anti-forgery-except-bearer
  "CSRF protection for every session-cookie-authenticated route. Bearer
  -token requests (PATs, via /api/v1) are structurally exempt, not merely
  configured that way: a cross-site page can forge a cookie-carrying
  request (the actual attack this middleware exists to stop) because
  cookies are attached ambiently by the browser, but it has no way to
  read or attach another user's Authorization header, since browsers
  never attach Authorization ambiently the way they do cookies or cached
  Basic-Auth credentials. This exemption is correct from day one - see
  the /grill-with-docs session recorded in docs/adr/0003 - not a gap
  patched in after the fact, so it's applied by never routing a Bearer
  request through the anti-forgery check at all, rather than adding a
  bypass condition inside it."
  [handler]
  (let [protected (anti-forgery/wrap-anti-forgery
                    handler
                    {:safe-header    csrf-safe-header
                     :strategy       session/header-only-csrf
                     :error-response (problem/forbidden "Send a token, or the header X-Requested-With. (CSRF)")})]
    (fn [request]
      (if (sign-in/bearer-token request)
        (handler request)
        (protected request)))))


(defn- wrap-same-file
  "Answers 304 when the browser holds this very file. Ring's own middleware does so
  for a newer one too, and after going back to an older release a browser would
  keep the newer client."
  [handler]
  (fn [request]
    (let [response (handler request)]
      (if (= (get-in request [:headers "if-modified-since"] ::none)
             (ring.response/get-header response "Last-Modified"))
        (ring.not-modified/not-modified-response response request)
        response))))


(compojure/defroutes web-client
                     (-> (compojure/GET "/" [] (-> (ring.response/resource-response "public/index.html")
                                                   (ring.response/content-type "text/html; charset=utf-8")))
                         (ring.resource/wrap-resource "public")
                         ;; Browsers are told not to guess the type
                         ;; (see wrap-security-headers).
                         (ring.content-type/wrap-content-type
                           {:mime-types {"webmanifest" "application/manifest+json"}})
                         ;; Inside wrap-gzip, which would otherwise compress a
                         ;; body that a 304 then throws away.
                         wrap-same-file
                         ring.gzip/wrap-gzip
                         wrap-no-cache))


(defn- erase-deleted!
  "Deletes what the deleted graphs kept outside the SecureStore. What does not work now is
  left for the next time: the next graph that is deleted, or the next start."
  [graphs secure-store]
  (doseq [{:graph/keys [uid ledger]} (graph-access/to-erase secure-store)]
    (try
      (graphs/erase! graphs uid ledger)
      (graph-access/erased! secure-store uid)
      (catch Exception ex
        ;; Not the message: that of a file has its name, and that of a service what it was sent.
        (log/error "The content of the deleted graph" uid "is not all gone. It is tried again at the next start."
                   (.getName (class ex)) (pr-str (:type (ex-data ex))))))))


(defn- make-graphs-handler
  "Everything in `/g/`: the graphs besides the first. A graph is loaded only for someone
  who is in it, and for a token only when that person lets agents in. For anyone else it is
  not there.

  `first-api` answers what is not about a graph, so that signing in works at each address,
  with one limit for all. The files of the client are those of the first graph, so that a
  browser keeps one copy of them. `handler-of` returns the handler of a graph, given its uid
  and its ledger."
  [first-api secure-store read-access-token handler-of]
  (fn [{address :uri :as request}]
    (when-some [{:keys [graph uri]} (graph-address/parse address)]
      (let [request (assoc request :uri uri)]
        (cond
          (api-v1/of-account? first-api uri)
          (first-api request)

          ;; The client asks for its files next to the page.
          (= "/" uri)
          (if (str/ends-with? address "/")
            (web-client request)
            (ring.response/redirect (str address "/")))

          (web-client request)
          (ring.response/redirect uri)

          :else
          (let [ledger (when-some [{:keys [token/access] :user/keys [uid]} (sign-in/caller secure-store read-access-token request)]
                         (when-not (and access (= :none (graph-access/agent-access secure-store graph uid)))
                           (:ledger (graph-access/ledger secure-store graph uid))))]
            (cond
              ledger                ((handler-of graph ledger) request)
              (:websocket? request) (refuse-websocket request)
              :else                 (problem/not-found "There is no such graph."))))))))


(defn make-metrics-handler
  "The handler for the SEPARATE metrics listener (see WebServer's start) -
  never mounted on the main :http port. Just iapetos'
  wrap-metrics-expose (serves the registry in Prometheus text format at
  GET /metrics, nothing else) - request instrumentation itself
  (wrap-instrumentation) stays on the main handler below, since RED
  metrics for the app's own traffic are worth collecting regardless of
  whether the scrape endpoint is enabled at all. Bearer-auth-gated when
  `token` is non-nil."
  [registry token]
  (let [not-found (fn [_request] {:status 404 :body "Not found"})
        exposed   (iapetos.ring/wrap-metrics-expose not-found registry {:path "/metrics"})]
    (if token
      (fn [request]
        (let [auth-header (get-in request [:headers "authorization"])
              provided    (when (and auth-header (.startsWith ^String auth-header "Bearer "))
                            (subs auth-header 7))]
          (if (secrets/same? provided token)
            (exposed request)
            {:status 401 :body {:error "A valid Bearer token is required (Authorization: Bearer <token>)."}})))
      exposed)))


(defn- content-security-policy
  "Scripts only from here. Pages may show images and embed pages from anywhere,
  which is what their authors' links ask for. The development build of the
  client loads its code with eval; the release build does not."
  [debug?]
  (str/join "; " ["default-src 'self'"
                  (cond-> "script-src 'self'" debug? (str " 'unsafe-eval'"))
                  "style-src 'self' 'unsafe-inline'"
                  "img-src * data: blob:"
                  "media-src * data: blob:"
                  "font-src 'self' data:"
                  "connect-src 'self' ws: wss:"
                  "frame-src http: https:"
                  "object-src 'none'"
                  "base-uri 'self'"
                  "form-action 'self'"
                  "frame-ancestors 'self'"]))


(defn- wrap-security-headers
  [handler debug?]
  (let [headers {"Content-Security-Policy" (content-security-policy debug?)
                 "Referrer-Policy"         "same-origin"}]
    (-> (fn [request]
          (some-> (handler request)
                  (update :headers #(merge headers %))))
        (ring.x-headers/wrap-content-type-options :nosniff)
        (ring.x-headers/wrap-frame-options :sameorigin))))


(defn- first-graph?
  "Whether someone new is in the first graph. Only `true` counts, which is the default."
  [config]
  (true? (get-in config [:config :oidc :join-first-graph?] true)))


(defn- directory-tells
  "Whom to tell of what a directory changes, see `provisioning/handler`."
  [config rename!]
  {:first-graph? (first-graph? config)
   :rename!      rename!
   :welcome!     directory/welcome!
   :moved!       directory/moved!
   :new-photos!  directory/show-photos!
   :signed-out!  clients/disconnect-user!})


(defn- make-provisioning-handler
  "What a directory asks with SCIM, or nil when there is none that does. It gets nothing that
  a person can do here, and a person gets nothing of this."
  [config secure-store tell]
  (when (= :scim (oidc/directory config))
    (let [handler (provisioning/handler secure-store (-> config :config :scim :token) tell)]
      (fn [request]
        (handler (cond-> request
                   ;; Behind a proxy that ends TLS. Answers have the address of what they are about.
                   (sign-in/https? request) (assoc :scheme :https)))))))


(defn- wrap-provisioning
  "Outside the protection of sessions, which a directory has none of."
  [handler provisioning]
  (if provisioning
    #(or (provisioning %) (handler %))
    handler))


(defn- wrap-json
  "SCIM reads and writes its own JSON."
  [handler]
  (let [as-json (muuntaja.mw/wrap-format handler json-only)]
    (fn [{:keys [uri] :as request}]
      (if (str/starts-with? uri scim/path)
        (handler request)
        (as-json request)))))


(defn- graph-handlers
  "What answers about graphs, given a WebServer with everything that it uses:

  - `:ws` and `:api`, the routes of the first graph
  - `:open-graph`, a function of a graph and its ledger that opens it, with its `:handler`
  - `:rename!`, which gives an account another name, see `renaming/rename!`"
  [{:keys [config oidc secure-store invitation-mailer graphs]}]
  (let [{:keys [datascript] :as first-graph} (:first-graph graphs)
        blocks-of     (fn [{:graph/keys [uid ledger]}]
                        (if (= graph-access/first-graph uid)
                          (graphs/count-blocks @(:conn datascript))
                          (graphs/blocks-in graphs uid ledger)))
        graph-handler (fn [{:keys [datascript op-log meaning files]} & [rename!]]
                        {:ws  (make-ws-route datascript op-log secure-store)
                         :api (api-v1/make-handler datascript op-log config files secure-store invitation-mailer
                                                   {:read-access-token (:read-access-token oidc)
                                                    :meaning           (:meaning meaning)
                                                    :blocks-of         blocks-of
                                                    :erase-deleted!    #(erase-deleted! graphs secure-store)
                                                    :rename!           rename!})})
        open-graph    (fn [graph ledger]
                        (graphs/open! graphs graph ledger
                                      (fn [{:keys [datascript op-log] :as parts}]
                                        (let [{:keys [ws api]} (graph-handler parts)]
                                          {:parts   parts
                                           :handler (compojure/routes (make-health-check-route datascript op-log secure-store)
                                                                      ws
                                                                      api)}))))
        ;; What is about an account is asked of the first graph, so only its handler gets this.
        rename!       (partial renaming/rename! secure-store
                               (fn [graph ledger]
                                 (if (= graph-access/first-graph graph)
                                   first-graph
                                   (:parts (open-graph graph ledger)))))]
    (merge (graph-handler first-graph rename!)
           {:open-graph open-graph :rename! rename!})))


(defn- everything
  "The handler of the main port, see `make-handler`."
  [{:keys [config metrics oidc secure-store graphs]} {:keys [ws api open-graph rename!]}]
  (let [{:keys [datascript op-log]} (:first-graph graphs)
        {:keys [issuer] :as oidc-config} (-> config :config :oidc)]
    (-> (compojure/routes web-client
                          (make-health-check-route datascript op-log secure-store)
                          (single-sign-on/routes secure-store oidc {:issuer           issuer
                                                                    :sign-up?         (single-sign-on/sign-up? oidc-config)
                                                                    :first-graph?     (first-graph? config)
                                                                    :directory?       (oidc/directory? config)
                                                                    :welcome!         directory/welcome!
                                                                    :remember-groups! directory/remember-groups!
                                                                    :rename!          rename!})
                          (web.errors/wrap-unavailable
                            (make-graphs-handler api secure-store (:read-access-token oidc) (comp :handler open-graph)))
                          ws
                          api)
        (single-sign-on/wrap oidc)
        wrap-anti-forgery-except-bearer
        (wrap-provisioning (make-provisioning-handler config secure-store (directory-tells config rename!)))
        (iapetos.ring/wrap-instrumentation (:registry metrics))
        tracing/wrap-server-span
        wrap-json
        ring.params/wrap-params
        (sign-in/with-sessions secure-store)
        (web.errors/wrap-errors #(slurp (muuntaja/encode json-only "application/json" %)))
        (wrap-security-headers (-> config :config :athens-debug boolean)))))


(defn make-handler
  "Wrapped with iapetos' wrap-instrumentation, which records
  http_requests_total/http_request_latency_seconds RED metrics for every
  request - but, deliberately, never wrap-metrics-expose: this handler
  (the main :http port) never serves GET /metrics itself. That's
  make-metrics-handler's job, on its own separate port (see WebServer's
  start) - so \"don't publish/route that port\"
  is sufficient to keep metrics private, with no path to remember
  excluding from whatever fronts the main port. Also wrapped with
  sign-in/with-sessions (sessions kept in the SecureStore) so
  POST /api/v1/auth/login and /complete-invite can establish an identity
  later requests, and the WS handshake (see make-websocket-handler), can
  read via (:session request), and (when :oidc is configured) with
  single-sign-on/wrap, which needs both wrap-params (parses the ?code=/?state=
  callback query string) and wrap-session (persists OAuth2/PKCE state
  across the redirect) to have already run - both are applied
  outside/after it here. Also wrapped with muuntaja's wrap-format
  (it reads and writes the JSON of the API), applied exactly once, here.
  api-v1/make-handler (a reitit.ring/ring-handler - the only route
  surface left on this port now, every domain having moved there, see
  its own namespace docstring) composes into the fallthrough chain
  alongside web-client/health-check/oidc/WS with no special wrapping -
  it returns nil for anything outside /api/v1, and its own coercion
  reads from the :body-params this same global wrap-format already
  decoded, not a second body-read. The AssetStore of a graph (see
  web.assets/make-store) comes with its other parts and is threaded into
  api-v1's assets routes AND its GraphApi, so :asset/create's existence
  guard (graph_api.clj) and actual upload/serving share the exact same
  store instance. The other graphs get the same routes, each with its own
  datascript, op-log, meaning and files. wrap-anti-forgery-except-bearer sits inside
  wrap-session's scope (needs :session already populated - see its own
  docstring for why the Bearer exemption is structural, not configured)
  and outside wrap-format (its 403 body is a plain map, encoded by
  wrap-format like every other error response)."
  [server]
  (everything server (graph-handlers server)))


(defn- use-groups!
  "What the configuration says of groups counts from the start of the server."
  [config secure-store]
  (let [source (oidc/group-source config)
        {:keys [admin-group groups-claim]} (-> config :config :oidc)]
    (when (and admin-group (nil? source))
      (log/warn "The setting :admin-group of :oidc does nothing without :groups-claim, :scim or :ldap."))
    (when (and groups-claim (= :directory source))
      (log/warn "The setting :groups-claim of :oidc does nothing beside a directory, which says what groups there are."))
    (when (and (= :directory source) (nil? (-> config :config :oidc)))
      (log/warn "The people that the directory adds cannot sign in without :oidc."))
    (provider-groups/configure! secure-store {:source source :admin-group admin-group})))


(defn- start-closing-ended!
  "Looks every minute for connections of people who may not be there any more. Returns what
  to shut down to end that."
  []
  (doto (Executors/newSingleThreadScheduledExecutor)
    (.scheduleWithFixedDelay (fn []
                               ;; One that throws would be the last.
                               (try (clients/disconnect-ended!)
                                    (catch Exception ex
                                      (log/warn "Could not look for ended connections." {:error (.getName (class ex))}))))
                             1 1 TimeUnit/MINUTES)))


(defrecord WebServer
  [config httpkit metrics-httpkit closing-ended reading-directory graphs metrics oidc secure-store invitation-mailer]

  component/Lifecycle

  (start
    [component]
    (if httpkit
      (do
        (log/warn "Server already started, it's ok. Though it means we're not managing it properly.")
        component)
      (let [metrics-config (-> config :config :metrics)
            handlers       (graph-handlers component)]
        (log/info "Starting the web server on port" (-> config :config :http :port))
        ;; Pi-hole-style first-run gate (see sign-in/process-setup-token):
        ;; only worth printing when bootstrap is actually still reachable (no
        ;; account exists yet) and no operator-pinned CONFIG_EDN override
        ;; already makes this log line redundant.
        (when (and (not (accounts/any? secure-store))
                   (not (-> config :config :bootstrap-token)))
          (log/warn "No accounts exist yet. To create the first (admin) account, POST /api/v1/auth/bootstrap with bootstrap-token:" sign-in/process-setup-token))
        (use-groups! config secure-store)
        ;; Beside the start, as Fluree can take long for it.
        (future (erase-deleted! graphs secure-store))
        (cond-> (assoc component
                       :closing-ended (start-closing-ended!)
                       :reading-directory (when (= :ldap (oidc/directory config))
                                            (reading-directory/start! (-> config :config :ldap)
                                                                      #(provisioning/follow! secure-store (directory-tells config (:rename! handlers)) %)))
                       :httpkit
                       (http/run-server (everything component handlers)
                                        ;; An address holds the title of a page, or a place in a list.
                                        (merge {:max-line 65536} (-> config :config :http))))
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
    (when closing-ended (.shutdownNow ^ScheduledExecutorService closing-ended))
    (when reading-directory (reading-directory/stop! reading-directory))
    (when httpkit (httpkit :timeout 100))
    (when metrics-httpkit (metrics-httpkit :timeout 100))
    (assoc component :httpkit nil :metrics-httpkit nil :closing-ended nil :reading-directory nil)))


(defn new-web-server
  []
  (map->WebServer {}))
