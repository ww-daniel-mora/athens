(ns athens.features.queries.impl.run-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.features.graph.core           :as graph]
    [athens.features.queries.impl.run     :as run]
    [athens.features.records.core         :as records]
    [athens.features.session.core         :as session]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


(def ^:private server
  (reduce (fn [db op] (:db (resolver/apply-event db (common-events/build-atomic-event op))))
          common-db/empty-db
          [(atomic-ops/make-page-new-op "Home")
           (atomic-ops/make-page-new-op ":entity/type")
           (atomic-ops/make-page-new-op ":property/kind")
           (atomic-ops/make-page-new-op "Size")
           (atomic-ops/make-block-new-op "kind" {:page/title "Size" :relation {:page/title ":property/kind"}})
           (atomic-ops/make-block-save-op "kind" "number")
           (atomic-ops/make-block-new-op "box" {:page/title "Home" :relation :last})
           (atomic-ops/make-block-new-op "type" {:block/uid "box" :relation {:page/title ":entity/type"}})
           (atomic-ops/make-block-save-op "type" "[[box]]")
           (atomic-ops/make-block-new-op "size" {:block/uid "box" :relation {:page/title "Size"}})
           (atomic-ops/make-block-save-op "size" "10")
           (atomic-ops/make-page-new-op "Owner")
           (atomic-ops/make-block-new-op "kind2" {:page/title "Owner" :relation {:page/title ":property/kind"}})
           (atomic-ops/make-block-save-op "kind2" "person")]))


(defn- comes!
  [records]
  (let [change {:put records}]
    (d/transact! db/dsdb (records/tx @db/dsdb change))
    (graph/told! @db/dsdb change change)))


(use-fixtures :each
  {:before (fn []
             (reset! saved @db/dsdb)
             (d/reset-conn! db/dsdb common-db/empty-db)
             (graph/forget!)
             (graph/on-missing! (constantly true))
             (comes! (records/pages server)))
   :after  (fn []
             (graph/forget!)
             (graph/on-missing! (constantly false))
             (d/reset-conn! db/dsdb @saved))})


(def ^:private spec
  {:select "[[box]]" :conditions [{:prop "Size" :op ">" :value "9"}]})


(deftest what-a-query-waits-for
  (async done
         (let [asked (atom #{})]
           (graph/on-missing! #(do (swap! asked conj %) true))
           (comes! (map #(records/of server %) ["box" "type" "size"]))
           (run/rows spec)
           (js/setTimeout (fn []
                            (is (contains? @asked {:near (common-db/get-page-uid server "Size")}) "is asked for")
                            (done))
                          50))))


(deftest a-query-in-a-part-of-the-graph
  (let [state (fn [] [(map #(get % ":block/uid") (run/rows spec)) (run/on-its-way spec)])]
    (comes! (map #(records/of server %) ["box" "type" "size"]))
    (testing "waits for the kind of a property that it compares"
      (is (= [[] [:page "Size"]] (state))))
    (testing "has its rows when that is here"
      (comes! [(records/of server "kind")])
      (is (= [["box"] nil] (state))))))


(def ^:private rows
  [{":block/uid" "a" "Size" "10" "Owner" "[[@Ada]]"}
   {":block/uid" "b" "Size" "5" "Owner" "[[@Bob]]"}
   {":block/uid" "c"}])


(defn- left
  [conditions]
  (map #(get % ":block/uid") (run/filter-rows rows conditions)))


(deftest the-conditions-that-filter
  (comes! (records/pages server))
  (comes! (map #(records/of server %) ["kind" "kind2"]))
  (testing "are the complete ones"
    (is (= ["a"] (left [{:prop "Size" :op ">" :value "9"}])))
    (is (= ["c"] (left [{:prop "Size" :op "is empty" :value ""}])) "an op that takes no value"))
  (testing "leave all rows while one is not complete"
    (is (= ["a" "b" "c"] (left [{:prop "Size" :op ">" :value ""}])))
    (is (= ["a" "b" "c"] (left [{:prop "Size" :op ">" :value "  "}])))
    (is (= ["a" "b" "c"] (left [{:prop "Size" :op nil :value "9"}])))
    (is (= ["a" "b" "c"] (left [{:prop nil :op ">" :value "9"}])))))


(deftest the-conditions-of-a-query
  (comes! (records/pages server))
  (comes! (map #(records/of server %) ["kind" "kind2"]))
  (testing "must all hold"
    (is (= ["b"] (left [{:prop "Size" :op ">" :value "4"} {:prop "Size" :op "<" :value "9"}])))
    (is (= [] (left [{:prop "Size" :op ">" :value "9"} {:prop "Size" :op "<" :value "9"}]))))
  (testing "are read in their order"
    (let [child (fn [uid order prop]
                  {:block/uid uid :block/order order
                   :block/properties {"athens/query/where/prop" {:block/string prop}}})]
      (is (= ["Owner" "Size"]
             (map :prop (run/conditions {:block/properties
                                         {"athens/query/where"
                                          {:block/children [(child "c1" "b0" "Size") (child "c2" "a0" "Owner")]}}})))))))


(deftest a-condition-on-me
  (comes! (records/pages server))
  (comes! (map #(records/of server %) ["kind" "kind2"]))
  (let [before @rf-db/app-db]
    (try
      (reset! rf-db/app-db (session/account-changed {} {:user/display-name "Bob"}))
      (rf/clear-subscription-cache!)
      (is (= ["b"] (left [{:prop "Owner" :op "is" :value "me"}])))
      (finally
        (reset! rf-db/app-db before)
        (rf/clear-subscription-cache!)))))
