(ns athens.self-hosted.web.live-connection-test
  "Who may hold a WebSocket and what arrives on it, over real sockets."
  (:require
    [athens.common-db                             :as common-db]
    [athens.common-events                         :as common-events]
    [athens.common-events.graph.atomic            :as atomic-graph-ops]
    [athens.common-events.graph.composite         :as composite-ops]
    [athens.self-hosted.clients                   :as clients]
    [athens.self-hosted.components.web            :as web]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.data.json                            :as json]
    [clojure.test                                 :refer [deftest is testing use-fixtures]]
    [com.stuartsierra.component                   :as component]
    [datascript.core                              :as d]
    [iapetos.collector.ring                       :as iapetos.ring]
    [iapetos.core                                 :as prometheus])
  (:import
    (java.net
      URI)
    (java.net.http
      HttpClient
      HttpRequest
      HttpRequest$BodyPublishers
      HttpResponse$BodyHandlers
      WebSocket
      WebSocket$Listener)))


(def ^:private port 18395)
(def ^:private password "test-only-password")
(def ^:private http-client (HttpClient/newHttpClient))
(def ^:dynamic *conn* nil)


(use-fixtures :each
  (fn [test-fn]
    (reset! clients/clients {})
    (helpers/with-store
      (fn [store]
        (doseq [[uid role] [["alice" :admin] ["bob" :member]]]
          (helpers/insert-account! store {:uid uid :email (str uid "@example.com")
                                          :display-name uid :role role}))
        (let [conn   (common-db/create-conn)
              server (component/start
                       (web/map->WebServer
                         {:config       {:config {:in-memory? true :http {:port port}}}
                          :datascript   {:conn conn}
                          :metrics      {:registry (iapetos.ring/initialize (prometheus/collector-registry))}
                          :oidc         {}
                          :secure-store store}))]
          (try
            (binding [*conn* conn] (test-fn))
            (finally (component/stop server)
                     (reset! clients/clients {}))))))))


(defn- request
  [method path cookie body]
  (let [builder (-> (HttpRequest/newBuilder (URI. (str "http://localhost:" port path)))
                    (.header "Content-Type" "application/json")
                    (.header "X-Requested-With" "test")
                    (.method method (if body
                                      (HttpRequest$BodyPublishers/ofString (json/write-str body))
                                      (HttpRequest$BodyPublishers/noBody))))]
    (when cookie (.header builder "Cookie" cookie))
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
                   (onText [_ socket data last?]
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
    {:socket   (.join (.buildAsync builder (URI. (str "ws://localhost:" port "/ws")) listener))
     :received received
     :closed?  closed?}))


(defn- say!
  [{:keys [^WebSocket socket]} event]
  (.join (.sendText socket (common-events/serialize event) true)))


(defn- join!
  "Connects as `uid` and says hello."
  [uid]
  (let [client (connect (login uid) (str "http://localhost:" port))]
    (say! client (common-events/build-presence-hello-event {:username uid :color "#fff"}))
    (assert (eventually #(some (comp #{:datascript/db-dump} :event/type) @(:received client))))
    client))


(defn- edits
  [{:keys [received]}]
  (filterv (comp #{:op/atomic} :event/type) @received))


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
    (is (= 200 (.statusCode (request "DELETE" "/api/v1/users/bob" (login "alice") nil))))
    (is (eventually #(deref (:closed? bob))))
    (is (not @(:closed? alice)))))


(deftest others-receive-the-event-as-the-server-recorded-it
  (let [alice (join! "alice")
        bob   (join! "bob")]
    (say! bob (assoc (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "Forged"))
                     :event/user-uid "alice"))
    (is (eventually #(seq (edits alice))))
    (is (= ["bob"] (map :event/user-uid (edits alice))))))


(deftest everyone-receives-edits-in-the-order-of-the-log
  (let [people (mapv join! ["alice" "bob" "alice" "bob"])
        n      25]
    (run! deref (doall (map-indexed (fn [i person]
                                      (future
                                        (dotimes [k n]
                                          (say! person (common-events/build-atomic-event
                                                         (atomic-graph-ops/make-page-new-op (str "page " i " " k)))))))
                                    people)))
    (is (eventually (fn [] (every? #(= (* n (count people)) (count (edits %))) people))))
    (let [titles (fn [person] (mapv (comp :page/title :op/args :event/op) (edits person)))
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
