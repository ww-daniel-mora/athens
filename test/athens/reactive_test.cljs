(ns athens.reactive-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.features.records.core         :as records]
    [athens.reactive                      :as reactive]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]))


(def ^:private saved (atom nil))


(use-fixtures :each
  {:before #(reset! saved @db/dsdb)
   :after  #(d/reset-conn! db/dsdb @saved)})


(defn- graph
  "The graph a client gets after these `[time op]`."
  [edits]
  (-> (reduce (fn [db [time op]]
                (:db (resolver/apply-event db (assoc (common-events/build-atomic-event op) :event/create-time time))))
              common-db/empty-db
              edits)
      records/all
      records/graph))


(deftest the-blocks-edited-on-a-day
  (d/reset-conn! db/dsdb (graph [[100 (atomic-ops/make-page-new-op "Page")]
                                 [100 (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})]
                                 [100 (atomic-ops/make-block-new-op "b" {:page/title "Page" :relation :last})]
                                 [150 (atomic-ops/make-block-save-op "a" "one")]
                                 [250 (atomic-ops/make-block-save-op "b" "two")]]))
  (let [found (fn [from before also]
                (set (mapcat (fn [[_ blocks]] (map :block/uid blocks))
                             (reactive/get-reactive-edited-between from before also))))]
    (testing "their last edit is on it"
      (is (= #{"b"} (found 200 300 [])))
      (is (= #{} (found 300 400 []))))
    (testing "the server knows of an edit before their last one"
      (is (= #{"a" "b"} (found 100 200 ["b"])))
      (is (= #{"a"} (found 100 200 ["gone"]))))))
