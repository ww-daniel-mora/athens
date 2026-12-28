(ns athens.self-hosted.history-test
  (:require
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic-graph-ops]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.lib.links.core                  :as links]
    [athens.self-hosted.history             :as history]
    [athens.self-hosted.op-log              :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.web.datascript      :as web.datascript]
    [clojure.test                           :refer [deftest is testing]]
    [clojure.walk                           :as walk]
    [datascript.core                        :as d]))


(defn- document
  "The page with all that is under it, as it was after entry `seq`, or nil."
  [log uid seq]
  (some-> (history/page log uid seq) (common-db/get-internal-representation [:block/uid uid])))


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
        text #(->> (document log p %) :block/children (map :block/string))]
    (exec! (atomic-graph-ops/make-block-new-op "a" {:page/title "P" :relation :first}))
    (let [one  (exec! (graph-ops/build-block-save-op @conn "a" "one"))
          two  (exec! (graph-ops/build-block-save-op @conn "a" "two"))
          gone (exec! (atomic-graph-ops/make-block-remove-op "a"))]
      (is (= ["one"] (text one)))
      (is (= ["two"] (text two)))
      (is (= [] (text gone))))
    (testing "under the name that it had"
      (exec! (atomic-graph-ops/make-page-rename-op "P" "New"))
      (is (= "P" (:page/title (document log p 1)))))
    (testing "nothing before it was made, and nothing for an entry that is not there"
      (let [seq (exec! (atomic-graph-ops/make-page-new-op "Late"))
            uid (common-db/get-page-uid @conn "Late")]
        (is (some? (document log uid seq)))
        (is (nil? (document log uid (dec seq))))
        (is (nil? (document log uid (inc seq))))))))


(deftest what-does-not-change-the-text-is-no-version
  (let [{:keys [log conn exec! p]} (new-graph)]
    (exec! (atomic-graph-ops/make-block-new-op "a" {:page/title "P" :relation :first}))
    (let [before (seqs log p)]
      (testing "closing a block"
        (exec! (atomic-graph-ops/make-block-open-op "a" false)))
      (testing "a comment"
        (exec! (graph-ops/build-block-new-op @conn "thread" {:block/uid "a" :relation {:page/title ":comment/threads"}}))
        (exec! (atomic-graph-ops/make-block-new-op "said" {:block/uid "thread" :relation :last}))
        (exec! (atomic-graph-ops/make-block-save-op "said" "hm")))
      (is (= before (seqs log p))))))


(deftest other-pages-have-the-name-that-they-have-now
  (let [{:keys [log conn exec! p]} (new-graph)
        rename! #(exec! (atomic-graph-ops/make-page-rename-op %1 %2))]
    (run! exec! [(atomic-graph-ops/make-page-new-op "Status")
                 (atomic-graph-ops/make-page-new-op "Other")
                 (atomic-graph-ops/make-block-new-op "s" {:page/title "P" :relation {:page/title "Status"}})
                 (atomic-graph-ops/make-block-new-op "a" {:page/title "P" :relation :first})])
    (let [seq  (exec! (graph-ops/build-block-save-op @conn "a" "[[Status]] #Status #[[Other]] and Status"))
          seen #(let [{:block/keys [properties children]} (document log p seq)]
                  [(keys properties) (:block/string (first children))])]
      (rename! "Status" "The state")
      (is (= [["The state"] "[[The state]] #[[The state]] #[[Other]] and Status"] (seen)))
      (testing "when they changed names"
        (rename! "Other" "Status")
        (is (= [["The state"] "[[The state]] #[[The state]] #[[Status]] and Status"] (seen)))))))


(deftest one-property-on-several-blocks
  (let [{:keys [log exec! p]} (new-graph)]
    (exec! (atomic-graph-ops/make-page-new-op "Status"))
    (doseq [uid ["a" "b" "c" "d" "e"]]
      (exec! (atomic-graph-ops/make-block-new-op uid {:page/title "P" :relation :last}))
      (exec! (atomic-graph-ops/make-block-new-op (str uid "-status") {:block/uid uid :relation {:page/title "Status"}})))
    (let [seq (exec! (atomic-graph-ops/make-block-new-op "own" {:page/title "P" :relation {:page/title "Status"}}))
          {:block/keys [properties children]} (document log p seq)]
      (is (= [["Status"]] (distinct (map (comp keys :block/properties) children))))
      (is (= 5 (count children)))
      (is (= ["Status"] (keys properties))))))


