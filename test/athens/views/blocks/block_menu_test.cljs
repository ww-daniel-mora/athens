(ns athens.views.blocks.block-menu-test
  (:require
    [athens.common-db         :as common-db]
    [athens.db                :as db]
    [athens.features.graph.core :as graph]
    [athens.views.blocks.core :as blocks]
    [cljs.test                :refer-macros [deftest is testing]]
    [datascript.core          :as d]))


(defn- offered
  [uid]
  (->> (blocks/block-menu (atom #{}) uid {} false false false true)
       (tree-seq coll? seq)
       (filter #(and (map? %) (:value %)))
       (map :value)))


(deftest the-menu-of-a-block
  (let [saved @db/dsdb]
    (try
      (d/reset-conn! db/dsdb @(common-db/create-conn))
      (graph/follow!)
      (d/transact! db/dsdb [{:block/uid "ask000001" :block/string "" :block/order "a0"
                             :block/properties-enum []}
                            {:block/uid "plain0001" :block/string "" :block/order "a1"}])
      (d/transact! db/dsdb [{:block/uid "type00001" :block/string "[[athens/query]]"
                             :block/property-of [:block/uid "ask000001"]
                             :block/key {:db/id -1 :node/title ":entity/type" :block/uid "key000001"}}])
      (testing "of a query has its entries, and none to rewrite its text"
        (is (= ["open-block" "open-in-right-sidebar" "pin-query" "delete-query" "copy-block-ref" "copy-unformatted-text"]
               (offered "ask000001"))))
      (testing "of another block has none of a query"
        (is (= ["open-block" "open-in-right-sidebar" "copy-block-ref" "copy-unformatted-text" "clean-up" "summarize"]
               (offered "plain0001"))))
      (finally
        (graph/pause!)
        (graph/forget!)
        (d/reset-conn! db/dsdb saved)))))
