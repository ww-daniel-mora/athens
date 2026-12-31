(ns athens.self-hosted.components.web-test
  "Proves the metrics-listener split (see components/web.clj's own
  docstrings) against REAL http-kit sockets, not just handler logic -
  matching auth_surface_test.clj's own 'a check that looks right in a
  docstring but isn't actually wired' discipline. Specifically: no
  listener at all (connection-refused, not merely a 404) on the metrics
  port when disabled; the main :http port never serves /metrics either
  way; the metrics port serves it when enabled; the optional Bearer
  token actually gates it."
  (:require
    [athens.common-db                  :as common-db]
    [athens.features.accounts.core :as accounts]
    [athens.features.api-tokens.core :as api-tokens]
    [athens.features.graph-access.core :as graph-access]
    [athens.features.meaning.core      :as meaning]
    [athens.features.membership.core   :as membership]
    [athens.lib.ldap.core              :as ldap]
    [athens.self-hosted.clients        :as clients]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.components.web :as web]
    [athens.self-hosted.core           :as core]
    [athens.self-hosted.directory      :as directory]
    [athens.self-hosted.fluree         :as fluree]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.java.io                   :as io]
    [clojure.string                    :as string]
    [clojure.test                      :as t :refer [deftest is testing]]
    [com.stuartsierra.component        :as component]
    [datascript.core                   :as d]
    [iapetos.collector.jvm             :as jvm]
    [iapetos.collector.ring            :as iapetos.ring]
    [iapetos.core                      :as prometheus]
    [ring.middleware.oauth2            :as oauth2])
  (:import
    (java.io
      ByteArrayOutputStream
      PrintStream)
    (java.net
      ConnectException
      Socket
      URI)
    (java.net.http
      HttpClient
      HttpRequest
      HttpRequest$BodyPublishers
      HttpResponse$BodyHandlers)
    (java.time
      Duration)))


(def ^:dynamic *secure-store* nil)


(defn- with-secure-store
  [test-fn]
  (helpers/with-store
    (fn [store]
      (binding [*secure-store* store]
        (test-fn)))))


(t/use-fixtures :each with-secure-store)


(defn- test-registry
  []
  (-> (prometheus/collector-registry)
      jvm/initialize
      iapetos.ring/initialize))


(defn- test-webserver
  "A real, fully-wired WebServer component - the same record production
  boots, component/start/stop called directly rather than via a full
  system (oidc is safe as {} at construction time)."
  [metrics-config http-port & [{:keys [meaning oidc scim ldap]}]]
  (component/start
    (web/map->WebServer
      {:config     {:config {:in-memory? true
                             :http       {:port http-port}
                             :metrics    metrics-config
                             :scim       scim
                             :ldap       ldap}}
       :graphs     {:first-graph {:datascript {:conn (common-db/create-conn)}
                                  :op-log     (op-log-helpers/new-op-log)
                                  :meaning    {:meaning meaning}}}
       :metrics    {:registry (test-registry)}
       :oidc       (or oidc {})
       :secure-store *secure-store*})))


(def ^:private http-client (HttpClient/newHttpClient))


