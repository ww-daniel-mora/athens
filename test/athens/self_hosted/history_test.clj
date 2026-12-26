(ns athens.self-hosted.history-test
  (:require
    [athens.athens-datoms                   :refer [welcome-event]]
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic-graph-ops]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.self-hosted.fluree              :as fluree]
    [athens.self-hosted.history             :as history]
    [athens.self-hosted.op-log              :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.save-load           :as save-load]
    [athens.self-hosted.web.datascript      :as web.datascript]
    [clojure.string                         :as string]
    [clojure.test                           :refer [deftest is testing]]
    [datascript.core                        :as d])
  (:import
    (java.io
      File)
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


(def ^:private welcome [[(:event/id welcome-event) welcome-event]])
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
    (case (.nextInt random 11)
      (0 1) (atomic-graph-ops/make-block-new-op (str (random-uuid)) (place))
      (2 3) (graph-ops/build-block-save-op db (pick uids) (pick ["plain" "[[Page]] and [[Other]]" "#tag ((none))" "\"q\" \\ \n \ud83c\udfb2" "don\\u0027t \\u0022" ""]))
      4     (atomic-graph-ops/make-block-move-op (pick uids) (place))
      5     (atomic-graph-ops/make-block-remove-op (pick uids))
      6     (atomic-graph-ops/make-block-open-op (pick uids) (.nextBoolean random))
      7     (atomic-graph-ops/make-page-rename-op (pick pages) (pick ["Page" "Other" "Third"]))
      8     (atomic-graph-ops/make-shortcut-new-op (pick pages))
      9     (atomic-graph-ops/make-shortcut-move-op (pick ["Page" "Gone"]) {:page/title (pick pages) :relation (pick [:before :after])})
      10    (atomic-graph-ops/make-shortcut-remove-op (pick pages)))))


(deftest the-ledger-holds-the-graph-that-the-events-make
  (testing "after the starting pages"
    (let [log (:connection (op-log-helpers/new-op-log))
          db  (history/load! log welcome)]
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
        db  (history/load! log welcome)
        uid (common-db/get-page-uid db "Welcome")]
    (is (= {:only-in-graph 1 :only-in-ledger 1}
           (history/differences log (d/db-with db [[:db/add [:block/uid uid] :node/title "Else"]]))))))


(deftest a-saved-file-loads-into-another-ledger
  (let [file   (doto (File/createTempFile "athens-test" ".edn") .deleteOnExit)
        source (op-log-helpers/new-ledger)
        target (op-log-helpers/new-ledger)
        ;; The last one does not apply. It is history all the same.
        pairs  (conj welcome (op->pair (atomic-graph-ops/make-block-save-op "missing" "text")))
        _      (op-log/create! source #(history/load! % pairs))]
    (is (= (count pairs) (save-load/save! source file) (save-load/load! target file)))
    (is (= pairs (into [] (map (juxt :id :event)) (op-log/entries (op-log/open target) 0))))
    (is (thrown? Exception (save-load/load! target file)) "a log with events is not touched")
    (testing "saving a graph that is not there leaves the file alone"
      (is (thrown? Exception (save-load/save! (op-log-helpers/new-ledger) file)))
      (is (= pairs (read-string (slurp file)))))
    (testing "a short name is one, a folder is not"
      (let [folder (.getParentFile (File/createTempFile "athens-test" ".edn" (.toFile (Files/createTempDirectory "athens" (make-array FileAttribute 0)))))]
        (is (= (count pairs) (save-load/save! source (str folder "/g"))))
        (is (thrown-with-msg? Exception #"is a folder" (save-load/save! source (str folder))))))
    (testing "files from older versions have string ids"
      (spit file (pr-str (mapv #(update % 0 str) pairs)))
      (is (= (count pairs) (save-load/load! (op-log-helpers/new-ledger) file))))))


(deftest events-about-accounts-never-reach-fluree
  (let [file    (doto (File/createTempFile "athens-test" ".edn") .deleteOnExit)
        config  (op-log-helpers/new-ledger)
        secret  "argon2-hash"
        account [(random-uuid) {:event/type :op/atomic
                                :event/op   {:op/type :user/invite :op/atomic? true :op/args {:user/password-hash secret}}}]
        written #(pr-str (fluree/select (fluree/connect config) "SELECT ?s ?p ?o { ?s ?p ?o }"))]
    (spit file (pr-str (conj welcome account)))
    (is (= "Left out 1 events about accounts\n" (with-out-str (is (= 2 (save-load/load! config file))))))
    (is (and (string/includes? (written) "Welcome") (not (string/includes? (written) secret))))
    (is (thrown? Exception (history/load! (:connection (op-log-helpers/new-op-log)) [account])))))


(deftest an-import-that-stopped-is-done-again
  (let [file   (doto (File/createTempFile "athens-test" ".edn") .deleteOnExit)
        config (op-log-helpers/new-ledger)]
    (is (thrown? Exception (op-log/create! config (fn [log]
                                                    (history/load! log welcome)
                                                    (throw (Exception. "stopped"))))))
    (testing "Athens does not start a graph of its own over it"
      (is (thrown-with-msg? Exception #"load again" (op-log/create! config #(history/load! % welcome)))))
    (spit file (pr-str (conj welcome (op->pair (atomic-graph-ops/make-page-new-op "P")))))
    (is (= 2 (save-load/load! config file)))
    (is (= 2 (op-log/last-seq (op-log/open config))))
    (testing "a file without events makes nothing"
      (spit file "[]")
      (is (thrown-with-msg? Exception #"no events" (save-load/load! (op-log-helpers/new-ledger) file))))))


(deftest a-shortcut-to-a-page-that-is-gone-is-not-moved
  (let [event  op->pair
        pairs  [(event (atomic-graph-ops/make-page-new-op "P"))
                (event (atomic-graph-ops/make-page-new-op "Q"))
                (event (atomic-graph-ops/make-shortcut-new-op "P"))
                (event (atomic-graph-ops/make-shortcut-new-op "Q"))
                (event (atomic-graph-ops/make-page-remove-op "Q"))
                (event (atomic-graph-ops/make-shortcut-move-op "Q" {:page/title "P" :relation :before}))]
        log    (:connection (op-log-helpers/new-op-log))
        db     (history/load! log pairs)]
    (is (= ["P"] (common-db/get-sidebar-titles db)))
    (is (= same (history/differences log db)))))
