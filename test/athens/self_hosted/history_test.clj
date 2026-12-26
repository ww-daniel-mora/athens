(ns athens.self-hosted.history-test
  (:require
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic-graph-ops]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.self-hosted.history             :as history]
    [athens.self-hosted.op-log              :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.web.datascript      :as web.datascript]
    [clojure.test                           :refer [deftest is testing]]
    [datascript.core                        :as d]))


(defn- new-graph
  "A graph with the page P. `:dbs` has the graph after each entry."
  []
  (let [conn  (common-db/create-conn)
        dbs   (atom {})
        log   (op-log-helpers/new-op-log)
        exec! (fn [op]
                (let [event (common-events/add-user-uid (common-events/build-atomic-event op) "ann")
                      {:event/keys [status seq]} (web.datascript/exec! {:conn conn} log {} event)]
                  (when (= :accepted status)
                    (swap! dbs assoc seq @conn)
                    seq)))]
    (exec! (atomic-graph-ops/make-page-new-op "P"))
    {:log (:connection log) :conn conn :dbs dbs :exec! exec! :p (common-db/get-page-uid @conn "P")}))


(defn- seqs
  [log uid & {:as opts}]
  (map :version/seq (history/versions log uid (merge {:limit 100} opts))))


(deftest versions-are-the-edits-of-the-page
  (let [{:keys [log conn exec! p]} (new-graph)
        first-at (common-db/compat-position @conn {:page/title "P" :relation :first})]
    (is (= [1] (seqs log p)))
    (is (= 2 (exec! (atomic-graph-ops/make-block-new-op "a" first-at))))
    (is (= 3 (exec! (atomic-graph-ops/make-page-new-op "Q"))))
    (is (= 4 (exec! (atomic-graph-ops/make-block-new-op "b" {:block/uid "a" :relation :first}))))
    (testing "newest first, not those of another page"
      (is (= [4 2 1] (seqs log p)))
      (is (= [3] (seqs log (common-db/get-page-uid @conn "Q")))))
    (testing "in pieces"
      (is (= [4] (seqs log p :limit 1)))
      (is (= [2 1] (seqs log p :before 4))))
    (testing "who and when"
      (let [[{:version/keys [user time]}] (history/versions log p {:limit 1})]
        (is (= "ann" user))
        (is (inst? (java.util.Date/from (java.time.Instant/parse time))))))
    (testing "a move is an edit of both pages"
      (is (= 5 (exec! (atomic-graph-ops/make-block-move-op "b" {:page/title "Q" :relation :first}))))
      (is (= 5 (first (seqs log p)) (first (seqs log (common-db/get-page-uid @conn "Q"))))))
    (testing "a new name changes the pages that link to it"
      (exec! (graph-ops/build-block-save-op @conn "a" "to [[Q]]"))
      (let [seq (exec! (atomic-graph-ops/make-page-rename-op "Q" "R"))]
        (is (= seq (first (seqs log p))))))
    (testing "a shortcut is not an edit of the page"
      (let [before (seqs log p)]
        (exec! (atomic-graph-ops/make-shortcut-new-op "P"))
        (is (= before (seqs log p)))))))


(deftest a-page-is-shown-as-it-was
  (let [{:keys [log conn exec! p]} (new-graph)
        text #(->> (history/document log p %) :block/children (map :block/string))]
    (exec! (atomic-graph-ops/make-block-new-op "a" {:page/title "P" :relation :first}))
    (let [one  (exec! (graph-ops/build-block-save-op @conn "a" "one"))
          two  (exec! (graph-ops/build-block-save-op @conn "a" "two"))
          gone (exec! (atomic-graph-ops/make-block-remove-op "a"))]
      (is (= ["one"] (text one)))
      (is (= ["two"] (text two)))
      (is (= [] (text gone))))
    (testing "under the name that it had"
      (exec! (atomic-graph-ops/make-page-rename-op "P" "New"))
      (is (= "P" (:page/title (history/document log p 1)))))
    (testing "nothing before it was made, and nothing for an entry that is not there"
      (let [seq (exec! (atomic-graph-ops/make-page-new-op "Late"))
            uid (common-db/get-page-uid @conn "Late")]
        (is (some? (history/document log uid seq)))
        (is (nil? (history/document log uid (dec seq))))
        (is (nil? (history/document log uid (inc seq))))))))


(deftest every-version-is-what-the-edits-had-made
  (let [seed   (System/nanoTime)
        random (java.util.Random. seed)
        {:keys [log conn dbs exec!]} (new-graph)]
    (dotimes [_ 150]
      (exec! (op-log-helpers/random-op random @conn)))
    (doseq [uid (d/q '[:find [?uid ...] :where [?page :node/title] [?page :block/uid ?uid]] @conn)
            seq (keys @dbs)
            :let [expected (common-db/get-internal-representation (@dbs seq) [:block/uid uid])]]
      (when-not (= expected (history/document log uid seq))
        (is (= expected (history/document log uid seq)) (str "seed " seed " entry " seq))))
    (testing "and each entry that changed a page is one of its versions"
      (doseq [uid (d/q '[:find [?uid ...] :where [?page :node/title] [?page :block/uid ?uid]] @conn)]
        (let [document #(common-db/get-internal-representation (@dbs % common-db/empty-db) [:block/uid uid])
              changed  (into #{} (filter #(not= (document %) (document (dec %)))) (keys @dbs))]
          (is (empty? (remove (set (seqs log uid :limit 1000)) changed)) (str "seed " seed)))))
    (is (< 50 (op-log/last-seq log)))))
