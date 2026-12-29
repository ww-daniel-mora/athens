(ns athens.self-hosted.links-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.self-hosted.links             :as links]
    [clojure.test                         :refer [deftest is testing]]
    [datascript.core                      :as d]))


(defn- block
  [uid position string]
  [(atomic-ops/make-block-new-op uid position) (atomic-ops/make-block-save-op uid string)])


;; A -> B -> C -> D, and E on its own.
(def ^:private db
  (reduce (fn [db op] (:db (resolver/apply-event db (common-events/build-atomic-event op))))
          common-db/empty-db
          (concat (map atomic-ops/make-page-new-op ["A" "B" "C" "D" "E" "Status"])
                  (block "a1" {:page/title "A" :relation :last} "to [[B]]")
                  (block "a2" {:block/uid "a1" :relation :last} "deeper, [[B]] again")
                  (block "a3" {:block/uid "a2" :relation :last} "a block, ((a1))")
                  (block "b1" {:page/title "B" :relation :last} "no link")
                  (block "b2" {:block/uid "b1" :relation {:page/title "Status"}} "in a property, [[C]]")
                  (block "c1" {:page/title "C" :relation :last} "[[D]]"))))


(defn- shown
  [found]
  (set (map (fn [{:link/keys [from to blocks]}] [(:page/title from) (:page/title to) blocks]) found)))


(deftest links-of-the-graph
  (is (= #{["A" "B" 2] ["B" "C" 1] ["C" "D" 1]} (shown (links/links db {} nil 10)))
      "a link counts from any depth and from a property, and one to a block does not"))


(deftest links-near-a-page
  (testing "in both directions, one link away unless more is asked for"
    (is (= #{["A" "B" 2] ["B" "C" 1]} (shown (links/links db {:near ["B"]} nil 10)))))
  (testing "further away"
    (is (= #{["C" "D" 1]} (shown (links/links db {:near ["D"]} nil 10))))
    (is (= #{["B" "C" 1] ["C" "D" 1]} (shown (links/links db {:near ["D"] :distance 2} nil 10)))))
  (testing "or near one of several"
    (is (= #{["A" "B" 2] ["C" "D" 1] ["B" "C" 1]} (shown (links/links db {:near ["A" "D"]} nil 10))))
    (is (= #{["A" "B" 2]} (shown (links/links db {:near ["A" "B"] :distance 0} nil 10)))))
  (testing "a page without links has none"
    (is (= #{} (shown (links/links db {:near ["E"] :distance 5} nil 10))))))


(deftest links-in-parts
  (let [place (fn [{:link/keys [from to]}] [(:page/uid from) (:page/uid to)])
        all   (links/links db {} nil 10)
        parts (->> (iterate (fn [part] (links/links db {} (place (last part)) 1)) (links/links db {} nil 1))
                   (take-while seq)
                   (apply concat))]
    (is (= all parts (sort-by place all)))))


(deftest a-very-deep-page
  (let [deep 5000
        db   (d/db-with db (cons {:node/title "Deep" :block/uid "d0" :block/children [{:block/uid "d1"}]}
                                 (concat (for [i (range 1 deep)] {:block/uid (str "d" i) :block/children [{:block/uid (str "d" (inc i))}]})
                                         [{:block/uid (str "d" deep) :block/refs [[:node/title "A"]]}])))]
    (is (contains? (shown (links/links db {} nil 10)) ["Deep" "A" 1]))))
