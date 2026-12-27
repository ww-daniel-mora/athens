(ns athens.self-hosted.near-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.generators      :as generators]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.self-hosted.near              :as near]
    [clojure.test                         :refer [deftest is testing]]
    [clojure.test.check.clojure-test      :refer [defspec]]
    [clojure.test.check.generators        :as gen]
    [clojure.test.check.properties        :as prop]
    [datascript.core                      :as d]
    [malli.core                           :as m]))


(defn- block
  [uid position string]
  [(atomic-ops/make-block-new-op uid position) (atomic-ops/make-block-save-op uid string)])


(defn- after-ops
  [db ops]
  (reduce (fn [db op] (:db (resolver/apply-event db (common-events/build-atomic-event op)))) db ops))


;; A -> B -> C. The block a1 is linked to from B, and links to C itself.
(def ^:private db
  (after-ops common-db/empty-db
             (concat (map atomic-ops/make-page-new-op ["A" "B" "C" "Status"])
                     (block "a1" {:page/title "A" :relation :last} "one")
                     (block "a2" {:page/title "A" :relation :last} "two, [[B]]")
                     (block "a3" {:block/uid "a1" :relation :last} "in one, [[C]]")
                     (block "a4" {:block/uid "a1" :relation {:page/title "Status"}} "status of one")
                     (block "a5" {:block/uid "a3" :relation :last} "in that")
                     (block "b1" {:page/title "B" :relation :last} "[[C]] and ((a1))")
                     (block "b2" {:block/uid "b1" :relation :last} "more")
                     (block "c1" {:page/title "C" :relation :last} "end"))))


(defn- page
  [title]
  (:db/id (d/entity db [:node/title title])))


(defn- uid
  [e]
  (:block/uid (d/entity db e)))


(defn- uids
  [centre question]
  (map (comp uid :e) (near/blocks db centre question nil 100)))


