(ns athens.self-hosted.components.datascript-test
  (:require
    [athens.common-db                              :as common-db]
    [athens.common-events                          :as common-events]
    [athens.common-events.graph.atomic             :as atomic-graph-ops]
    [athens.common-events.resolver.atomic          :as atomic]
    [athens.self-hosted.components.datascript      :as datascript]
    [athens.self-hosted.components.op-log          :as op-log-component]
    [athens.self-hosted.fluree                     :as fluree]
    [athens.self-hosted.history                    :as history]
    [athens.self-hosted.op-log                     :as op-log]
    [athens.self-hosted.op-log-test-helpers        :as op-log-helpers]
    [athens.self-hosted.web.persistence            :as persistence]
    [clojure.test                                  :refer [deftest is testing]]
    [com.stuartsierra.component                    :as component]
    [datascript.core                               :as d])
  (:import
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


(defn- new-page
  [title]
  (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op title)))


(defn- log-of
  [& events]
  (let [op-log (op-log-helpers/new-op-log)]
    (history/load! (:connection op-log) (map (juxt :event/id identity) events))
    op-log))


(defn- snapshot-path
  []
  (str (Files/createTempDirectory "athens-snapshot" (make-array FileAttribute 0)) "/persist/"))


(defn- db-with-pages
  [& titles]
  (let [conn (common-db/create-conn)]
    (run! #(atomic/resolve-transact! conn (new-page %)) titles)
    @conn))


(defn- start
  "Starts the component and returns its db."
  [op-log path]
  (-> (datascript/map->Datascript {:config {:config {:datascript {:persist-base-path path}}}
                                   :op-log op-log})
      component/start :conn deref))


(defn- titles
  [db]
  (set (d/q '[:find [?t ...] :where [_ :node/title ?t]] db)))


(deftest graph-is-rebuilt-from-the-log
  (is (= #{"A" "B"} (titles (start (log-of (new-page "A") (new-page "B")) nil)))))


(deftest snapshot-is-continued-from-its-own-event
  (let [[a b]  [(new-page "A") (new-page "B")]
        path   (snapshot-path)]
    ;; Only the snapshot has this page, which shows that it was used.
    (persistence/save! path (db-with-pages "A" "Only in the snapshot") (:event/id a))
    (is (= #{"A" "Only in the snapshot" "B"} (titles (start (log-of a b) path))))))


(deftest snapshot-of-another-log-is-discarded
  (let [path (snapshot-path)]
    (persistence/save! path (db-with-pages "Of another graph") (random-uuid))
    (is (= #{"A"} (titles (start (log-of (new-page "A")) path))))
    (is (nil? (persistence/load path)))))


(deftest snapshot-with-identity-data-is-never-loaded
  (let [a    (new-page "A")
        path (snapshot-path)]
    (persistence/save! path
                       (d/db-with (db-with-pages "A") [{:user/uid "u1" :user/password-hash "argon2-hash"}])
                       (:event/id a))
    (let [db (start (log-of a) path)]
      (is (= #{"A"} (titles db)))
      (is (empty? (filter (comp #{"user"} namespace :a) (d/datoms db :eavt)))))
    (is (nil? (persistence/load path)))))


(deftest starting-changes-nothing-that-the-ledger-does-not-have
  (testing "such as a link to a block that was made after the link"
    (let [event  common-events/build-atomic-event
          op-log (log-of (new-page "P")
                         (event (atomic-graph-ops/make-block-new-op "b1" {:page/title "P" :relation :first}))
                         (event (atomic-graph-ops/make-block-save-op "b1" "((zzz)) and [[Later]]"))
                         (event (atomic-graph-ops/make-block-new-op "zzz" {:page/title "P" :relation :last}))
                         (new-page "Later"))]
      (is (= {:only-in-graph 0 :only-in-ledger 0}
             (history/differences (:connection op-log) (start op-log nil)))))))


(deftest a-first-start-that-was-cut-off-is-done-again
  (let [config    {:fluree (op-log-helpers/new-ledger)}
        start-log #(component/start (assoc (op-log-component/new-op-log) :config {:config config}))
        update!   fluree/update!]
    (doseq [n [1 2 3]]
      (let [calls (atom 0)]
        (with-redefs [fluree/update! (fn [connection sparql]
                                       (when (= n (swap! calls inc))
                                         (throw (java.net.ConnectException.)))
                                       (update! connection sparql))]
          (is (thrown? Exception (start-log)) (str "stopped before write " n)))))
    (is (contains? (titles (start (start-log) nil)) "Welcome"))))


(deftest event-that-cannot-be-applied-does-not-stop-the-start
  (let [bad (common-events/build-atomic-event (atomic-graph-ops/make-block-save-op "missing" "text"))]
    (is (= #{"A" "B"} (titles (start (log-of (new-page "A") bad (new-page "B")) nil))))))


(deftest a-logged-event-keeps-what-it-did-when-it-was-accepted
  (testing "a day made again after it was renamed, and what was written on it"
    (let [day   "March 13, 2021"
          event common-events/build-atomic-event
          db    (start (log-of (new-page day)
                               (event (atomic-graph-ops/make-page-rename-op day "Renamed day"))
                               (new-page day)
                               (event (atomic-graph-ops/make-block-new-op "note" {:page/title day :relation :first}))
                               (event (atomic-graph-ops/make-block-save-op "note" "my notes")))
                       nil)]
      (is (= #{day} (titles db)))
      (is (= "my notes" (common-db/get-block-string db "note"))))))


(deftest long-replay-is-saved-as-a-snapshot
  (let [path   (snapshot-path)
        events (mapv #(new-page (str "Page " %)) (range (inc persistence/frequency)))]
    (start (apply log-of events) path)
    (is (= (:event/id (peek events)) (second (persistence/load path))))))


(deftest new-graph-starts-with-the-welcome-page
  (let [start-log (fn [config]
                    (component/start (assoc (op-log-component/new-op-log) :config {:config config})))
        config    {:fluree (op-log-helpers/new-ledger)}
        op-log    (start-log config)
        events    (op-log-helpers/events op-log)]
    (is (contains? (titles (start op-log nil)) "Welcome"))
    (component/stop op-log)
    (is (= events (op-log-helpers/events (start-log config))) "only once")
    (testing "in memory every start has a graph of its own"
      (let [id #(op-log/id (:connection (start-log (assoc config :in-memory? true))))]
        (is (= 3 (count (distinct [(op-log/id (:connection op-log)) (id) (id)]))))))))
