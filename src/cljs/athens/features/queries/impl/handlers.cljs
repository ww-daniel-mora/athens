(ns ^:no-doc athens.features.queries.impl.handlers
  "What a query block writes to the graph, and the names that it writes."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.features.properties.core      :as properties]
    [athens.lib.in-flight.core            :as in-flight]
    [re-frame.core                        :as rf]))


(def entity-type "[[athens/query]]")


(def prefix "athens/query/")


;; The names of the properties that a query block has.
(def where-key (str prefix "where"))
(def cond-prop-key (str prefix "where/prop"))
(def cond-op-key (str prefix "where/op"))
(def cond-value-key (str prefix "where/value"))
(def pinned-key (str prefix "pinned"))


(def settings-keys
  "What the drawn query says itself, in its sentence, its conditions, the order of its
  columns, and the entry of its menu that pins it."
  (into [":entity/type" where-key pinned-key]
        (map #(str prefix %))
        ["select" "layout" "sort/by" "sort/direction" "group/by" "column-order"]))


(defn update-query-column-order!
  "Wholesale-replaces a query block's column-order property's children
  with one child per value in `new-order` (the kanban columns, reordered
  by drag - see kanban.cljs's onDragEnd). Remove-then-recreate: a
  reorder is a whole new order every time, so there's no diff to
  compute. Each child's :block/string is the raw column value verbatim
  (a ((block-ref)), a [[page-ref]], or plain text).

  A drag that writes several orders in quick succession ends with the newest
  one."
  [query-uid new-order]
  (let [operation-id [:query-column-order query-uid]]
    (in-flight/run-latest!
      operation-id
      (fn []
        (let [complete [(in-flight/done operation-id)]]
          (rf/dispatch
            [:graph/update-in [:block/uid query-uid] [(str prefix "column-order")]
             (fn [db order-uid]
               (let [existing-uids (->> (common-db/get-block-document db [:block/uid order-uid])
                                        :block/children
                                        (mapv :block/uid))
                     remove-ops    (keep #(graph-ops/build-block-remove-op db %) existing-uids)
                     create-ops    (when (seq new-order)
                                     (bfs/internal-representation->atomic-ops
                                       db
                                       (mapv (fn [v] {:block/string v :block/uid (common.utils/gen-block-uid)}) new-order)
                                       {:block/uid order-uid :relation :last}))]
                 (vec (concat remove-ops create-ops))))
             {:on-success complete :on-failure complete}]))))))


(defn add-condition!
  "Appends an empty condition to `query-uid`'s where list."
  [query-uid]
  (rf/dispatch [:graph/update-in [:block/uid query-uid] [where-key]
                (fn [db where-uid]
                  (bfs/internal-representation->atomic-ops
                    db
                    [{:block/string "" :block/uid (common.utils/gen-block-uid)}]
                    {:block/uid where-uid :relation :last}))]))


(defn remove-condition!
  [cond-uid]
  (let [db @db/dsdb]
    (when (common-db/block-exists? db [:block/uid cond-uid])
      (rf/dispatch [:resolve-transact-forward
                    (->> [(graph-ops/build-block-remove-op db cond-uid)]
                         (composite-ops/make-consequence-op {:op/type :query/remove-condition})
                         common-events/build-atomic-event)]))))


(defn set-condition-property!
  "Picks the property a condition tests. Its op resets to `default-op`
  (the new property's kind may not offer the old one) and its value
  empties, in one event."
  [cond-uid prop default-op]
  (let [db @db/dsdb]
    (rf/dispatch [:resolve-transact-forward
                  (->> (concat (properties/put db cond-uid cond-prop-key prop)
                               (properties/put db cond-uid cond-op-key (or default-op ""))
                               (properties/put db cond-uid cond-value-key ""))
                       (composite-ops/make-consequence-op {:op/type :query/condition-property})
                       common-events/build-atomic-event)])))


(defn set-condition-op!
  [cond-uid op]
  (rf/dispatch [:graph/put-property cond-uid cond-op-key op]))


(defn set-condition-value!
  [cond-uid value]
  (rf/dispatch [:graph/put-property cond-uid cond-value-key value]))


(defn set-pinned!
  "Pins `query-uid` to the left sidebar, or unpins it."
  [query-uid pinned?]
  (let [db @db/dsdb]
    (if pinned?
      (rf/dispatch [:resolve-transact-forward
                    (->> (properties/put db query-uid pinned-key "true")
                         (composite-ops/make-consequence-op {:op/type :query/pin})
                         common-events/build-atomic-event)])
      (let [ops (properties/clear db query-uid pinned-key)]
        (when (seq ops)
          (rf/dispatch [:resolve-transact-forward
                        (->> ops
                             (composite-ops/make-consequence-op {:op/type :query/unpin})
                             common-events/build-atomic-event)]))))))