(deftest a-name-that-two-pages-would-have-changes-nothing-else
  (let [{:keys [log conn exec! p]} (new-graph)
        rename! #(exec! (atomic-graph-ops/make-page-rename-op %1 %2))]
    (run! exec! (map atomic-graph-ops/make-page-new-op ["Old" "Gone" "C" "D"]))
    (exec! (atomic-graph-ops/make-block-new-op "a" {:page/title "P" :relation :first}))
    (let [seq (exec! (graph-ops/build-block-save-op @conn "a" "[[Old]] [[Gone]] [[C]] [[D]]"))]
      (rename! "Old" "New")
      (exec! (atomic-graph-ops/make-page-remove-op "Gone"))
      (rename! "C" "Gone")
      (rename! "D" "C")
      (is (= "[[New]] [[Gone]] [[C]] [[D]]"
             (-> (document log p seq) :block/children first :block/string))))))


(deftest what-is-gone-now-was-there
  ;; The only link and the only property that the graph ever had.
  (let [{:keys [log conn exec! p]} (new-graph)]
    (run! exec! [(atomic-graph-ops/make-page-new-op "Q")
                 (atomic-graph-ops/make-block-new-op "a" {:page/title "P" :relation :first})
                 (atomic-graph-ops/make-block-new-op "c" {:block/uid "a" :relation :first})
                 (atomic-graph-ops/make-block-new-op "s" {:block/uid "c" :relation {:page/title "Q"}})])
    (let [seq (exec! (graph-ops/build-block-save-op @conn "c" "[[Q]]"))]
      (run! exec! [(atomic-graph-ops/make-block-remove-op "a")
                   (atomic-graph-ops/make-page-rename-op "Q" "R")])
      (is (= {:page/title "P"
              :block/children [#:block{:uid "a" :string ""
                                       :children [#:block{:uid "c" :string "[[R]]"
                                                          :properties {"R" #:block{:uid "s" :string ""}}}]}]}
             (document log p seq))))))


(defn- linked-titles
  "The titles of the pages that this one links to or has a property of, by their uids."
  [db uid]
  (into {}
        (for [block (cons uid (common-db/uids-below db uid))
              :let  [{:block/keys [refs key]} (d/entity db [:block/uid block])]
              page  (cond-> refs key (conj key))
              :when (:node/title page)]
          [(:block/uid page) (:node/title page)])))


(defn- as-shown
  "What `document` is to give for the page of this graph, when the graph now is
  `now`."
  [db now uid]
  (let [called (for [[page title] (linked-titles db uid)]
                 [title (or (common-db/get-page-title now page) title)])
        ;; Those whose new name another one has too keep the old one.
        names  (nth (iterate (fn [names]
                               (into {} (for [[then now] names]
                                          [then (if (< 1 (count (filter #{now} (vals names)))) then now)])))
                             (into {} called))
                    (count called))]
    (walk/postwalk (fn [x]
                     (cond-> x
                       (:block/string x)     (update :block/string links/rename-pages names)
                       (:block/properties x) (update :block/properties update-keys #(names % %))))
                   (common-db/get-internal-representation db [:block/uid uid]))))


(deftest every-version-is-what-the-edits-had-made
  (let [seed   (System/nanoTime)
        random (java.util.Random. seed)
        {:keys [log conn dbs exec!]} (new-graph)]
    ;; Some of them are refused, more or fewer from one seed to the next.
    (loop [tries 1000]
      (when (and (pos? tries) (< (op-log/last-seq log) 70))
        (exec! (op-log-helpers/random-op random @conn))
        (recur (dec tries))))
    (doseq [uid (d/q '[:find [?uid ...] :where [?page :node/title] [?page :block/uid ?uid]] @conn)
            seq (keys @dbs)
            :let [expected (when (common-db/e-by-av (@dbs seq) :block/uid uid) (as-shown (@dbs seq) @conn uid))]]
      (when-not (= expected (document log uid seq))
        (is (= expected (document log uid seq)) (str "seed " seed " entry " seq))))
    (testing "and each entry that changed a page is one of its versions"
      (doseq [uid (d/q '[:find [?uid ...] :where [?page :node/title] [?page :block/uid ?uid]] @conn)]
        (let [shown #(walk/postwalk (fn [x] (cond-> x (map? x) (dissoc :block/open?)))
                                    (common-db/get-internal-representation (@dbs % common-db/empty-db) [:block/uid uid]))
              changed  (into #{} (filter #(not= (shown %) (shown (dec %)))) (keys @dbs))]
          (is (empty? (remove (set (seqs log uid :limit 1000)) changed)) (str "seed " seed)))))
    (is (= 70 (op-log/last-seq log)))))
