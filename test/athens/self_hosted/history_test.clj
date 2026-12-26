(ns athens.self-hosted.history-test
  (:require
    [athens.athens-datoms                   :as datoms]
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic-graph-ops]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.self-hosted.history             :as history]
    [athens.self-hosted.op-log              :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.save-load           :as save-load]
    [athens.self-hosted.web.datascript      :as web.datascript]
    [clojure.test                           :refer [deftest is testing]]
    [datascript.core                        :as d])
  (:import
    (java.io
      File)))


(def ^:private same {:only-in-graph 0 :only-in-ledger 0})


(defn- op->pair
  [op]
  (let [event (common-events/build-atomic-event op)]
    [(:event/id event) event]))


(defn- random-op
  "An edit of a small outline, so that edits often meet. Some do not apply."
  [^java.util.Random random db]
  (let [pick  #(nth % (.nextInt random (count %)))
        uids  (into ["none"] (d/q '[:find [?u ...] :where [?b :block/uid ?u] [?b :block/string]] db))
        pages (into ["Page"] (d/q '[:find [?t ...] :where [_ :node/title ?t]] db))
        place (fn []
                (if (.nextBoolean random)
                  {:page/title (pick pages) :relation (pick [:first :last])}
                  {:block/uid (pick uids) :relation (pick [:first :last :before :after {:page/title "key"}])}))]
    (case (.nextInt random 8)
      (0 1) (atomic-graph-ops/make-block-new-op (str (random-uuid)) (place))
      (2 3) (graph-ops/build-block-save-op db (pick uids) (pick ["plain" "[[Page]] and [[Other]]" "#tag ((none))" "\"q\" \\ \n \ud83c\udfb2" ""]))
      4     (atomic-graph-ops/make-block-move-op (pick uids) (place))
      5     (atomic-graph-ops/make-block-remove-op (pick uids))
      6     (atomic-graph-ops/make-block-open-op (pick uids) (.nextBoolean random))
      7     (atomic-graph-ops/make-page-rename-op (pick pages) (pick ["Page" "Other" "Third"])))))


(deftest the-ledger-holds-the-graph-that-the-events-make
  (testing "after the starting pages"
    (let [log (:connection (op-log-helpers/new-op-log))
          db  (history/load! log datoms/welcome-events)]
      (is (= same (history/differences log db)))
      (is (< 100 (count (d/datoms db :eavt))))))
  (testing "after any edits"
    (let [seed   (System/nanoTime)
          random (java.util.Random. seed)
          op-log (op-log-helpers/new-op-log)
          conn   (common-db/create-conn)
          exec!  #(:event/status (web.datascript/exec! {:conn conn} op-log {} (common-events/build-atomic-event %)))]
      (exec! (atomic-graph-ops/make-page-new-op "Page"))
      (let [answers (frequencies (repeatedly 400 #(exec! (random-op random @conn))))]
        (is (< 150 (:accepted answers)) (str "seed " seed answers)))
      (is (= same (history/differences (:connection op-log) @conn)) (str "seed " seed)))))


(deftest a-difference-is-found
  (let [log (:connection (op-log-helpers/new-op-log))
        db  (history/load! log datoms/welcome-events)
        uid (common-db/get-page-uid db "Welcome")]
    (is (= {:only-in-graph 1 :only-in-ledger 1}
           (history/differences log (d/db-with db [[:db/add [:block/uid uid] :node/title "Else"]]))))))


(deftest a-saved-file-loads-into-another-ledger
  (let [file   (doto (File/createTempFile "athens-test" ".edn") .deleteOnExit)
        source (op-log-helpers/new-ledger)
        target (op-log-helpers/new-ledger)
        ;; The last one does not apply. It is history all the same.
        pairs  (conj datoms/welcome-events (op->pair (atomic-graph-ops/make-block-save-op "missing" "text")))
        log    (op-log/open! source)]
    (history/load! log pairs)
    (is (= (count pairs) (save-load/save! source file) (save-load/load! target file)))
    (is (= pairs (into [] (map (juxt :id :event)) (op-log/entries (op-log/open! target) 0))))
    (is (thrown? Exception (save-load/load! target file)) "a log with events is not touched")
    (testing "files from older versions have string ids"
      (spit file (pr-str (mapv #(update % 0 str) pairs)))
      (is (= (count pairs) (save-load/load! (op-log-helpers/new-ledger) file))))))
