(ns athens.types.query.handlers
  "Graph-write logic for the query block, kept free of any UI/editor
  dependency so that athens.views.blocks.textarea-keydown (itself
  required BY editor.cljs) can call convert-block-to-query! without a
  circular require.

  Also home to clear-namespaced-property!/delete-block-via-backspace! -
  generic helpers for the shared madlibs backspace-to-clear/
  backspace-to-delete behavior (athens.madlibs.stepper's own
  :on-backspace-try-clear/:on-backspace-exhausted), used by the query
  block and by Task's handlers.cljs."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.types.property-ops            :as property-ops]
    [athens.utils.in-flight               :as in-flight]
    [re-frame.core                        :as rf]))


(def entity-type "[[athens/query]]")


(def prefix "athens/query/")


(defn already-a-query?
  [db uid]
  (= entity-type (common-db/get-entity-type db [:block/uid uid])))


(def ^:private INITIAL-CONFIG-PROPS
  "Layout/sort-by/sort-direction starting values, written as real
  properties the moment a query block is created, so the config
  sentence is never in a state where one of these fields holds a value
  nobody actually wrote - athens.madlibs.stepper's Backspace mechanism
  never needs to treat them differently from a field the user picked.
  Plain literals rather than imported from view.cljs: this namespace
  stays free of any UI dependency, and view.cljs requires this one."
  {(str prefix "layout")         "table"
   (str prefix "sort/by")        ":create/time"
   (str prefix "sort/direction") "desc"})


(defn convert-block-to-query!
  "Turns any block into a query block in place - the /query slash
  command's entry point (see textarea_keydown.cljs's auto-complete-
  slash). Writes :entity/type plus every INITIAL-CONFIG-PROPS key in one
  atomic event, applied synchronously (an input-mode transition: the
  next keystroke must not land in the obsolete plain-block editor). The
  entity-type picker itself has no default - it is populated from
  whatever :entity/type values exist in the graph. No-ops if the block
  is already a query."
  [{:block/keys [uid]}]
  (let [snapshot @db/dsdb]
    (when (and (not (already-a-query? snapshot uid))
               (in-flight/reserve! [:query-convert uid]))
      (let [ops   (into (property-ops/set-property-ops snapshot uid ":entity/type" entity-type)
                        (mapcat (fn [[prop-name value]]
                                  (property-ops/set-property-ops snapshot uid prop-name value)))
                        INITIAL-CONFIG-PROPS)
            event (->> ops
                       (composite-ops/make-consequence-op {:op/type :query/convert})
                       common-events/build-atomic-event)]
        (rf/dispatch-sync [:resolve-transact-forward event])
        (in-flight/release! [:query-convert uid])))))