(defn- get-request
  [port path & [headers]]
  (let [builder  (-> (HttpRequest/newBuilder)
                     (.uri (URI. (str "http://localhost:" port path)))
                     (.timeout (Duration/ofSeconds 2)))
        _        (doseq [[k v] headers] (.header builder ^String k ^String v))
        request  (-> builder .GET .build)
        response (.send http-client request (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode response) :body (.body response)}))


(defn- connection-refused?
  [port]
  (try
    (.close (Socket. "localhost" ^int port))
    false
    (catch ConnectException _ true)))


(defn- post-request
  "Content-Type defaults to application/json unless the caller's own
   headers map supplies one (e.g. \"application/transit+json\") - never
   both, Java's HttpRequest.Builder.header adds rather than replaces, so
   setting the default unconditionally would send two Content-Type
   headers whenever a caller wanted a different one."
  [port path body & [headers]]
  (let [content-type (get headers "Content-Type" "application/json")
        builder  (-> (HttpRequest/newBuilder)
                     (.uri (URI. (str "http://localhost:" port path)))
                     (.timeout (Duration/ofSeconds 2))
                     (.header "Content-Type" content-type)
                     (.POST (HttpRequest$BodyPublishers/ofString body)))
        _        (doseq [[k v] (dissoc headers "Content-Type")] (.header builder ^String k ^String v))
        request  (.build builder)
        response (.send http-client request (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode response) :body (.body response)}))


(deftest the-api-has-the-search-by-meaning-of-the-installation
  (helpers/insert-account! *secure-store* {:uid "ann" :email "ann@example.com" :display-name "Ann" :role :member})
  (let [auth   {"Authorization" (str "Bearer " (:token/value (api-tokens/make! *secure-store* "ann" {:access :read})))}
        asked  (atom nil)
        server (test-webserver {:enabled? false :port 0 :token nil} 18395 {:meaning ::running})]
    (try
      (with-redefs [meaning/like (fn [& args] (reset! asked args) [])]
        (is (= 200 (:status (get-request 18395 "/api/v1/blocks?like=heating" auth))))
        (is (= [::running "heating"] (take 2 @asked))))
      (finally (component/stop server))))
  (testing "which starts before it"
    (is (contains? (component/dependencies (:webserver (core/new-system))) :graphs))))


(deftest the-api-over-a-connection
  (helpers/insert-account! *secure-store*
                           {:uid "admin-uid" :email "admin-uid@example.com" :display-name "Admin" :role :admin})
  (let [token  (:token/value (api-tokens/make! *secure-store* "admin-uid" {:access :write}))
        server (test-webserver {:enabled? false :port 0 :token nil} 18394)
        auth   {"Authorization" (str "Bearer " token)}
        send!  #(post-request 18394 "/api/v1/ops" % auth)]
    (try
      (testing "takes and gives JSON"
        (is (= 200 (:status (send! "{\"ops\": [{\"type\": \"page/new\", \"title\": \"Über\"}, {\"type\": \"block/new\", \"uid\": \"b\", \"position\": {\"title\": \"Über\", \"relation\": \"first\"}}]}"))))
        (let [{:keys [status body]} (get-request 18394 "/api/v1/pages?limit=1" auth)]
          (is (= 200 status))
          (is (re-find #"\"title\":\"Über\"" body))))
      (testing "in no other format, whatever is asked for"
        (is (re-find #"^\{\"data\"" (:body (get-request 18394 "/api/v1/pages" (assoc auth "Accept" "application/transit+json"))))))
      (testing "refuses what is not an operation"
        (is (= 400 (:status (send! "{\"ops\": [{\"type\": \"no/such\"}]}")))))
      (testing "and what is not JSON, with a problem like any other"
        (let [{:keys [status body]} (send! "{\"ops\": [")]
          (is (= 400 status))
          (is (re-find #"^\{.*urn:athens:problem:validation-failed" body))))
      (testing "reads a list to its end past a very long title"
        (let [title (apply str (repeat 9000 "é"))]
          (is (= 200 (:status (send! (str "{\"ops\": [{\"type\": \"page/new\", \"title\": \"" title "\"}, {\"type\": \"page/new\", \"title\": \"" title "z\"}]}")))))
          (loop [cursor nil, left 10]
            (let [{:keys [status body]} (get-request 18394 (str "/api/v1/pages?limit=1" (some->> cursor (str "&cursor="))) auth)
                  next (second (re-find #"\"nextCursor\":\"([^\"]+)" body))]
              (is (= 200 status))
              (is (pos? left))
              (when (and next (= 200 status) (pos? left))
                (recur next (dec left)))))))
      (testing "answers 503 when Fluree does not answer, as the change may be saved"
        (with-redefs [fluree/select (fn [& _] (throw (ex-info "Fluree did not answer" {:type :fluree/unanswered})))]
          (is (= 503 (:status (send! "{\"ops\": [{\"type\": \"page/new\", \"title\": \"P\"}]}"))))))
      (testing "says that an address or a method does not exist"
        (is (re-find #"not-found" (:body (get-request 18394 "/api/v1/nothing" auth))))
        (is (= 405 (:status (post-request 18394 "/api/v1/pages" "{}" auth)))))
      (finally (component/stop server)))))


(deftest a-program-gets-in-with-a-token-of-the-provider
  (helpers/insert-account! *secure-store*
                           {:uid "ann-uid" :email "ann@example.com" :display-name "Ann" :role :member})
  (accounts/connect! *secure-store* "ann-uid" {:issuer "https://idp.example.com" :subject "ann"})
  (let [read   (fn [token] (when (= "good" token) {:issuer "https://idp.example.com" :subject "ann" :access :read :client "agent"}))
        server (test-webserver {:enabled? false :port 0 :token nil} 18395 {:oidc {:read-access-token read}})
        status (fn [token] (:status (get-request 18395 "/api/v1/whoami" {"Authorization" (str "Bearer " token)})))]
    (try
      (is (= [200 401] (map status ["good" "bad"])))
      (finally (component/stop server)))))


(deftest never-logs-the-credentials-of-a-body-that-is-not-json
  (let [server   (test-webserver {:enabled? false} 18399)
        err      System/err
        captured (ByteArrayOutputStream.)]
    (try
      ;; http-kit writes the errors that nobody caught to stderr.
      (System/setErr (PrintStream. captured true))
      (let [{:keys [status body]} (post-request 18399 "/api/v1/ops" "{\"ops\": ["
                                                {"Authorization" "Bearer the-token"
                                                 "Cookie"        "ring-session=the-cookie"})]
        (System/setErr err)
        (is (= 400 status))
        (is (re-find #"urn:athens:problem:validation-failed" body))
        (is (not (re-find #"the-token|the-cookie" (str captured)))))
      (finally
        (System/setErr err)
        (component/stop server)))))


(deftest metrics-listener-off-by-default
  (testing "no listener at all on the metrics port when :metrics :enabled? is false -
            connection-refused, not just an unauthenticated 404 on an open port - and
            the main :http port never serves /metrics either"
    (let [server (test-webserver {:enabled? false :port 18091 :token nil} 18090)]
      (try
        (is (nil? (:metrics-httpkit server)))
        (is (connection-refused? 18091))
        (is (= 404 (:status (get-request 18090 "/metrics"))))
        (finally (component/stop server))))))


(deftest metrics-listener-enabled-no-token
  (testing "serves the registry on its own port with no token configured; the main
            :http port still never serves it"
    (let [server (test-webserver {:enabled? true :port 18092 :token nil} 18190)]
      (try
        (is (some? (:metrics-httpkit server)))
        (let [result (get-request 18092 "/metrics")]
          (is (= 200 (:status result)))
          (is (re-find #"http_requests_total" (:body result))))
        (is (= 404 (:status (get-request 18190 "/metrics"))))
        (finally (component/stop server))))))


(deftest metrics-listener-token-gated
  (testing "401s with no/wrong Authorization, 200s with the right Bearer token"
    (let [server (test-webserver {:enabled? true :port 18093 :token "s3cr3t-token"} 18290)]
      (try
        (is (= 401 (:status (get-request 18093 "/metrics"))))
        (is (= 401 (:status (get-request 18093 "/metrics" {"Authorization" "Bearer wrong-token"}))))
        (is (= 200 (:status (get-request 18093 "/metrics" {"Authorization" "Bearer s3cr3t-token"}))))
        (finally (component/stop server))))))


(deftest metrics-handler-path-and-method-behavior
  (testing "make-metrics-handler in isolation - non-/metrics paths and non-GET methods,
            no real socket needed"
    (let [handler (web/make-metrics-handler (test-registry) nil)]
      (is (= 404 (:status (handler {:request-method :get :uri "/" :headers {}}))))
      (is (= 405 (:status (handler {:request-method :post :uri "/metrics" :headers {}})))))))


;; CSRF (wrap-anti-forgery-except-bearer) - real http-kit socket, same
;; discipline as the metrics tests above: prove the gate is actually wired
;; into make-handler, not just correct as isolated logic.


(deftest csrf-blocks-session-post-without-header
  (testing "a POST to a real session-cookie route with no X-Requested-With header
            is rejected 403 before auth logic ever runs - wrong credentials would
            normally 401, proving the CSRF gate fires first, not as a side effect
            of the credentials being wrong"
    (let [server (test-webserver {:enabled? false :port 0 :token nil} 18390)]
      (try
        (let [result (post-request 18390 "/api/v1/auth/login" "{\"email\":\"nobody@example.com\",\"password\":\"wrong\"}")]
          (is (= 403 (:status result)))
          (is (re-find #"CSRF" (:body result))))
        (finally (component/stop server))))))


(deftest csrf-allows-session-post-with-header
  (testing "the same request WITH the header reaches real handler logic -
            401 invalid-credentials, not 403 CSRF rejection, proving the header
            requirement doesn't block legitimate unauthenticated flows like
            login itself"
    (let [server (test-webserver {:enabled? false :port 0 :token nil} 18391)]
      (try
        (let [result (post-request 18391 "/api/v1/auth/login"
                                   "{\"email\":\"nobody@example.com\",\"password\":\"wrong\"}"
                                   {"X-Requested-With" "XMLHttpRequest"})]
          (is (= 401 (:status result)))
          (is (re-find #"Invalid email or password" (:body result))))
        (finally (component/stop server))))))


(deftest csrf-unaffected-on-get
  (testing "a GET is unaffected either way - anti-forgery only gates unsafe methods"
    (let [server (test-webserver {:enabled? false :port 0 :token nil} 18392)]
      (try
        (is (not= 403 (:status (get-request 18392 "/api/v1/auth/session"))))
        (finally (component/stop server))))))


(deftest csrf-exempts-bearer-requests
  (testing "a POST carrying an Authorization: Bearer header is exempt from the
            CSRF gate entirely, with no X-Requested-With header needed - reaches
            the route's own Bearer-auth check instead (401 invalid token, not
            403 CSRF rejection), proving external /api/v1 callers aren't broken
            by this gate"
    (let [server (test-webserver {:enabled? false :port 0 :token nil} 18393)]
      (try
        (let [result (post-request 18393 "/api/v1/ops" "{}"
                                   {"Authorization" "Bearer not-a-real-token"})]
          (is (= 401 (:status result)))
          (is (re-find #"Bearer token" (:body result))))
        (finally (component/stop server))))))


;; The WebSocket gate: until :presence/hello has registered a channel, no
;; other event type is handled. The gate once tested the username against
;; false, but an unregistered channel's username is the string "<unknown>",
;; so every event went through; a :presence/update then registered the
;; channel, and it received every live edit without an account.
(deftest websocket-refuses-events-before-hello
  (reset! clients/clients {})
  (try
    (let [handle  #'web/valid-event-handler
          channel :anonymous-channel
          refused (fn [event]
                    (let [result (handle nil nil nil channel
                                         (clients/get-client-username channel) nil
                                         (assoc event :event/id (random-uuid)))]
                      (is (= :rejected (:event/status result)) (pr-str (:event/type event)))
                      (is (= :introduce-yourself (:reject/reason result)))
                      (is (empty? @clients/clients) "the channel is not registered")))]
      (testing "a presence update"
        (refused {:event/type :presence/update
                  :event/args {:block-uid "block-1" :color "blue"}}))
      (testing "a graph op"
        (refused {:event/type :op/atomic
                  :event/op   {:op/type :block/save
                               :op/atomic? true
                               :op/args {:block/uid "b" :block/string "x"}}})))
    (finally
      (reset! clients/clients {}))))


(defn- client-file
  [uri headers]
  (web/web-client {:request-method :get :scheme :http :uri uri :headers headers}))


(defn- body-size
  [{:keys [body]}]
  (with-open [out (ByteArrayOutputStream.)]
    (io/copy body out)
    (.size out)))


(deftest client-files-are-sent-compressed-and-once
  (doseq [uri ["/" "/css/katex.min.css"]]
    (testing uri
      (let [plain  (client-file uri {})
            zipped (client-file uri {"accept-encoding" "gzip, deflate, br"})]
        (testing "a browser that takes gzip gets it"
          (is (= "gzip" (get-in zipped [:headers "Content-Encoding"])))
          (is (= "Accept-Encoding" (get-in zipped [:headers "Vary"])))
          (is (< (body-size zipped) (body-size plain))))
        (testing "one that does not gets the file as it is"
          (is (nil? (get-in plain [:headers "Content-Encoding"]))))
        (testing "a browser asks each time, and is sent only what changed"
          (is (= "no-cache" (get-in zipped [:headers "Cache-Control"])))
          (let [kept    (get-in zipped [:headers "Last-Modified"])
                answer  (client-file uri {"accept-encoding"   "gzip, deflate, br"
                                          "if-modified-since" kept})
                asked   #(client-file uri {"if-modified-since" %})]
            (is (= 304 (:status answer)))
            (is (nil? (:body answer)))
            (is (= "no-cache" (get-in answer [:headers "Cache-Control"])))
            (is (= 200 (:status (asked "Thu, 01 Jan 1970 00:00:00 GMT"))))
            (is (= 200 (:status (asked "Fri, 01 Jan 2100 00:00:00 GMT")))
                "a newer one, from before the server went back a release")))))))


(defn- signs-in-at-the-provider
  "Goes through the whole server as Ann: to `start`, to the provider and back. Returns where
  the browser ends, and the uids that were welcomed. `oidc` is added to the configuration.
  `named` is what the provider calls her, and `conn` has the first graph."
  [oidc start query & [{:keys [named conn scim ldap] :or {named "Ann" conn (common-db/create-conn)}}]]
  (let [welcomed (atom [])
        profile  {:authorize-uri "https://idp.example.com/authorize" :access-token-uri "https://idp.example.com/token"
                  :client-id "id" :client-secret "secret" :scopes [:openid]
                  :launch-uri "/oidc/login" :redirect-uri "/oidc/callback" :landing-uri "/oidc/complete"}]
    (with-redefs [directory/welcome!      (fn [_ uid] (swap! welcomed conj uid))
                  oauth2/get-access-token (constantly {:token "the-token"})]
      (let [handler  (web/make-handler
                       {:graphs            {:first-graph {:datascript {:conn conn}
                                                          :op-log     (op-log-helpers/new-op-log)}}
                        :config            {:config {:in-memory? true :scim scim :ldap ldap :oidc (merge {:issuer "https://idp.example.com"} oidc)}}
                        :metrics           {:registry (test-registry)}
                        :secure-store      *secure-store*
                        :invitation-mailer (mailer/map->SmtpInvitationMailer {:smtp-config {:enabled? false}})
                        :oidc              {:provider      (constantly {:profile profile})
                                            :who-signed-in (fn [given _]
                                                             (when (= "the-token" given)
                                                               {:subject "ann" :external-id "ann" :email "ann@example.com"
                                                                :email-verified? true :name named}))}})
            cookie   (atom nil)
            visit    (fn [uri query]
                       (let [response (handler {:request-method :get :uri uri :query-string query :scheme :https
                                                :headers (cond-> {"host" "athens.example.com"}
                                                           @cookie (assoc "cookie" @cookie))})]
                         (when-some [[given] (get-in response [:headers "Set-Cookie"])]
                           (reset! cookie (first (string/split given #";"))))
                         (get-in response [:headers "Location"])))]
        (when query
          (is (= "/oidc/login" (visit start query))))
        (let [[_ state] (re-find #"state=([^&]+)" (visit "/oidc/login" nil))]
          (is (= "/oidc/complete" (visit "/oidc/callback" (str "code=c&state=" state)))))
        {:ends-at (visit "/oidc/complete" nil) :welcomed @welcomed}))))


(defn- ann
  []
  (accounts/of-identity *secure-store* "https://idp.example.com" "ann"))


(deftest an-invite-through-single-sign-on
  (testing "goes through the whole server: to the provider, back, and into an account"
    (let [admin  (helpers/bootstrap-admin! *secure-store*)
          token  (:invite/token (membership/invite! *secure-store* (:user/uid admin) {:kind :link :role :member :graph "first"}))
          result (signs-in-at-the-provider {} "/oidc/invite" (str "invite-token=" token))]
      (is (= "Ann" (:user/display-name (ann))))
      (is (= {:ends-at "/" :welcomed [(:user/uid (ann))]} result)))))


(deftest signing-up-through-single-sign-on
  (helpers/bootstrap-admin! *secure-store*)
  (testing "needs the setting, as a boolean"
    (doseq [oidc [{} {:allow-sign-up? false} {:allow-sign-up? "false"} {:allow-sign-up? nil}]]
      (is (= "/?oidc=not-invited" (:ends-at (signs-in-at-the-provider oidc "/oidc/login" nil))) (pr-str oidc))
      (is (nil? (ann)))))
  (testing "makes an account that is in the first graph"
    (let [result (signs-in-at-the-provider {:allow-sign-up? true} "/oidc/login" nil)]
      (is (= {:ends-at "/" :welcomed [(:user/uid (ann))]} result))
      (is (= [:member ["first"]] [(:user/role (ann)) (map :graph/uid (graph-access/mine *secure-store* (:user/uid (ann))))])))))


(deftest signing-up-without-the-first-graph
  (helpers/bootstrap-admin! *secure-store*)
  (is (= "/" (:ends-at (signs-in-at-the-provider {:allow-sign-up? true :join-first-graph? false} "/oidc/login" nil))))
  (is (= [:active []] [(:user/status (ann)) (graph-access/mine *secure-store* (:user/uid (ann)))])))


(deftest signing-up-with-an-unclear-setting-stays-out-of-the-first-graph
  (helpers/bootstrap-admin! *secure-store*)
  (signs-in-at-the-provider {:allow-sign-up? true :join-first-graph? "no"} "/oidc/login" nil)
  (is (= [:active []] [(:user/status (ann)) (graph-access/mine *secure-store* (:user/uid (ann)))])))


(deftest a-new-name-at-the-provider
  (helpers/bootstrap-admin! *secure-store*)
  (signs-in-at-the-provider {:allow-sign-up? true} "/oidc/login" nil)
  (let [conn (common-db/create-conn)]
    (d/transact! conn [{:node/title "@Ann" :block/uid "ann-page"}])
    (testing "goes through the whole server, to the account and to the page of the person"
      (is (= "/" (:ends-at (signs-in-at-the-provider {} "/oidc/login" nil {:named "Anna" :conn conn}))))
      (is (= "Anna" (:user/display-name (ann))))
      (is (= "ann-page" (common-db/get-page-uid @conn "@Anna"))))))


(deftest a-directory-says-who-has-an-account
  (helpers/bootstrap-admin! *secure-store*)
  (let [server  (test-webserver {:enabled? false :port 0 :token nil} 18396 {:scim {:token "the-token"}})
        auth    {"Authorization" "Bearer the-token" "Content-Type" "application/scim+json"}
        someone "{\"schemas\": [\"urn:ietf:params:scim:schemas:core:2.0:User\"], \"userName\": \"ann@work.example.com\", \"externalId\": \"ann\", \"displayName\": \"Ann Ä\"}"]
    (try
      (testing "over a connection, with its token and no other"
        (is (= [401 401 200] (map #(:status (get-request 18396 "/scim/v2/Users" %)) [nil {"Authorization" "Bearer other"} auth]))))
      (testing "and the token opens nothing else"
        (is (= 401 (:status (get-request 18396 "/api/v1/whoami" auth)))))
      (testing "in the JSON of SCIM"
        (let [{:keys [status body]} (post-request 18396 "/scim/v2/Users" someone auth)]
          (is (= 201 status))
          (is (re-find #"\"displayName\":\"Ann Ä\"" body))
          (is (re-find #"\"location\":\"http://localhost:18396/scim/v2/Users/" body))
          (is (re-find #"\"https://localhost" (:body (get-request 18396 "/scim/v2/Users" (assoc auth "X-Forwarded-Proto" "https")))))))
      (testing "while the rest of the API speaks its own"
        (is (= 403 (:status (post-request 18396 "/api/v1/auth/login" "{}")))))
      (finally (component/stop server))))
  (testing "and that person signs in to it, without an invite"
    (is (= {:ends-at "/" :welcomed []} (signs-in-at-the-provider {} "/oidc/login" nil {:scim {:token "the-token"}})))
    (is (= ["Ann Ä" "ann@work.example.com"] ((juxt :user/display-name :user/email) (ann))))))


(deftest athens-reads-a-directory
  (helpers/bootstrap-admin! *secure-store*)
  (let [settings {:url "ldap://localhost" :minutes 5}]
    (with-redefs [ldap/reader (fn [_] (constantly {:people [{:id "x-ann" :user-name "ann" :email "ann@example.com" :display-name "Ann Ä"}] :groups []}))]
      (let [server (test-webserver {:enabled? false :port 0 :token nil} 18398 {:ldap settings})]
        (try
          (testing "from the start of the server"
            (is (helpers/soon? #(= "Ann Ä" (:user/display-name (accounts/of-address *secure-store* "ann@example.com"))))))
          (testing "and answers no other"
            (is (= 404 (:status (get-request 18398 "/scim/v2/Users" {"Authorization" "Bearer "})))))
          (finally (component/stop server)))))
    (testing "and that person signs in to their account, without an invite, by their address"
      (is (= {:ends-at "/" :welcomed []} (signs-in-at-the-provider {} "/oidc/login" nil {:ldap settings})))
      (is (= "Ann Ä" (:user/display-name (ann)))))))


(deftest without-a-token-there-is-no-directory
  (doseq [scim [nil {:token nil} {:token " "}]]
    (let [server (test-webserver {:enabled? false :port 0 :token nil} 18397 {:scim scim})]
      (try
        (is (= 404 (:status (get-request 18397 "/scim/v2/Users" {"Authorization" "Bearer "}))) (pr-str scim))
        (finally (component/stop server))))))
