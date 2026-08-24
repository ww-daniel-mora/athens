(ns athens.types.board.kanban
  "Generic Kanban board for the Board type - reuses KanbanBoard.tsx's
  presentation components unchanged (KanbanBoard/KanbanSwimlane/
  KanbanColumn/KanbanCard, confirmed by reading
  components/Query/KanbanBoard.tsx to be pure children+visual-props with
  zero task-awareness). New orchestration only, generalizing
  athens.types.query.kanban for an arbitrary group-by property instead
  of a hardcoded :task/status/:task/assignee pair:
  - columns are the distinct values the chosen group-by property
    actually has in the current result set (computed client-side, see
    athens.types.board.view), not a fixed :property/enum list;
  - one swimlane only - board v1 has no subgroup-by;
  - dragging a card writes whichever property was chosen as group-by to
    the dragged block, not a hardcoded key."
  (:require
    ["/components/DnD/DndContext" :refer [DragAndDropContext]]
    ["/components/DnD/Droppable" :refer [Droppable]]
    ["/components/Query/KanbanBoard" :refer [KanbanBoard
                                             KanbanSwimlane
                                             KanbanColumn]]
    ["@chakra-ui/react" :refer [Heading
                                Flex
                                Text]]
    ["@dnd-kit/core" :refer [closestCorners
                             DragOverlay]]
    ["@dnd-kit/sortable" :refer [SortableContext
                                 verticalListSortingStrategy]]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.parse-renderer :as parser]
    [athens.reactive :as reactive]
    [athens.types.card-shell :as card-shell]
    [athens.types.core :as types]
    [athens.types.dispatcher :as dispatcher]
    [athens.utils.in-flight :as in-flight]
    [re-frame.core :as rf]
    [reagent.core :as r]))


(defn render-card
  "Card content is dispatched per :entity/type via
  athens.types.dispatcher/block-type->protocol + types/card-view - this
  namespace has no entity-type awareness of its own, by design (Board is
  generic; see this namespace's own docstring). group-by-key becomes the
  card-view context's :hide-property hint, so a generic (default) card
  doesn't redundantly list the property its own column already shows."
  [uid group-by-key over?]
  (let [entity-type (reactive/reactive-get-entity-type [:block/uid uid])
        ff          @(rf/subscribe [:feature-flags])
        renderer-k  (dispatcher/block-type->protocol-k entity-type ff)
        renderer    (dispatcher/block-type->protocol renderer-k {})]
    [card-shell/card-shell {:uid uid :over? over?}
     [types/card-view renderer uid {:hide-property group-by-key}]]))


(defn update-card-group!
  "Dragging a card writes `new-value` to its own `group-by-key` property -
  the generic replacement for query/kanban's update-card-container, which
  only ever knew how to write :task/status or :task/assignee."
  [id group-by-key new-value]
  (when group-by-key
    (let [operation-id [:board-move id]]
      (in-flight/run-or-queue-latest!
        operation-id
        (fn []
          (let [complete [[:in-flight/complete operation-id]]]
            (rf/dispatch
              [:graph/update-in [:block/uid id] [group-by-key]
               (fn [db prop-uid]
                 [(if (nil? new-value)
                    (graph-ops/build-block-remove-op db prop-uid)
                    (graph-ops/build-block-save-op db prop-uid new-value))])
               {:on-success complete :on-failure complete}])))))))


(defn- find-container-id
  "Accepts event.active or event.over"
  [e active-or-over]
  (try
    (case active-or-over
      :active (.. e -active -data -current -sortable -containerId)
      :over (.. e -over -data -current -sortable -containerId))
    (catch js/Object _
      (case active-or-over
        :active (.. e -active -id)
        :over (.. e -over -id)))))


(defn DragAndDropBoard
  [_props]
  (let [active-id (r/atom nil)
        over-id   (r/atom nil)]
    (fn [props]
      (let [{:keys [group-by-key columns id->value cards-by-value]} props]
        [:> DragAndDropContext
         {:collisionDetection closestCorners
          :onDragStart (fn [e] (reset! active-id (.. e -active -id)))
          :onDragOver  (fn [e] (reset! over-id (.. e -over -id)))
          :onDragEnd   (fn [e]
                         (let [over-column-id (find-container-id e :over)
                               new-value      (get id->value over-column-id)]
                           (update-card-group! @active-id group-by-key new-value)
                           (reset! active-id nil)
                           (reset! over-id nil)))}
         [:> KanbanBoard
          [:> KanbanSwimlane {:name "All" :bg "background.basement"}
           (doall
             (for [{:keys [id value]} columns]
               (let [cards-here (get cards-by-value value)]
                 [:> Droppable {:key id :id id}
                  (fn [over?]
                    (r/as-element
                      [:> SortableContext {:id id
                                           :items (or (mapv (comp str #(get % ":block/uid")) cards-here) [])
                                           :strategy verticalListSortingStrategy}
                       [:> KanbanColumn {:key id :isOver over?}
                        [:> Flex {:color "foreground.secondary" :gap 2 :px 4 :py 1 :alignItems "center"}
                         ;; value is the raw property string for whatever
                         ;; group-by-key is - a ((block-ref)) for a
                         ;; :task/status-grouped board, a [[page-ref]] for
                         ;; an assignee-grouped one - not plain text.
                         ;; parse-to-text resolves it to a plain label the
                         ;; same way default/view.cljs and
                         ;; right_sidebar/shared.cljs already do for a
                         ;; heading/title context (no uid needed, unlike
                         ;; parse-and-render - this is a label, not
                         ;; clickable rich content).
                         [:> Heading {:fontWeight "medium" :mr "auto" :size "sm"}
                          (or (some-> value parser/parse-to-text) "None")]
                         [:> Text {:fontWeight "medium" :fontSize "sm"} (str (count cards-here))]]
                        (doall
                          (for [card cards-here]
                            (let [card-uid (get card ":block/uid")
                                  over?    (= @over-id card-uid)]
                              ^{:key card-uid} [render-card card-uid group-by-key over?])))]]))])))]
          [:> DragOverlay
           (when @active-id
             [:<> [render-card @active-id group-by-key false]])]]]))))
