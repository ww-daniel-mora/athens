(ns athens.self-hosted.web.live-connection-test
  "Who may hold a WebSocket and what arrives on it, over real sockets."
  (:require
    [athens.common-db                             :as common-db]
    [athens.common-events                         :as common-events]
    [athens.common-events.graph.atomic            :as atomic-graph-ops]
    [athens.common-events.graph.composite         :as composite-ops]
    [athens.features.accounts.core :as accounts]
    [athens.features.api-tokens.core :as api-tokens]
    [athens.features.graph-access.core            :as graph-access]
    [athens.features.provider-groups.core         :as provider-groups]
    [athens.features.provisioning.core            :as provisioning]
    [athens.features.records.core                 :as records]
    [athens.features.sign-in.core                 :as sign-in]
    [athens.lib.secrets.core                      :as secrets]
    [athens.self-hosted.changes                   :as changes]
    [athens.self-hosted.clients                   :as clients]
    [athens.self-hosted.components.graphs         :as graphs]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.components.web            :as web]
    [athens.self-hosted.directory                 :as directory]
    [athens.self-hosted.fluree                    :as fluree]
    [athens.self-hosted.op-log                    :as op-log]
    [athens.self-hosted.op-log-test-helpers       :as op-log-helpers]
    [athens.self-hosted.parts                     :as parts]
    [athens.self-hosted.scim-test-helpers         :as scim]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.data.json                            :as json]
    [clojure.test                                 :refer [deftest is testing use-fixtures]]
    [com.stuartsierra.component                   :as component]
    [datascript.core                              :as d]
    [iapetos.collector.ring                       :as iapetos.ring]
    [iapetos.core                                 :as prometheus]
    [next.jdbc                                    :as jdbc])
  (:import
    (java.net
      URI)
    (java.net.http
      HttpClient
      HttpRequest
      HttpRequest$BodyPublishers
      HttpResponse$BodyHandlers
      WebSocket
      WebSocket$Listener)
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


(def ^:private port 18395)
(def ^:private password "test-only-password")
(def ^:private http-client (HttpClient/newHttpClient))
(def ^:dynamic *conn* nil)
(def ^:dynamic *store* nil)
(def ^:dynamic *op-log* nil)


(def ^:dynamic *graph*
  "The address of the graph that a client connects to."
  "/")


(use-fixtures :each
  (fn [test-fn]
    (reset! clients/clients {})
    (helpers/with-store
      (fn [store]
        (doseq [[uid role] [["alice" :admin] ["bob" :member]]]
          (helpers/insert-account! store {:uid uid :email (str uid "@example.com")
                                          :display-name uid :role role}))
        (let [conn   (common-db/create-conn)
              op-log (op-log-helpers/new-op-log)
              config {:config {:in-memory? true
                               :http       {:port port}
                               ;; Nothing listens on port 1.
                               :language-model {:url "http://127.0.0.1:1/v1" :model "m"}
                               :fluree     (op-log-helpers/new-ledger)
                               :assets     {:backend :disk :disk {:base-path (str (Files/createTempDirectory "athens-assets" (make-array FileAttribute 0)) "/")}}}}
              opened (component/start (assoc (graphs/new-graphs) :config config :metrics {}))
              server (component/start
                       (web/map->WebServer
                         {:config       config
                          :graphs       (assoc opened :first-graph {:datascript {:conn conn} :op-log op-log})
                          :metrics      {:registry (iapetos.ring/initialize (prometheus/collector-registry))}
                          :oidc         {}
                          :invitation-mailer (reify mailer/InvitationMailer
                                               (enabled? [_] false)

                                               (configured [_] nil)

                                               (invitation-url [_ _] nil)

                                               (send-invitation-email! [_ _ _] nil))
                          :secure-store store}))]
          (try
            (binding [*conn* conn *store* store *op-log* op-log] (test-fn))
            (finally (component/stop server)
                     (component/stop opened)
                     (reset! clients/clients {}))))))))


(defn- request
  [method path cookie body & [headers]]
  (let [builder (-> (HttpRequest/newBuilder (URI. (str "http://localhost:" port path)))
                    (.header "Content-Type" "application/json")
                    (.header "X-Requested-With" "test")
                    (.method method (if body
                                      (HttpRequest$BodyPublishers/ofString (json/write-str body))
                                      (HttpRequest$BodyPublishers/noBody))))]
    (when cookie (.header builder "Cookie" cookie))
    (doseq [[k v] headers] (.header builder k v))
    (.send http-client (.build builder) (HttpResponse$BodyHandlers/ofString))))


(defn- login
  [uid]
  (let [response (request "POST" "/api/v1/auth/login" nil {:email (str uid "@example.com") :password password})]
    (assert (= 200 (.statusCode response)) (.body response))
    (first (.split (.get (.firstValue (.headers response) "set-cookie")) ";"))))


(defn- eventually
  [pred]
  (loop [n 0]
    (or (pred)
        (when (< n 200) (Thread/sleep 25) (recur (inc n))))))


(defn- connect
  "Opens a socket. Everything received goes to :received, and :closed? tells
  when the server closed it."
  [cookie origin]
  (let [received (atom [])
        closed?  (atom false)
        partial  (StringBuilder.)
        listener (reify WebSocket$Listener
                   (onText
                     [_ socket data last?]
                     (.append partial data)
                     (when last?
                       (swap! received conj (common-events/deserialize (str partial)))
                       (.setLength partial 0))
                     (.request ^WebSocket socket 1)
                     nil)

                   (onClose [_ _ _ _] (reset! closed? true) nil)

                   (onError [_ _ _] (reset! closed? true)))
        builder  (.newWebSocketBuilder ^HttpClient http-client)]
    (when cookie (.header builder "Cookie" cookie))
    (when origin (.header builder "Origin" origin))
    {:socket   (.join (.buildAsync builder (URI. (str "ws://localhost:" port *graph* "ws")) listener))
     :received received
     :closed?  closed?}))


(defn- say!
  [{:keys [^WebSocket socket]} event]
  (.join (.sendText socket (common-events/serialize event) true)))


(defn- join!
  "Connects as `uid` and says hello, knowing the graph up to position if given."
  [uid & [position & options]]
  (let [client (connect (login uid) (str "http://localhost:" port))]
    (say! client (apply common-events/build-presence-hello-event {:username uid :color "#fff"} position options))
    (assert (eventually #(some (comp #{:accepted} :event/status) @(:received client))))
    client))


(defn- received-changes
  [{:keys [received]}]
  (filterv (comp #{:graph/changed} :event/type) @received))


(defn- seqs
  [client]
  (map (comp :seq :event/args) (received-changes client)))


(defn- graphs
  [{:keys [received]}]
  (into [] (comp (filter (comp #{:graph/loaded} :event/type)) (map :event/args)) @received))


(defn- new-page!
  "Has client create a page and waits for the answer."
  [client title]
  (let [{:event/keys [id] :as event} (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op title))]
    (say! client event)
    (assert (eventually (fn [] (some #(and (= id (:event/id %)) (:event/status %)) @(:received client)))))
    event))


(deftest a-client-that-was-away-gets-only-what-it-missed
  (let [bob                  (join! "bob")
        {:keys [log-id seq]} (first (graphs bob))
        events               (mapv #(new-page! bob (str "Page " %)) (range 3))
        ids                  (map :event/id events)]
    (is (= [(+ seq 1) (+ seq 2) (+ seq 3)] (seqs bob)) "events are numbered without gaps")
    (testing "nothing, one and all of them"
      (doseq [missed [0 1 3]]
        (let [alice (join! "alice" {:log-id log-id :seq (- (+ seq 3) missed)})]
          (is (= (drop (- 3 missed) ids) (map :event/id (received-changes alice))))
          (is (empty? (graphs alice))))))
    (testing "and the whole graph if its position means nothing here"
      (doseq [position [{:log-id "another log" :seq seq} {:log-id log-id :seq (+ seq 4)}]]
        (let [alice (join! "alice" position)]
          (is (= [(+ seq 3)] (map :seq (graphs alice))))
          (is (empty? (received-changes alice))))))
    (testing "an edit sent again gets its number and is not repeated to others"
      (say! bob (first events))
      (is (eventually (fn [] (= 2 (count (filter #(and (= (first ids) (:event/id %)) (:event/status %)) @(:received bob)))))))
      (is (= #{(+ seq 1)} (set (keep #(when (= (first ids) (:event/id %)) (:event/seq %)) @(:received bob)))))
      (is (= 3 (count (received-changes bob)))))))


(deftest what-was-missed-before-the-server-started-is-not-known
  (let [bob      (join! "bob")
        position (select-keys (first (graphs bob)) [:log-id :seq])]
    (new-page! bob "Missed")
    (with-redefs [changes/since (fn [_ {:keys [seq]}] (when (= seq (inc (:seq position))) []))]
      (let [alice (join! "alice" position)]
        (is (= [(inc (:seq position))] (map :seq (graphs alice))) "so the whole graph is sent")
        (is (= ["Missed"] (keep :page/title (:records (first (graphs alice))))))))))


(deftest what-changes-while-the-graph-is-sent-comes-after-it
  (let [bob  (join! "bob")
        all  records/all
        once (atom false)]
    (new-page! bob "Before")
    (with-redefs [records/all (fn [db]
                                (when (compare-and-set! once false true)
                                  (new-page! bob "Meanwhile"))
                                (all db))]
      (let [alice (join! "alice")]
        (is (= ["Before"] (keep :page/title (:records (first (graphs alice))))))
        (is (= ["Meanwhile"] (map :page/title (mapcat (comp :put :event/args) (received-changes alice)))))))))


(defn- new-block!
  [client uid title string]
  (let [{:event/keys [id] :as event} (common-events/build-atomic-event
                                       (composite-ops/make-consequence-op
                                         {:op/type :test}
                                         [(atomic-graph-ops/make-block-new-op uid {:page/title title :relation :last})
                                          (atomic-graph-ops/make-block-save-op uid string)]))]
    (say! client event)
    (assert (eventually (fn [] (some #(and (= id (:event/id %)) (:event/status %)) @(:received client)))))))


(defn- read!
  "Asks for a part of the graph and waits for the answer: its args, or the rejection."
  [client question limit & [after]]
  (let [{:event/keys [id] :as event} (common-events/build-graph-read-event question limit after)
        answers                      (fn [] (filter #(= id (:event/id %)) @(:received client)))]
    (say! client event)
    (assert (eventually #(some :event/status (answers))))
    (or (some :event/args (answers)) (first (answers)))))


(deftest a-client-asks-for-the-parts-it-needs
  (let [bob (join! "bob")]
    (new-page! bob "Work")
    (new-page! bob "Home")
    (new-block! bob "w1" "Work" "one")
    (new-block! bob "w2" "Work" "two")
    (new-block! bob "h1" "Home" "home")
    (let [alice (join! "alice" nil :pages-only? true)
          start (first (graphs alice))]
      (is (= ["Home" "Work"] (sort (keep :page/title (:records start)))))
      (is (empty? (keep :block/uid (:records start))))
      (let [work {:near (some #(when (= "Work" (:page/title %)) (:page/uid %)) (:records start))}]
        (testing "a page, with as much at once as asked for"
          (let [{:keys [records next seq]} (read! alice work 1)]
            (is (= ["w1"] (map :block/uid records)))
            (is (= (:seq start) seq))
            (let [{:keys [records next]} (read! alice work 1 next)]
              (is (= ["w2"] (map :block/uid records)))
              (is (nil? next)))))
        (testing "a place that is none"
          (is (= :rejected (:event/status (read! alice work 1 "somewhere")))))
        (testing "a question that is none"
          (is (= :rejected (:event/status (read! alice {:nearby "w1"} 1)))))
        (testing "someone without an account any more"
          (with-redefs [sign-in/signed-in (constantly nil)]
            (is (= :rejected (:event/status (read! alice work 1))))))))
    (testing "is not for who did not say hello"
      (let [stranger (connect (login "alice") nil)]
        (is (= :rejected (:event/status (read! stranger {} 1))))))))


(deftest a-change-comes-after-the-part-that-does-not-have-it
  (let [bob   (join! "bob")
        _     (new-page! bob "Work")
        _     (new-block! bob "w1" "Work" "one")
        alice (join! "alice" nil :pages-only? true)
        work  (some #(when (= "Work" (:page/title %)) (:page/uid %)) (:records (first (graphs alice))))
        uids  parts/uids]
    (with-redefs [parts/uids (fn [& args]
                               (let [found (apply uids args)]
                                 (new-block! bob "w2" "Work" "two")
                                 found))]
      (let [{:keys [seq records]} (read! alice {:near work} 10)]
        (is (= ["w1"] (map :block/uid records)))
        (is (= [seq] (seqs alice)) "what came while it was looked up is told before, as of the part")))))


(deftest something-that-is-not-a-message-closes-the-connection
  (doseq [text ["garbage" "[" ""]]
    (let [bob (join! "bob")]
      (.join (.sendText ^WebSocket (:socket bob) text true))
      (is (eventually #(deref (:closed? bob))) (pr-str text)))))


(deftest an-edit-that-may-be-saved-is-sent-again
  (let [bob     (join! "bob")
        position (select-keys (first (graphs bob)) [:log-id :seq])
        event   (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "Once"))
        answer  (fn [client] (some #(when (= (:event/id event) (:event/id %)) (:event/status %)) @(:received client)))
        update! fluree/update!
        select  fluree/select
        gone    (ex-info "Fluree did not answer" {:type :fluree/unanswered})
        stored? (atom false)]
    (testing "its sender is not told that it was rejected, but has to connect again"
      (with-redefs [fluree/update! (fn [connection sparql]
                                     (update! connection sparql)
                                     (reset! stored? true)
                                     (throw gone))
                    fluree/select  (fn [connection sparql]
                                     (if @stored? (throw gone) (select connection sparql)))]
        (say! bob event)
        (is (eventually #(deref (:closed? bob))))
        (is (nil? (answer bob)))
        (testing "as often as Fluree is still away"
          (let [again (join! "bob" position)]
            (say! again event)
            (is (eventually #(deref (:closed? again))))
            (is (nil? (answer again)))))))
    (testing "and it is there once"
      (let [again (join! "bob")]
        (say! again event)
        (is (eventually #(= :accepted (answer again))))
        (is (= 1 (count (filter #(= (:event/id event) (:event/id %)) (op-log-helpers/events *op-log*)))))))))


(deftest who-leaves-before-the-graph-is-sent-is-not-there
  (let [alice (join! "alice")
        ;; Something slow has the lock that joining needs.
        left  (op-log/alone (:connection *op-log*) (fn []
                                                     (let [bob (connect (login "bob") nil)]
                                                       (say! bob (common-events/build-presence-hello-event {:username "bob" :color "#000000"} nil))
                                                       (Thread/sleep 300)
                                                       (.abort ^WebSocket (:socket bob))
                                                       (Thread/sleep 300)
                                                       bob)))]
    (is (some? left))
    (say! alice (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "After")))
    (is (eventually #(= 1 (count @clients/clients))))
    (Thread/sleep 300)
    (is (= ["alice"] (map :user/uid (vals @clients/clients))))))


(deftest only-this-origin-may-connect
  (testing "another site's page, with the user's cookie"
    (let [failure (try (connect (login "alice") "https://evil.example") nil
                       (catch Exception ex (or (ex-cause ex) ex)))]
      (is (some? failure))
      (is (empty? @clients/clients))))
  (testing "the app's own page"
    (is (some? (:socket (connect (login "alice") (str "http://localhost:" port))))))
  (testing "a program that is not a browser"
    (is (some? (:socket (connect (login "alice") nil))))))


(deftest revoking-an-account-closes-its-connections
  (let [bob   (join! "bob")
        alice (join! "alice")]
    (is (= 204 (.statusCode (request "DELETE" "/api/v1/users/bob" (login "alice") nil))))
    (is (eventually #(deref (:closed? bob))))
    (is (not @(:closed? alice)))))


(deftest an-account-that-is-revoked-while-it-joins-gets-nothing-more
  (let [alice   (join! "alice")
        cookie  (login "alice")
        all     records/all
        revoke! (delay (request "DELETE" "/api/v1/users/bob" cookie nil))]
    (with-redefs [records/all (fn [db]
                                (let [records (all db)]
                                  (when-not (realized? revoke!)
                                    @revoke!
                                    (new-page! alice "Also not for bob"))
                                  records))]
      (let [bob (connect (login "bob") nil)]
        (say! bob (common-events/build-presence-hello-event {:username "bob" :color "#000000"} nil))
        (is (eventually #(some (comp #{:rejected} :event/status) @(:received bob))))
        (is (= 204 (.statusCode @revoke!)))
        (is (= ["alice"] (map :user/uid (vals @clients/clients))))
        (new-page! alice "Not for bob")
        (is (not-any? #{:graph/loaded :graph/changed} (map :event/type @(:received bob))))))))


(deftest others-are-told-who-the-server-knows-it-was
  (let [alice (join! "alice")
        bob   (join! "bob")]
    (say! bob (assoc (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "Forged"))
                     :event/user-uid "alice"))
    (is (eventually #(seq (received-changes alice))))
    (is (= ["bob"] (map (comp :user :page/created) (mapcat (comp :put :event/args) (received-changes alice)))))))


(deftest everyone-receives-edits-in-the-order-of-the-log
  (let [people (mapv join! ["alice" "bob" "alice" "bob"])
        n      25]
    (run! deref (doall (map-indexed (fn [i person]
                                      (future
                                        (dotimes [k n]
                                          (say! person (common-events/build-atomic-event
                                                         (atomic-graph-ops/make-page-new-op (str "page " i " " k)))))))
                                    people)))
    (is (eventually (fn [] (every? #(= (* n (count people)) (count (received-changes %))) people))))
    (let [titles (fn [person] (mapv :page/title (mapcat (comp :put :event/args) (received-changes person))))
          logged (->> (d/datoms @*conn* :aevt :node/title) (sort-by :e) (map :v) (filter (set (titles (first people)))) vec)]
      (is (= (* n (count people)) (count logged)))
      (doseq [person people]
        (is (= logged (titles person)))))))


(deftest an-op-type-is-checked-inside-a-composite-too
  (let [alice (join! "alice")
        event (common-events/build-atomic-event
                (composite-ops/make-consequence-op
                  {:op/type :block/save}
                  [(atomic-graph-ops/make-asset-create-op (apply str (repeat 64 "a")) "x.html" "text/html" 10)]))]
    (say! alice event)
    (is (eventually #(some (comp #{(:event/id event)} :event/id) @(:received alice))))
    (is (= [:rejected] (keep :event/status (filter (comp #{(:event/id event)} :event/id) @(:received alice)))))
    (is (empty? (d/datoms @*conn* :aevt :asset/hash)))))


(defn- session-count
  []
  (:n (jdbc/execute-one! (:datasource *store*) ["SELECT count(*) AS n FROM sessions"])))


(defn- set-cookie
  [response]
  (.orElse (.firstValue (.headers response) "set-cookie") nil))


(defn- login-request
  [cookie password & [headers]]
  (request "POST" "/api/v1/auth/login" cookie {:email "alice@example.com" :password password} headers))


(deftest sessions
  (testing "a visitor who is not signed in creates none"
    (request "GET" "/api/v1/auth/session" nil nil)
    (request "GET" "/" nil nil)
    (is (zero? (session-count))))
  (testing "signing in again replaces the session: the old id stops working"
    (let [before (login "alice")
          after  (first (.split (set-cookie (login-request before password)) ";"))]
      (is (not= before after))
      (is (= 401 (.statusCode (request "GET" "/api/v1/auth/session" before nil))))
      (is (= 200 (.statusCode (request "GET" "/api/v1/auth/session" after nil))))
      (is (= 1 (session-count)))
      (testing "the database does not hold the cookie's value"
        (is (nil? (jdbc/execute-one! (:datasource *store*) ["SELECT 1 FROM sessions WHERE token_hash = ?"
                                                            (second (.split ^String after "="))]))))
      (testing "it ends at its expiry"
        (jdbc/execute-one! (:datasource *store*) ["UPDATE sessions SET expires_at = '2020-01-01T00:00:00Z'"])
        (is (= 401 (.statusCode (request "GET" "/api/v1/auth/session" after nil)))))))
  (testing "signing out ends it on the server too"
    (let [cookie (login "alice")]
      (request "POST" "/api/v1/auth/logout" cookie nil)
      (is (= 401 (.statusCode (request "GET" "/api/v1/auth/session" cookie nil)))))))


(deftest session-cookie-attributes
  (let [plain  (set-cookie (login-request nil password))
        secure (set-cookie (login-request nil password {"X-Forwarded-Proto" "https"}))]
    (is (re-find #"HttpOnly" plain))
    (is (re-find #"SameSite=Lax" plain))
    (is (not (re-find #"Secure" plain)))
    (is (re-find #"Secure" secure))))


(deftest guessing-a-password
  (testing "is slowed down, for that email only"
    (is (= (repeat 10 401) (repeatedly 10 #(.statusCode (login-request nil "wrong password")))))
    (is (= 429 (.statusCode (login-request nil password))))
    (is (string? (login "bob"))))
  (testing "takes as long for an email without an account"
    (let [hashes (atom [])
          verify secrets/password?]
      (with-redefs [secrets/password? (fn [password stored-hash]
                                        (swap! hashes conj stored-hash)
                                        (verify password stored-hash))]
        (is (nil? (accounts/of-password *store* "nobody@example.com" "some password")))
        (is (= 1 (count @hashes)))
        (is (re-find #"^argon2id" (str (first @hashes))) "a real hash is checked")))))


(deftest client-files-say-what-they-are
  (doseq [[path content-type] {"/"                   "text/html; charset=utf-8"
                               "/css/codemirror.css" "text/css"}]
    (is (= [content-type] (get (.map (.headers (request "GET" path nil nil))) "content-type")) path)))


(deftest security-headers
  (let [headers (.map (.headers (request "GET" "/" nil nil)))]
    (is (= ["nosniff"] (get headers "x-content-type-options")))
    (is (= ["SAMEORIGIN"] (get headers "x-frame-options")))
    (is (re-find #"script-src 'self';" (first (get headers "content-security-policy"))))))


;; Several graphs

(defn- body
  [response]
  (json/read-str (.body response) :key-fn keyword))


(defn- new-graph!
  "Makes a graph and returns it as the API shows it."
  [cookie graph-name]
  (let [response (request "POST" "/api/v1/graphs" cookie {:name graph-name :color "green"})]
    (assert (= 201 (.statusCode response)) (.body response))
    (body response)))


(defn- status
  [method path cookie & [body headers]]
  (.statusCode (request method path cookie body headers)))


(deftest an-ai-service-that-does-not-answer
  (testing "shows in the status for an admin"
    (is (= "noAnswer" (get-in (body (request "GET" "/api/v1/admin/instance" (login "alice") nil)) [:aiServices :languageModel]))))
  (testing "does not take Athens offline"
    (is (= 200 (status "GET" "/health-check" nil)))))


(def ^:private graph-paths
  "One of each kind of what is in a graph."
  [["GET" "api/v1/pages"] ["GET" "api/v1/blocks"] ["GET" "api/v1/links"] ["GET" "api/v1/comments"]
   ["GET" "api/v1/users"] ["GET" "api/v1/assets/abc"] ["GET" "api/v1/pages/Secret/history"]
   ["POST" "api/v1/ops" {:ops [{:type "page/new" :title "Mine now"}]}]
   ["POST" "api/v1/mentions" {:text "Secret"}] ["GET" "ws"] ["GET" "health-check"]])


(deftest a-new-graph-is-there-for-its-maker-only
  (let [alice                 (login "alice")
        bob                   (login "bob")
        {:keys [address uid] :as made} (new-graph! bob "Diary")
        page                  (binding [*graph* address]
                                (let [client (join! "bob")]
                                  (new-page! client "Secret")
                                  (testing "it starts with nothing of the first graph"
                                    (is (not-any? #{"Elsewhere"} (keep :page/title (:records (first (graphs client)))))))
                                  client))]
    (is (= {:name "Diary" :color "green" :role "owner" :agentAccess "none"
            :people [{:uid "bob" :displayName "bob" :photo nil :role "owner" :fromGroups []}]}
           (select-keys made [:name :color :role :agentAccess :people])))
    (is (re-matches #"/g/[a-z0-9]{12}/" address))
    (testing "its maker reads it at its address, and not at that of the first graph"
      (is (= 200 (status "GET" (str address "api/v1/pages/Secret") bob)))
      (is (= 200 (status "GET" (str address "health-check") bob)) "the app asks this before it connects")
      (is (= 404 (status "GET" "/api/v1/pages/Secret" bob))))
    (testing "for an admin, for nobody, and with a token of its maker, it is as if there were none"
      (let [token {"Authorization" (str "Bearer " (:token/value (api-tokens/make! *store* "bob" {:access :write})))}
            never "/g/aaaaaaaaaaaa/"]
        (is (= 200 (status "GET" "/api/v1/pages" nil nil token)) "the token is good")
        (doseq [[who cookie headers] [["admin" alice nil] ["nobody" nil nil] ["token" nil token] ["token beside a session" bob token]]
                [method path sent]   graph-paths]
          (let [answer (request method (str address path) cookie sent headers)]
            (is (= 404 (.statusCode answer)) (str who " " method " " path))
            (is (= (.body answer) (.body (request method (str never path) cookie sent headers)))
                (str who " cannot tell it from a graph that is not there"))))
        (is (= [] (filterv #{"Mine now"} (map :title (:data (body (request "GET" (str address "api/v1/pages") bob nil)))))))))
    (testing "an admin does not see it in the list, and cannot change it"
      (is (= ["Athens"] (map :name (:data (body (request "GET" "/api/v1/graphs" alice nil))))))
      (is (= ["Athens" "Diary"] (map :name (:data (body (request "GET" "/api/v1/graphs" bob nil))))))
      (is (= 404 (status "PATCH" (str "/api/v1/graphs/" uid) alice {:name "Found"}))))
    (testing "nobody hears in one graph what happens in another"
      (let [heard  (count (received-changes page))
            first' (join! "bob")]
        (new-page! first' "Elsewhere")
        (is (= heard (count (received-changes page))))
        (is (= [1] (map (comp count :event/args) (filter (comp #{:presence/all-online} :event/type) @(:received first'))))
            "nor who is in it")))))


(deftest leaving-a-graph-ends-what-an-open-connection-can-do
  (let [bob               (login "bob")
        {:keys [address uid]} (new-graph! bob "Shared")]
    (binding [*graph* address]
      (let [client (join! "bob")
            read   #(:event/status (read! client {} 1))]
        (is (nil? (read)))
        (jdbc/execute-one! (:datasource *store*) ["DELETE FROM graph_members WHERE graph_uid = ?" uid])
        (is (= :rejected (read)))
        (let [{:event/keys [id]} (new-page! client "Too late")]
          (is (some #(and (= id (:event/id %)) (= :rejected (:event/status %))) @(:received client))))
        (is (= 404 (status "GET" (str address "api/v1/pages") bob)))))))


(deftest signing-in-works-at-the-address-of-any-graph
  (doseq [address ["/g/aaaaaaaaaaaa/" (:address (new-graph! (login "bob") "Work"))]]
    (is (= 200 (status "GET" address nil)))
    (let [location #(-> (request "GET" % nil nil) .headers (.firstValue "location") (.orElse nil))]
      (is (= "/css/codemirror.css" (location (str address "css/codemirror.css"))) "the client is there once")
      (is (= address (location (subs address 0 (dec (count address))))) "its files are next to the page"))
    (is (= 401 (status "GET" (str address "api/v1/auth/session") nil)))
    (is (= 200 (status "GET" (str address "api/v1/auth/session") (login "alice"))))
    (is (= 200 (status "GET" (str address "api/v1/graphs") (login "alice"))) "the app can tell that this graph is closed")))


(deftest a-name-and-a-color-are-for-an-owner-to-change
  (let [alice (login "alice")
        bob   (login "bob")
        path  "/api/v1/graphs/first"]
    (is (= {:name "Home" :color "blue" :address "/"}
           (select-keys (body (request "PATCH" path alice {:name " Home "})) [:name :color :address])))
    (is (= 403 (status "PATCH" path bob {:name "Bob's"})))
    (is (= 400 (status "PATCH" path alice {:name "  "})))
    (is (= 400 (status "PATCH" path alice {:color "pink"})))
    (is (= 404 (status "GET" "/g/first/api/v1/pages" alice)) "the first graph has one address")))


(deftest sharing-a-graph
  (let [alice                 (login "alice")
        bob                   (login "bob")
        {:keys [address uid]} (new-graph! bob "Shared")
        people                (str "/api/v1/graphs/" uid "/people")
        directories           (fn [{:keys [received]}]
                                (into [] (comp (filter (comp #{:users/directory-updated} :event/type)) (map (comp count :users :event/args))) @received))]
    (binding [*graph* address]
      (let [owner (join! "bob")]
        (testing "whoever is added can open it at once, and the others are told"
          (is (= 409 (status "POST" people bob {:email "nobody@example.com"})))
          (is (= 404 (status "POST" people alice {:email "alice@example.com"})) "an admin does not add themselves")
          (let [answer (request "POST" people bob {:email "alice@example.com"})]
            (is (= 201 (.statusCode answer)))
            (is (= [["alice" "member"] ["bob" "owner"]] (map (juxt :uid :role) (:people (body answer))))))
          (is (eventually #(= [2] (directories owner))))
          (is (= 409 (status "POST" people bob {:email "alice@example.com"}))))
        (let [guest     (join! "alice")
              elsewhere (binding [*graph* "/"] (join! "alice"))]
          (testing "a member changes nobody, and an owner stays as long as there is no other"
            (is (= 403 (status "PATCH" (str people "/alice") alice {:role "owner"})))
            (is (= 403 (status "DELETE" (str people "/bob") alice)))
            (is (= 409 (status "DELETE" (str people "/bob") bob))))
          (testing "whoever is taken out hears nothing more, and stays in their other graphs"
            (is (= 204 (status "DELETE" (str people "/alice") bob)))
            (is (eventually #(deref (:closed? guest))))
            (is (not @(:closed? elsewhere)))
            (is (eventually #(= [2 1] (directories owner))))
            (is (= 404 (status "GET" (str address "api/v1/pages") alice))))
          (testing "whoever is taken out, or is not signed in, is told so when their client connects again"
            (doseq [session [alice nil]]
              (let [{:keys [received] :as client} (connect session nil)]
                (say! client (common-events/build-presence-hello-event {:username "alice" :color "#fff"} nil))
                (is (eventually #(= [:not-authenticated] (keep (comp :auth-error :reject/data) @received))))))))))))


(deftest the-groups-of-a-directory
  (let [alice  (login "alice")
        writer {"Authorization" (str "Bearer " (:token/value (api-tokens/make! *store* "alice" {:access :write})))}
        path   "/api/v1/admin/groups"
        names  #(map :name (:data (body (request "GET" (str path %) alice nil))))
        handler (provisioning/handler *store* "the-token" {:moved! (fn [& _])})]
    (is (= [] (names "")) "there are none without a directory")
    (is (false? (:directoryEnabled (body (request "GET" "/api/v1/auth/session" alice nil)))))
    (provider-groups/configure! *store* {:source :directory})
    (doseq [group ["Staff" "Board"]]
      (scim/ask handler :post "/Groups" {:schemas [scim/group] :displayName group}))
    (testing "are listed by name for an admin in a browser"
      (is (= ["Board" "Staff"] (names "")))
      (let [{:keys [data meta]} (body (request "GET" (str path "?limit=1") alice nil))]
        (is (= [{:name "Board"}] data))
        (is (= ["Staff"] (names (str "?limit=1&cursor=" (:nextCursor meta)))))))
    (testing "and for nobody else"
      (is (= 403 (status "GET" path (login "bob") nil)))
      (is (= 403 (status "GET" path nil nil writer)))
      (is (= 401 (status "GET" path nil nil))))))


(deftest photos-of-people
  (let [bob               (login "bob")
        {:keys [address]} (new-graph! bob "Alone")
        photo-of          #(status "GET" (str % "api/v1/users/bob/photos/p1") %2)
        told              (fn [{:keys [received]}]
                            (into [] (comp (filter (comp #{:users/directory-updated} :event/type))
                                           (map #(set (keep :user/photo (:users (:event/args %))))))
                                  @received))
        here              (join! "alice")
        there             (binding [*graph* address] (join! "bob"))]
    (accounts/put-photo! *store* "alice" {:id "p0" :jpeg (byte-array 1)})
    (accounts/put-photo! *store* "bob" {:id "p1" :jpeg (byte-array 1)})
    (testing "are told of once in each graph that one of them is in"
      (directory/show-photos! *store* ["alice" "bob" "nobody"])
      (is (eventually #(= [[#{"p0" "p1"}] [#{"p1"}]] [(told here) (told there)]))))
    (testing "are handed out only in a graph that the person is in, to who is in it"
      (is (= [200 200 200] [(photo-of "/" (login "alice")) (photo-of "/" bob) (photo-of address bob)]))
      (is (= 404 (photo-of address (login "alice"))))
      (is (= 404 (status "GET" (str address "api/v1/users/alice/photos/p0") bob))))))


(deftest a-group-in-a-graph
  (let [alice                 (login "alice")
        bob                   (login "bob")
        {:keys [address uid]} (new-graph! bob "Campaign")
        path                  (str "/api/v1/graphs/" uid "/groups")
        writer                {"Authorization" (str "Bearer " (:token/value (api-tokens/make! *store* "bob" {:access :write})))}
        told                  (fn [{:keys [received]}]
                                (into [] (comp (filter (comp #{:users/directory-updated} :event/type)) (map (comp count :users :event/args))) @received))
        reads                 #(status "GET" (str address "api/v1/pages") alice)]
    (directory/remember-groups! *store* "bob" ["dnd" "family"])
    (directory/remember-groups! *store* "alice" ["dnd"])
    (testing "someone sees the names of their own groups"
      (is (= [{:name "dnd"} {:name "family"}] (:data (body (request "GET" "/api/v1/groups" bob nil)))))
      (is (= [{:name "dnd"}] (:data (body (request "GET" "/api/v1/groups?limit=1" bob nil)))))
      (is (= 403 (status "GET" "/api/v1/groups" nil nil writer))))
    (binding [*graph* address]
      (let [owner (join! "bob")]
        (testing "is let in by an owner in a browser"
          (is (= 403 (status "POST" path nil {:name "dnd"} writer)))
          (is (= 404 (status "POST" path alice {:name "dnd"})))
          (is (= 403 (status "POST" path bob {:name "others"})))
          (is (= 400 (status "POST" path bob {:name ""})))
          (is (= 404 (reads))))
        (let [answer (request "POST" path bob {:name "dnd"})
              made   (body answer)
              group  (:uid (first (:groups made)))]
          (testing "opens the graph for everyone in it at once, and the others are told"
            (is (= 201 (.statusCode answer)))
            (is (= [["dnd" 2]] (map (juxt :name :people) (:groups made))))
            (is (= [["alice" "member" ["dnd"]] ["bob" "owner" ["dnd"]]] (map (juxt :uid :role :fromGroups) (:people made))))
            (is (= 200 (reads)))
            (is (eventually #(= [2] (told owner)))))
          (testing "keeps its people in, whatever the owner does to one"
            (is (= 409 (status "DELETE" (str "/api/v1/graphs/" uid "/people/alice") bob))))
          (testing "closes the graph for who leaves it, at their next sign-in"
            (let [guest     (join! "alice")
                  elsewhere (binding [*graph* "/"] (join! "alice"))]
              (directory/remember-groups! *store* "alice" ["dnd" "work"])
              (is (= [2] (told owner)) "nothing changed for this graph")
              (is (not @(:closed? guest)))
              (directory/remember-groups! *store* "alice" ["work"])
              (is (eventually #(deref (:closed? guest))))
              (is (not @(:closed? elsewhere)))
              (is (= 404 (reads)))
              (is (eventually #(= [2 1] (told owner))))
              (directory/remember-groups! *store* "alice" ["dnd"])
              (is (eventually #(= [2 1 2] (told owner))))))
          (testing "closes it when nobody signed in for too long, without anyone doing anything"
            (let [guest (join! "alice")]
              (clients/disconnect-ended!)
              (is (not @(:closed? guest)))
              (helpers/pass-days! *store* 8)
              (is (= :rejected (:event/status (read! guest {} 1))) "it can do nothing meanwhile")
              (clients/disconnect-ended!)
              (is (eventually #(deref (:closed? guest))))
              (is (not @(:closed? owner)))
              (run! #(directory/remember-groups! *store* % ["dnd"]) ["alice" "bob"])))
          (testing "is taken out by an owner, and who was there through it is out at once"
            (let [guest (join! "alice")]
              (is (= 403 (status "DELETE" (str path "/" group) alice)))
              (is (= 409 (status "DELETE" (str path "/other") bob)))
              (is (= [] (:groups (body (request "DELETE" (str path "/" group) bob nil)))))
              (is (eventually #(deref (:closed? guest))))
              (is (not @(:closed? owner)))
              (is (= 404 (reads))))))))))


(deftest agents-in-a-graph
  (let [bob                   (login "bob")
        {:keys [address uid]} (new-graph! bob "Work")
        token                 (fn [access] {"Authorization" (str "Bearer " (:token/value (api-tokens/make! *store* "bob" {:access access})))})
        reader                (token :read)
        writer                (token :write)
        allow!                (fn [access] (is (= 200 (status "PUT" (str "/api/v1/graphs/" uid "/agents") bob {:access access}))))
        read'                 (fn [token] (status "GET" (str address "api/v1/pages") nil nil token))
        write'                (fn [token] (status "POST" (str address "api/v1/ops") nil {:ops [{:type "page/new" :title (str (random-uuid))}]} token))
        listed                (fn [token] (map :name (:data (body (request "GET" "/api/v1/graphs" nil nil token)))))]
    (testing "a new graph is not there for them"
      (is (= [404 404] (map read' [reader writer])))
      (is (= ["Athens"] (listed writer))))
    (testing "they can read when their person says so, and not write"
      (allow! "read")
      (is (= [200 200] (map read' [reader writer])))
      (is (= [403 403] (map write' [reader writer])))
      (is (= ["Athens" "Work"] (listed reader))))
    (testing "a token that can only read does not write, whatever its person says"
      (allow! "write")
      (is (= [200 200] (map read' [reader writer])))
      (is (= [403 200] (map write' [reader writer]))))
    (testing "what one person says is not about the agents of another"
      (is (= 201 (status "POST" (str "/api/v1/graphs/" uid "/people") bob {:email "alice@example.com"})))
      (let [hers {"Authorization" (str "Bearer " (:token/value (api-tokens/make! *store* "alice" {:access :write})))}]
        (is (= 404 (read' hers)))
        (is (= ["Athens"] (listed hers)))))
    (testing "no agent can allow itself more"
      (is (= 403 (status "PUT" (str "/api/v1/graphs/" uid "/agents") nil {:access "write"} writer))))
    (testing "they can be kept out again, also of the first graph"
      (allow! "none")
      (is (= 404 (read' writer)))
      (is (= 200 (status "PUT" "/api/v1/graphs/first/agents" bob {:access "none"})))
      (is (= 404 (status "GET" "/api/v1/pages" nil nil writer)))
      (is (= [] (listed writer)))
      (is (= 200 (status "GET" "/api/v1/pages" bob)) "their person is still in"))))


(deftest the-graphs-of-a-server
  (let [alice                 (login "alice")
        bob                   (login "bob")
        {:keys [address uid]} (new-graph! bob "Diary")
        all                   #(:data (body (request "GET" "/api/v1/admin/graphs" alice nil)))]
    (testing "an admin sees who owns each and how large it is, also before anyone opened it"
      (is (= {:uid uid :name "Diary" :color "green" :owners [{:uid "bob" :displayName "bob" :photo nil}] :blocks 0} (second (all))))
      (binding [*graph* address]
        (let [before (or (:blocks (second (all))) 0)
              _      (join! "bob")
              opened (:blocks (second (all)))]
          (is (< before opened) "the welcome page")
          (is (= 200 (status "POST" (str address "api/v1/ops") bob
                             {:ops [{:type "page/new" :title "P"}
                                    {:type "block/new" :uid "b1" :position {:title "P" :relation "first"}}]})))
          (is (= (inc opened) (:blocks (second (all)))))))
      (testing "and Fluree says the same as the graph in memory"
        (is (= 200 (status "POST" "/api/v1/ops" alice
                           {:ops [{:type "page/new" :title "P"}
                                  {:type "block/new" :uid "b1" :position {:title "P" :relation "first"}}
                                  {:type "block/new" :uid "b2" :position {:title "P" :relation "first"}}
                                  {:type "block/remove" :uid "b1"}]})))
        (is (= 1 (graphs/count-blocks @*conn*) (op-log/count-of (:connection *op-log*) :block/string)))))
    (testing "and still cannot open it"
      (is (= 404 (status "GET" (str address "api/v1/pages") alice))))
    (testing "nobody else sees them"
      (is (= 403 (status "GET" "/api/v1/admin/graphs" bob))))
    (testing "an owner is named only for a graph that lost its own"
      (is (= 409 (status "PUT" (str "/api/v1/admin/graphs/" uid "/owner") alice {:user "alice"}))))))


(deftest deleting-a-graph
  (let [alice                 (login "alice")
        bob                   (login "bob")
        {:keys [address uid]} (new-graph! bob "Work")
        path                  (str "/api/v1/graphs/" uid)
        other                 (new-graph! bob "Other")
        titles                (fn [address] (map :title (:data (body (request "GET" (str address "api/v1/pages") bob nil)))))
        write!                (fn [address title] (status "POST" (str address "api/v1/ops") bob {:ops [{:type "page/new" :title title}]}))
        writer                {"Authorization" (str "Bearer " (:token/value (api-tokens/make! *store* "bob" {:access :write})))}]
    (is (= 201 (status "POST" (str path "/people") bob {:email "alice@example.com"})))
    (is (= 200 (status "PUT" (str path "/agents") bob {:access "write"})))
    (is (= [200 200] (map write! [address (:address other)] ["Plans" "Kept"])))
    (binding [*graph* address]
      (let [guest     (join! "alice")
            elsewhere (binding [*graph* "/"] (join! "alice"))]
        (testing "is for an owner of it, and for no agent"
          (is (= 403 (status "DELETE" path alice)))
          (is (= 403 (status "DELETE" path nil nil writer)))
          (is (= 401 (status "DELETE" path nil)))
          (is (= 409 (status "DELETE" "/api/v1/graphs/first" alice))))
        (testing "takes it from everyone at once, also where it is open"
          (is (= 204 (status "DELETE" path bob)))
          (is (eventually #(deref (:closed? guest))))
          (is (not @(:closed? elsewhere)))
          (is (= [404 404] (map #(status "GET" (str address "api/v1/pages") %) [alice bob])))
          (is (= 404 (status "GET" (str address "api/v1/pages") nil nil writer)))
          (is (= 404 (status "DELETE" path bob)))
          (is (= [] (graph-access/to-erase *store*))))
        (testing "leaves the other graphs"
          (is (some #{"Kept"} (titles (:address other))))
          (is (= 200 (write! (:address other) "More"))))))))