(deftest a-page-with-all-that-is-under-it
  (testing "is read from top to bottom, with properties before children"
    (is (= ["a1" "a4" "a3" "a5" "a2"] (uids (page "A") {}))))
  (testing "or with what is highest first"
    (is (= ["a1" "a2" "a4" "a3" "a5"] (uids (page "A") {:order :nearest}))))
  (testing "or to some depth only"
    (is (= ["a1" "a2"] (uids (page "A") {:depth 1})))
    (is (= ["a1" "a4" "a3" "a2"] (uids (page "A") {:depth 2}))))
  (testing "or only the blocks that fit, also when what they are in does not"
    (is (= ["a5"] (uids (page "A") {:fits? #(= "a5" (uid %))})))))


(deftest a-block-with-all-that-is-under-it
  (is (= [["a1" 0] ["a4" 1] ["a3" 1] ["a5" 2]]
         (map (juxt (comp uid :e) :depth) (near/blocks db (:db/id (d/entity db [:block/uid "a1"])) {} nil 10))))
  (is (= ["a1"] (uids (:db/id (d/entity db [:block/uid "a1"])) {:depth 0}))))


(deftest what-is-some-links-away
  (testing "comes after what is nearer"
    (is (= [["a1" 0] ["a4" 0] ["a3" 0] ["a5" 0] ["a2" 0]] (take 5 (map (juxt (comp uid :e) :distance) (near/blocks db (page "A") {:distance 1} nil 100)))))
    (is (= {"b1" 1 "b2" 1 "c1" 1} (into {} (drop 5 (map (juxt (comp uid :e) :distance) (near/blocks db (page "A") {:distance 2} nil 100)))))))
  (testing "is there for a block, without what is on its page but not near it"
    (is (= #{"a1" "a3" "a4" "a5" "c1" "b1" "b2"} (set (uids (:db/id (d/entity db [:block/uid "a1"])) {:distance 1})))))
  (testing "can be the page of the block itself, and has the block once"
    (let [found (uids (:db/id (d/entity db [:block/uid "a1"])) {:distance 2})]
      (is (= #{"a1" "a2" "a3" "a4" "a5" "b1" "b2" "c1"} (set found)))
      (is (apply distinct? found)))))


(defn- in-parts
  "The whole list, asked for `n` at a time. `change` is what others do to the graph after
  each part."
  ([db centre question n]
   (in-parts db centre question n identity))
  ([db centre question n change]
   (loop [db db, after nil, found []]
     (let [part (near/blocks db centre question after n)]
       (if (seq part)
         (recur (change db) (near/place db (peek part)) (into found part))
         found)))))


(defn- shape
  "All that is under `e`, as a set of `[uid of what holds it, uid]`."
  [db e]
  (into #{} (map (fn [e]
                   (let [entity (d/entity db e)]
                     [(:block/uid (common-db/child-of-or-property-of entity)) (:block/uid entity)])))
        (common-db/eids-below db e)))


(def ^:private any-graph
  (gen/fmap (fn [steps]
              (reduce (fn [db step]
                        (or (try (some->> (generators/op db step) common-events/build-atomic-event (resolver/apply-event db) :db)
                                 (catch clojure.lang.ExceptionInfo _ nil))
                            db))
                      common-db/empty-db
                      steps))
            (gen/vector generators/step 1 60)))


(def ^:private any-question
  (gen/hash-map :distance (gen/choose 0 3) :depth (gen/elements [nil 0 1 2 5]) :order (gen/elements [:reading :nearest])))


(defspec parts-of-any-size-make-the-whole
  150
  (prop/for-all [db any-graph, question any-question, n (gen/choose 1 7)]
                (every? (fn [{centre :e}]
                          (let [whole (near/blocks db centre question nil 10000)]
                            (and (= whole (in-parts db centre question n))
                                 (or (empty? whole) (apply distinct? (map :e whole)))
                                 (every? #(m/validate near/place-schema (near/place db %)) whole)
                                 (= (sort-by :distance whole) whole))))
                        (d/datoms db :aevt :block/uid))))


(defspec the-tree-can-be-put-together-again
  150
  (prop/for-all [db any-graph, order (gen/elements [:reading :nearest]), n (gen/choose 1 7)]
                (every? (fn [{centre :e}]
                          (let [found (remove #(zero? (:depth %)) (in-parts db centre {:order order} n))
                                held  (fn [e] (:block/uid (common-db/child-of-or-property-of (d/entity db e))))]
                            (= (shape db centre)
                               (into #{} (map (fn [{:keys [e]}] [(held e) (:block/uid (d/entity db e))])) found))))
                        (d/datoms db :aevt :node/title))))


(deftest others-write-while-it-is-read
  (let [centre (page "A")
        remove-last-read (fn [uid] #(cond-> % (d/entity % [:block/uid uid]) (after-ops [(atomic-ops/make-block-remove-op uid)])))]
    (testing "and take the block away that was read last"
      (is (= ["a1" "a2"] (map (comp uid :e) (in-parts db centre {} 1 (remove-last-read "a1"))))))
    (testing "and add one before it"
      (let [added? (atom false)
            add    #(if (compare-and-set! added? false true)
                      (after-ops % (block "a0" {:page/title "A" :relation :first} "new"))
                      %)]
        (is (= ["a1" "a4" "a3" "a5" "a2"] (map (comp uid :e) (in-parts db centre {} 2 add))))))))


(defn- numbered
  [n]
  (after-ops common-db/empty-db
             (cons (atomic-ops/make-page-new-op "Long")
                   (mapcat #(block (str "b" %) {:page/title "Long" :relation :last} (str %)) (range n)))))


(defn- once
  [change]
  (let [changed? (atom false)]
    #(if (compare-and-set! changed? false true) (after-ops % change) %)))


(deftest a-long-list-is-pasted-while-it-is-read
  ;; So many between two blocks that all blocks of the page get new keys.
  (let [db     (numbered 20)
        centre (:db/id (d/entity db [:node/title "Long"]))
        paste  (mapcat (fn [i] (block (str "n" i) {:block/uid (if (zero? i) "b9" (str "n" (dec i))) :relation :after} "new")) (range 200))
        keys   (fn [db] (map #(:block/order (d/entity db [:block/uid (str "b" %)])) (range 20)))
        all    (map #(str "b" %) (range 20))]
    (is (not= (keys db) (keys (after-ops db paste))))
    (doseq [order [:reading :nearest]
            n     [1 5 12 19]]
      (let [found (atom [])]
        (loop [db db, after nil, change (once paste)]
          (let [part (near/blocks db centre {:order order} after n)]
            (when (seq part)
              (swap! found into (map #(:block/uid (d/entity db (:e %))) part))
              (recur (change db) (near/place db (peek part)) change))))
        (is (= all (filter (set all) @found)))
        (is (apply distinct? @found))))))


(deftest what-is-read-changes-meanwhile
  (let [read (fn [db centre n change]
               (loop [db db, after nil, found []]
                 (let [part (near/blocks db centre {:distance 1} after n)]
                   (if (seq part)
                     (recur (change db) (near/place db (peek part)) (into found (map #(:block/uid (d/entity db (:e %)))) part))
                     found))))]
    (testing "a property gets a name that comes earlier, or later"
      (doseq [[from to] [["Y" "A"] ["X" "Zz"]]]
        (let [db (after-ops common-db/empty-db
                            (concat (map atomic-ops/make-page-new-op ["P" "X" "Y" "Z"])
                                    (block "a" {:page/title "P" :relation :last} "a")
                                    (mapcat #(block % {:block/uid "a" :relation {:page/title %}} "value") ["X" "Y" "Z"])))]
          (is (= #{"a" "X" "Y" "Z"}
                 (set (read db (:db/id (d/entity db [:node/title "P"])) 1 (once [(atomic-ops/make-page-rename-op from to)]))))))))
    (testing "the block read last goes, and another one gets its key"
      (let [db (numbered 3)]
        (is (= ["b0" "b1" "b2" "new"]
               (read db (:db/id (d/entity db [:node/title "Long"])) 3
                     (once (cons (atomic-ops/make-block-remove-op "b2") (block "new" {:page/title "Long" :relation :last} "new"))))))))
    (testing "a block goes with the one that it is under"
      (is (= ["a1" "a4" "a3" "a2"] (take 4 (read db (page "A") 3 (once [(atomic-ops/make-block-remove-op "a1")]))))))
    (testing "a whole page goes, and the next one follows"
      (let [db   (after-ops common-db/empty-db
                            (concat (map atomic-ops/make-page-new-op ["P" "Q" "R" "S"])
                                    (block "p" {:page/title "P" :relation :last} "[[Q]] [[R]] [[S]]")
                                    (mapcat #(block (str "in" %) {:page/title % :relation :last} "text") ["Q" "R" "S"])))
            all  (read db (:db/id (d/entity db [:node/title "P"])) 10 identity)
            gone (subs (second all) 2)]
        (is (= all (read db (:db/id (d/entity db [:node/title "P"])) 2 (once [(atomic-ops/make-page-remove-op gone)]))))))))


(deftest pages-that-are-as-far-away
  (let [db     (after-ops common-db/empty-db
                          (concat (map atomic-ops/make-page-new-op ["P" "X" "Y"])
                                  (block "p" {:page/title "P" :relation :last} "[[X]] [[Y]]")
                                  (for [page ["X" "Y"], i (range 3), op (block (str page i) {:page/title page :relation :last} "text")] op)))
        centre (:db/id (d/entity db [:node/title "P"]))]
    (doseq [order [:reading :nearest]
            n     (range 1 8)]
      (is (= #{"p" "X0" "X1" "X2" "Y0" "Y1" "Y2"}
             (set (map #(:block/uid (d/entity db (:e %))) (in-parts db centre {:distance 1 :order order} n))))))))


(deftest a-very-deep-page
  (let [deep 5000
        db   (d/db-with common-db/empty-db
                        (cons {:node/title "Deep" :block/uid "d0" :block/children [{:block/uid "d1"}]}
                              (for [i (range 1 (inc deep))]
                                (cond-> {:block/uid (str "d" i) :block/string "text" :block/order "a0"}
                                  (< i deep) (assoc :block/children [{:block/uid (str "d" (inc i))}])))))
        e    (:db/id (d/entity db [:node/title "Deep"]))]
    (doseq [order [:reading :nearest]]
      (is (= (range 1 (inc deep)) (map :depth (in-parts db e {:order order} 1000)))))))
