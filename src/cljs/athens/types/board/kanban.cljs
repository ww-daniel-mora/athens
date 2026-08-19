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
    ["/components/DnD/Sortable" :refer [Sortable]]
    ["/components/Query/KanbanBoard" :refer [KanbanBoard
                                             KanbanCard
                                             KanbanSwimlane
                                             KanbanColumn]]
    ["@chakra-ui/react" :refer [IconButton
                                HStack
                                Heading
                                ButtonGroup
                                Flex
                                VStack
                                Text]]
    ["@dnd-kit/core" :refer [closestCorners
                             DragOverlay]]
    ["@dnd-kit/sortable" :refer [SortableContext
                                 verticalListSortingStrategy]]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.reactive :as reactive]
    [athens.types.board.shared :as shared]
    [athens.utils.in-flight :as in-flight]
    [clojure.string :as string]
    [re-frame.core :as rf]
    [reagent.core :as r]))


(defn render-card
  [uid group-by-key over?]
  (let [card  (-> (reactive/get-reactive-block-document [:block/uid uid])
                  shared/block-to-flat-map)
        title (or (get card ":block/string") "Untitled")
        id    (str uid)]
    [:> Sortable {:id id :key id}
     [:> KanbanCard {:isOver over?}
      [:> VStack {:gap 0 :align "stretch" :py 1}
       [:> Text {:fontWeight "medium" :lineHeight "short"} title]
       (for [[k v] (shared/visible-properties card group-by-key)]
         ^{:key k} [:> Text {:fontSize "xs" :color "foreground.secondary"}
                    (str (string/replace k #"^:" "") ": " v)])
       [:> HStack {:justifyContent "flex-end" :fontSize "sm" :color "foreground.secondary"}
        [:> ButtonGroup {:size "xs" :variant "ghost" :colorPalette "subtle"
                         :onPointerDown #(.stopPropagation %)}
         [:> IconButton {:aria-label "Open in right sidebar"
                         :onClick #(rf/dispatch [:right-sidebar/open-item [:block/uid uid]])}
          "→"]]]]]]))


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
                         [:> Heading {:fontWeight "medium" :mr "auto" :size "sm"} (or value "None")]
                         [:> Text {:fontWeight "medium" :fontSize "sm"} (str (count cards-here))]]
                        (doall
                          (for [card cards-here]
                            (let [card-uid (get card ":block/uid")
                                  over?    (= @over-id card-uid)]
                              ^{:key card-uid} [render-card card-uid group-by-key over?])))]]))])))]
          [:> DragOverlay
           (when @active-id
             [:<> [render-card @active-id group-by-key false]])]]]))))