(defn update-query-column-order!
  "Wholesale-replaces a query block's column-order property's children
  with one child per value in `new-order` (the kanban columns, reordered
  by drag - see kanban.cljs's onDragEnd). Remove-then-recreate: a
  reorder is a whole new order every time, so there's no diff to
  compute. Each child's :block/string is the raw column value verbatim
  (a ((block-ref)), a [[page-ref]], or plain text).

  Repeatable writes use in-flight/run-or-queue-latest! - a drag gesture
  that fires several updates in quick succession coalesces to the newest
  complete order instead of racing."
  [query-uid new-order]
  (let [operation-id [:query-column-order query-uid]]
    (in-flight/run-or-queue-latest!
      operation-id
      (fn []
        (let [complete [[:in-flight/complete operation-id]]]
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


(defn clear-namespaced-property!
  "The inverse of athens.types.query.shared/update-namespaced-property:
  removes the property child entirely (graph-ops/build-block-remove-op)
  instead of writing through it. Saving nil is NOT a safe way to clear a
  property - it walks nil into the parser, and DataScript's map-form
  transact treats a nil-valued attribute as nothing to assert, not a
  retraction, so it would silently no-op.

  Only call this once you already know the property has a real value
  set - it assumes prop-uid resolves to an existing property block."
  [prefix uid key]
  (let [namespaced-key (str prefix key)]
    (rf/dispatch [:graph/update-in [:block/uid uid] [namespaced-key]
                  (fn [db prop-uid]
                    [(graph-ops/build-block-remove-op db prop-uid)])])))


(defn delete-block-via-backspace!
  "\"Backspace deletes this block, but only if it has no REAL children\" -
  common-db/get-children-uids (real children only), NOT
  common-db/sorted-prop+children-uids (which folds a block's property
  children in too: a property-bearing block would always look like it
  has children and never qualify for deletion).

  op-type tags the composite-op for whichever caller (e.g.
  :type/backspace-delete, :query/backspace-delete) - for op-log
  legibility only."
  [op-type block-uid]
  (let [db            @db/dsdb
        real-children (common-db/get-children-uids db [:block/uid block-uid])]
    (when (empty? real-children)
      (let [prev-uid (db/prev-block-uid block-uid)]
        (rf/dispatch-sync [:resolve-transact-forward
                           (->> [(graph-ops/build-block-remove-op db block-uid)]
                                (composite-ops/make-consequence-op {:op/type op-type})
                                common-events/build-atomic-event)])
        (when prev-uid
          (rf/dispatch-sync [:editing/uid prev-uid]))))))


(defn delete-query-via-backspace!
  "The query sentence has no outer field to hand off to - entity-type is
  already the first field, so once it's also empty, the next Backspace
  deletes the block itself (real-children guarded)."
  [query-uid]
  (delete-block-via-backspace! :query/backspace-delete query-uid))


;; Conditions and pinning (ADR-0008). Keys mirror athens.types.query.run,
;; which can't be required here (it reads reactively).


(def ^:private where-key (str prefix "where"))
(def ^:private cond-prop-key (str prefix "where/prop"))
(def ^:private cond-op-key (str prefix "where/op"))
(def ^:private cond-value-key (str prefix "where/value"))
(def ^:private pinned-key (str prefix "pinned"))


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


(defn- set-cond-field-ops
  [db cond-uid key value]
  (property-ops/set-property-ops db cond-uid key value))


(defn set-condition-property!
  "Picks the property a condition tests. Its op resets to `default-op`
  (the new property's kind may not offer the old one) and its value
  empties, in one event."
  [cond-uid prop default-op]
  (let [db @db/dsdb]
    (rf/dispatch [:resolve-transact-forward
                  (->> (concat (set-cond-field-ops db cond-uid cond-prop-key prop)
                               (set-cond-field-ops db cond-uid cond-op-key (or default-op ""))
                               (set-cond-field-ops db cond-uid cond-value-key ""))
                       (composite-ops/make-consequence-op {:op/type :query/condition-property})
                       common-events/build-atomic-event)])))


(defn set-condition-op!
  [cond-uid op]
  (rf/dispatch [:graph/update-in [:block/uid cond-uid] [cond-op-key]
                (fn [db uid] [(graph-ops/build-block-save-op db uid op)])]))


(defn set-condition-value!
  [cond-uid value]
  (rf/dispatch [:graph/update-in [:block/uid cond-uid] [cond-value-key]
                (fn [db uid] [(graph-ops/build-block-save-op db uid value)])]))


(defn set-pinned!
  "Pins `query-uid` to the left sidebar, or unpins it."
  [query-uid pinned?]
  (let [db @db/dsdb]
    (if pinned?
      (rf/dispatch [:resolve-transact-forward
                    (->> (property-ops/set-property-ops db query-uid pinned-key "true")
                         (composite-ops/make-consequence-op {:op/type :query/pin})
                         common-events/build-atomic-event)])
      (when-let [uid (-> (common-db/get-block-document db [:block/uid query-uid])
                         :block/properties (get pinned-key) :block/uid)]
        (rf/dispatch [:resolve-transact-forward
                      (->> [(graph-ops/build-block-remove-op db uid)]
                           (composite-ops/make-consequence-op {:op/type :query/unpin})
                           common-events/build-atomic-event)])))))
