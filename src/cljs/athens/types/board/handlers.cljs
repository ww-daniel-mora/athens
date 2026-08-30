(ns athens.types.board.handlers
  "Graph-write logic for the generic Board type, kept free of any
  UI/editor dependency - same split, and same reason, as
  athens.types.query.handlers (avoids a circular require through
  athens.views.blocks.textarea-keydown <-> editor.cljs)."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.types.query.handlers          :as query-handlers]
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


(def ^:private INITIAL-CONFIG-PROPS
  "Board's own layout/sort-by/sort-direction starting values, written as
  real properties the moment a board is created (see
  convert-block-to-board! below) instead of only ever existing as a
  merge-time display fallback (athens.types.board.view used to carry
  these same three values in its own DEFAULT-PROPS map, applied via
  get-board-props's merge - removed in favor of this: a board's config
  sentence is now never in a state where one of these three fields
  holds a value nobody actually wrote, so athens.madlibs.stepper's
  Backspace mechanism never needs to treat them any differently from a
  field the user picked themselves - see clear-from-fields and
  options-el's own fields map in view.cljs). Deliberately duplicated as
  plain literals here rather than imported from view.cljs - this
  namespace stays free of any UI/editor dependency (own docstring
  above), and view.cljs itself requires this namespace, so the reverse
  would be circular."
  {"athens/board/layout"         "table"
   "athens/board/sort/by"        ":create/time"
   "athens/board/sort/direction" "desc"})


(defn convert-block-to-board!
  "Turns any block into a real [[athens/board]] entity in place - the
  /board slash command's entry point (see textarea_keydown.cljs's
  auto-complete-slash). A second, generic query/board type alongside the
  task-specific /query (athens.types.query.handlers/convert-block-to-query!,
  whose shape this mirrors exactly) - deliberately parallel, not a
  replacement, so both can be compared from real use. Writes
  :entity/type plus every INITIAL-CONFIG-PROPS key as real properties in
  the same atomic event - unlike /query's entity-type default, board's
  own type picker is populated dynamically
  (reactive/get-reactive-distinct-values), so there is no single 'only
  real option' to get wrong for :entity/type itself, but layout/sort-by/
  sort-direction do have one sensible starting value each, and it's
  written for real rather than left as a display-time fallback. No-ops
  if the block is already a board."
  [{:block/keys [uid]}]
  (let [snapshot @db/dsdb]
    (when (and (not (already-a-board? snapshot uid))
               (in-flight/reserve! [:board-convert uid]))
      (let [entity-type-prop-uid (board-property-uid snapshot uid ":entity/type")
            ops (into (save-property-ops snapshot uid ":entity/type" entity-type-prop-uid "[[athens/board]]")
                      (mapcat (fn [[prop-name value]]
                                (save-property-ops snapshot uid prop-name (board-property-uid snapshot uid prop-name) value)))
                      INITIAL-CONFIG-PROPS)
            event (->> ops
                       (composite-ops/make-consequence-op {:op/type :board/convert})
                       common-events/build-atomic-event)]
        (rf/dispatch-sync [:resolve-transact-forward event])
        (in-flight/release! [:board-convert uid])))))


(defn update-board-column-order!
  "Wholesale-replaces a board's \"athens/board/column-order\" property's
  children with one child per value in `new-order` (the board's kanban
  columns, reordered by the user via drag - see kanban.cljs's onDragEnd).
  Same remove-then-recreate-in-new-order shape as
  athens.types.tasks.handlers/update-task-tags, for the same reason: no
  old-vs-new diff to compute, a reorder is a whole new order every time.
  Each child's :block/string is the raw column value verbatim (a
  ((block-ref)), a [[page-ref]], or plain text - whatever the group-by
  property's own values already are), not re-encoded.

  Repeatable writes use in-flight/run-or-queue-latest! - a drag gesture
  that fires several onDragEnd-adjacent updates in quick succession
  coalesces to the newest complete order instead of racing."
  [board-uid new-order]
  (let [operation-id [:board-column-order board-uid]]
    (in-flight/run-or-queue-latest!
      operation-id
      (fn []
        (let [complete [[:in-flight/complete operation-id]]]
          (rf/dispatch
            [:graph/update-in [:block/uid board-uid] ["athens/board/column-order"]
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


(defn delete-board-via-backspace!
  "Board's config sentence has no 'outer' field to hand off to the way
  Task's metadata steps hand back to the title (see
  athens.types.tasks.view's on-backspace-exhausted) - entity-type is
  already the first/outermost field, so once it's also empty, the next
  Backspace deletes the block itself. Same real-children-guarded shape
  as athens.types.tasks.handlers/delete-task-via-backspace!, via the
  shared helper both now call."
  [board-uid]
  (query-handlers/delete-block-via-backspace! :board/backspace-delete board-uid))
