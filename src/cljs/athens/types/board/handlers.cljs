(ns athens.types.board.handlers
  "Graph-write logic for the generic Board type, kept free of any
  UI/editor dependency - same split, and same reason, as
  athens.types.query.handlers (avoids a circular require through
  athens.views.blocks.textarea-keydown <-> editor.cljs)."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.utils.in-flight               :as in-flight]
    [re-frame.core                        :as rf]))


(defn already-a-board?
  [db uid]
  (= "[[athens/board]]" (common-db/get-entity-type db [:block/uid uid])))


(defn- board-property-uid
  [db board-uid prop-name]
  (or (-> (common-db/get-block-document db [:block/uid board-uid])
          :block/properties (get prop-name) :block/uid)
      (common.utils/gen-block-uid)))


(defn- save-property-ops
  [db board-uid prop-name prop-uid value]
  (cond-> []
    (not (common-db/block-exists? db [:block/uid prop-uid]))
    (conj (graph-ops/build-block-new-op
            db prop-uid {:block/uid board-uid :relation {:page/title prop-name}}))
    true
    (conj (graph-ops/build-block-save-op db prop-uid value))))


(defn convert-block-to-board!
  "Turns any block into a real [[athens/board]] entity in place - the
  /board slash command's entry point (see textarea_keydown.cljs's
  auto-complete-slash). A second, generic query/board type alongside the
  task-specific /query (athens.types.query.handlers/convert-block-to-query!,
  whose shape this mirrors exactly) - deliberately parallel, not a
  replacement, so both can be compared from real use. Only :entity/type
  needs writing; athens.types.board.view's DEFAULT-PROPS covers the rest,
  and unlike /query's entity-type default, board's own type picker is
  populated dynamically (reactive/get-reactive-distinct-values), so there
  is no single 'only real option' to get wrong. No-ops if the block is
  already a board."
  [{:block/keys [uid]}]
  (let [snapshot @db/dsdb]
    (when (and (not (already-a-board? snapshot uid))
               (in-flight/reserve! [:board-convert uid]))
      (let [entity-type-prop-uid (board-property-uid snapshot uid ":entity/type")
            ops                  (save-property-ops snapshot uid ":entity/type" entity-type-prop-uid "[[athens/board]]")
            event                (->> ops
                                      (composite-ops/make-consequence-op {:op/type :board/convert})
                                      common-events/build-atomic-event)]
        (rf/dispatch-sync [:resolve-transact-forward event])
        (in-flight/release! [:board-convert uid])))))
