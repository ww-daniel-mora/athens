(ns athens.features.types.impl.db-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.features.graph.core           :as graph]
    [athens.features.types.impl.db           :as types-db]
    [clojure.test                         :as t]
    [datascript.core                      :as d]))


(def ^:private saved-graph (atom nil))


(t/use-fixtures :each
  {:before (fn []
             (reset! saved-graph @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!))
   :after  (fn []
             (graph/pause!)
             (d/reset-conn! db/dsdb @saved-graph))})


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(t/deftest a-row-with-two-links-is-not-a-property
  (edit-graph! (atomic-ops/make-page-new-op "Book"))
  (let [[props-uid path-ops] (graph-ops/build-path @db/dsdb [:node/title "Book"] [types-db/properties-key])]
    (run! edit-graph! path-ops)
    (doseq [[uid text] [["a1f3c9e20" "[[Author]]"]
                        ["b7d240a18" "[[Year]] [[Genre]]"]]]
      (edit-graph! (atomic-ops/make-block-new-op uid {:block/uid props-uid :relation :last}))
      (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid text))))
  (t/is (= ["Author"] (map :key (types-db/type-properties-reactive "Book")))))


(t/deftest a-skipped-property-is-not-asked-for-when-a-block-is-made
  (edit-graph! (atomic-ops/make-page-new-op "Book"))
  (let [[props-uid path-ops] (graph-ops/build-path @db/dsdb [:node/title "Book"] [types-db/properties-key])]
    (run! edit-graph! path-ops)
    (doseq [[uid text] [["c1a4f2e90" "[[Author]]"]
                        ["d2b5a3f81" "[[Year]]"]]]
      (edit-graph! (atomic-ops/make-block-new-op uid {:block/uid props-uid :relation :last}))
      (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid text))))
  (let [[skip ops] (graph-ops/build-path @db/dsdb [:block/uid "c1a4f2e90"] [types-db/skip-creation-key])]
    (run! edit-graph! ops)
    (edit-graph! (graph-ops/build-block-save-op @db/dsdb skip "true")))
  (let [props (types-db/type-properties-reactive "Book")]
    (t/is (= ["Author" "Year"] (map :key props)) "stays a field of the block")
    (t/is (= ["Year"] (types-db/creation-keys props)))))
