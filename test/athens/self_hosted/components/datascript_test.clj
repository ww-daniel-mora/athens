(ns athens.self-hosted.components.datascript-test
  (:require
    [athens.common-db                              :as common-db]
    [athens.common-events                          :as common-events]
    [athens.common-events.graph.atomic             :as atomic-graph-ops]
    [athens.common-events.resolver.atomic          :as atomic]
    [athens.self-hosted.components.datascript      :as datascript]
    [athens.self-hosted.components.metrics         :as metrics]
    [athens.self-hosted.components.op-log          :as op-log-component]
    [athens.self-hosted.fluree                     :as fluree]
    [athens.self-hosted.op-log                     :as op-log]
    [athens.self-hosted.op-log-test-helpers        :as op-log-helpers]
    [athens.self-hosted.replay                     :as replay]
    [athens.self-hosted.secure-store               :as secure-store]
    [athens.self-hosted.web.persistence            :as persistence]
    [clojure.java.io                               :as io]
    [clojure.test                                  :refer [deftest is testing]]
    [com.stuartsierra.component                    :as component]
    [datascript.core                               :as d]
    [iapetos.core                                  :as prometheus])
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
    (replay/load! (:connection op-log) (map (juxt :event/id identity) events))
    op-log))


(defn- log-id
  [op-log]
  (op-log/id (:connection op-log)))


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
  ([op-log path]
   (start op-log path nil))
  ([op-log path encryption-key]
   (-> (datascript/map->Datascript {:config {:config {:datascript {:persist-base-path path}
                                                      :encryption {:key encryption-key}}}
                                    :op-log op-log})
       component/start :conn deref)))


(defn- titles
  [db]
  (set (d/q '[:find [?t ...] :where [_ :node/title ?t]] db)))


(deftest graph-is-rebuilt-from-the-log
  (is (= #{"A" "B"} (titles (start (log-of (new-page "A") (new-page "B")) nil)))))


(deftest size-metric-is-the-size-of-the-graph
  (let [system  (component/start (metrics/new-metrics))
        metric  #(prometheus/value (:registry system) :athens/datascript-conn-datoms)
        started (datascript/map->Datascript {:config {} :op-log (log-of (new-page "A"))})
        conn    (:conn (component/start started))]
    (try
      (is (pos? (count (:eavt @conn))))
      (is (== (count (:eavt @conn)) (metric)) "after a start")
      (atomic/resolve-transact! conn (new-page "B"))
      (is (== (count (:eavt @conn)) (metric)) "after an edit")
      (finally
        (component/stop system)))))


(deftest snapshot-is-continued-from-its-own-event
  (let [[a b] [(new-page "A") (new-page "B")]
        log   (log-of a b)
        path  (snapshot-path)]
    ;; Only the snapshot has this page, which shows that it was used.
    (persistence/save! {:folder path} (log-id log) (db-with-pages "A" "Only in the snapshot") (:event/id a))
    (is (= #{"A" "Only in the snapshot" "B"} (titles (start log path))))))


(deftest a-snapshot-that-is-not-of-this-log-is-deleted
  (let [a    (new-page "A")
        log  (log-of a)
        path (snapshot-path)
        db   (db-with-pages "Of another graph")]
    (doseq [[what save!] {"of a log with the same events, which an import makes"
                          #(persistence/save! {:folder path} (random-uuid) db (:event/id a))

                          "after an event that a restored log does not have"
                          #(persistence/save! {:folder path} (log-id log) db (random-uuid))

                          "of an older version, which can hold accounts"
                          #(doto (io/file path (str (:event/id a) ".json"))
                             io/make-parents
                             (spit "{}"))}]
      (testing what
        (save!)
        (is (= #{"A"} (titles (start log path))))
        (is (empty? (.list (io/file path))))))))


(deftest a-snapshot-that-cannot-be-read-is-deleted
  (doseq [text ["" "{\"count\":"]]
    (let [event (new-page "A")
          log   (log-of event)
          path  (snapshot-path)
          file  (io/file path (str (log-id log) "." (:event/id event) ".json"))]
      (io/make-parents file)
      (spit file text)
      (is (= #{"A"} (titles (start log path))) (pr-str text))
      (is (not (.exists file))))))


(deftest starting-changes-nothing-that-the-ledger-does-not-have
  (testing "such as a link to a block that was made after the link"
    (let [event  common-events/build-atomic-event
          op-log (log-of (new-page "P")
                         (event (atomic-graph-ops/make-block-new-op "b1" {:page/title "P" :relation :first}))
                         (event (atomic-graph-ops/make-block-save-op "b1" "((zzz)) and [[Later]]"))
                         (event (atomic-graph-ops/make-block-new-op "zzz" {:page/title "P" :relation :last}))
                         (new-page "Later"))]
      (is (= {:only-in-graph 0 :only-in-ledger 0}
             (replay/differences (:connection op-log) (start op-log nil)))))))


(deftest a-first-start-that-was-cut-off-is-done-again
  (let [config    {:fluree (op-log-helpers/new-ledger)}
        start-log #(component/start (assoc (op-log-component/new-op-log secure-store/first-graph) :config {:config config}))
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
        events (mapv #(new-page (str "Page " %)) (range (inc persistence/frequency)))
        log    (apply log-of events)]
    (start log path)
    (is (= (:event/id (peek events)) (second (persistence/load {:folder path} (log-id log)))))))


(deftest an-encrypted-snapshot
  (let [a       (new-page "A")
        log     (log-of a)
        path    (snapshot-path)
        key-1   "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        key-2   "HwECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        save!   (fn [encryption-key]
                  (persistence/save! (persistence/store {:datascript {:persist-base-path path} :encryption {:key encryption-key}})
                                     (log-id log) (db-with-pages "A" "Only in the snapshot") (:event/id a)))
        texts   #(mapv slurp (filter (fn [file] (.isFile ^java.io.File file)) (file-seq (io/file path))))]
    (testing "is used, and has no text to read"
      (save! key-1)
      (is (not-any? #(re-find #"Only in" %) (texts)))
      (is (= #{"A" "Only in the snapshot"} (titles (start log path key-1)))))
    (testing "is made again when the encryption was changed, and leaves nothing behind"
      (doseq [[before now] [[nil key-1] [key-1 key-2] [key-1 nil]]]
        (save! before)
        (spit (io/file path "partial") "Only in the snapshot")
        (is (= #{"A"} (titles (start log path now))))
        (is (empty? (texts)))))
    (testing "is the only kind that stays, also of the other graphs"
      (let [other (io/file path "graph-1" "snapshot.json")]
        (io/make-parents other)
        (spit other "Only in the snapshot")
        (start log path key-1)
        (is (empty? (texts)))))))


(deftest new-graph-starts-with-the-welcome-page
  (let [start-log (fn [config]
                    (component/start (assoc (op-log-component/new-op-log secure-store/first-graph) :config {:config config})))
        config    {:fluree (op-log-helpers/new-ledger)}
        op-log    (start-log config)
        events    (op-log-helpers/events op-log)]
    (is (contains? (titles (start op-log nil)) "Welcome"))
    (component/stop op-log)
    (is (= events (op-log-helpers/events (start-log config))) "only once")
    (testing "in memory every start has a graph of its own"
      (let [id #(op-log/id (:connection (start-log (assoc config :in-memory? true))))]
        (is (= 3 (count (distinct [(op-log/id (:connection op-log)) (id) (id)]))))))))
