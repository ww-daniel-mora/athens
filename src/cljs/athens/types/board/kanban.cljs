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
                                             KanbanSwimlane
                                             KanbanColumn]]
    ["@chakra-ui/react" :refer [Box
                                Heading
                                Flex
                                Text]]
    ["@dnd-kit/core" :refer [closestCorners
                             DragOverlay]]
    ["@dnd-kit/sortable" :refer [SortableContext
                                 horizontalListSortingStrategy
                                 verticalListSortingStrategy]]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.reactive :as reactive]
    [athens.types.board.handlers :as board-handlers]
    [athens.types.board.shared :as shared]
    [athens.types.card-shell :as card-shell]
    [athens.types.core :as types]
    [athens.types.dispatcher :as dispatcher]
    [athens.utils.in-flight :as in-flight]
    [clojure.string :as str]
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


(defn- column-sortable-id
  "The column-drag Sortable needs its OWN id, distinct from the
  card-cross-column Droppable's \"col-N\" id that already exists at the
  same DOM position (one wraps the other) - registering both a Droppable
  and a Sortable under the identical dnd-kit id left collision detection
  ambiguous between them (confirmed live: the dragged column never got a
  live reorder-preview transform, while the unrelated card-drop-target
  tint kept firing on whatever column the cursor passed over instead -
  two different dnd-kit registries, same id, undefined which one won).
  A \"colsort-\" prefix keeps both column-id? below and the collision
  filter in DragAndDropBoard cheap string checks, no new event-data
  plumbing."
  [id]
  (str "colsort-" id))


(defn- column-id?
  [id]
  (str/starts-with? (str id) "colsort-"))


(defn- array-move
  "Same semantics as @dnd-kit/sortable's own JS arrayMove: remove the item
  at `from`, then insert it at index `to` counted against the
  ALREADY-shortened (post-removal) vector - matches what dnd-kit itself
  computes and what a user visually expects when `to` is over.id's index
  in the original vector."
  [v from to]
  (let [item    (nth v from)
        without (into (subvec v 0 from) (subvec v (inc from)))
        to'     (max 0 (min to (count without)))]
    (into (conj (subvec without 0 to') item) (subvec without to'))))


(defn- column-header
  "value is the raw property string for whatever group-by-key is - a
  ((block-ref)) for a :task/status-grouped board, a [[page-ref]] for an
  assignee-grouped one - not plain text."
  [value cards-here draggable?]
  [:> Flex {:color "foreground.secondary" :gap 2 :px 4 :py 1 :alignItems "center"
            :cursor (when draggable? "grab")}
   [:> Heading {:fontWeight "medium" :mr "auto" :size "sm"}
    (or (shared/resolve-property-label value) "None")]
   [:> Text {:fontWeight "medium" :fontSize "sm"} (str (count cards-here))]])


(defn- column-cards
  [cards-here group-by-key over-id]
  (doall
    (for [card cards-here]
      (let [card-uid (get card ":block/uid")
            over?    (= @over-id card-uid)]
        ^{:key card-uid} [render-card card-uid group-by-key over?]))))


(defn- column-drag-collision
  "closestCorners, restricted to just the column-drag Sortable ids while a
  column itself is being dragged. Without this, dnd-kit's collision
  candidates for a column-header drag stay ambiguous between each
  column's card-drop Droppable and its own column-drag Sortable (nearly
  co-located, one wraps the other) - `over` could resolve to either, and
  the horizontal SortableContext's own live reorder-preview transform
  only fires when `over` lands on a member of ITS OWN items list. Card
  drags are unaffected: unrestricted closestCorners, unchanged."
  [args]
  (let [active-id (some-> ^js args .-active .-id str)]
    (if (column-id? active-id)
      (let [filtered (.filter ^js (.-droppableContainers args)
                               (fn [c] (column-id? (str (.-id c)))))]
        (closestCorners (js/Object.assign #js {} args #js {:droppableContainers filtered})))
      (closestCorners args))))


(defn DragAndDropBoard
  [_props]
  (let [active-id (r/atom nil)
        over-id   (r/atom nil)]
    (fn [props]
      (let [{:keys [board-uid group-by-key columns id->value cards-by-value]} props
            real-columns    (vec (remove #(= (:id %) "col-none") columns))
            none-column     (first (filter #(= (:id %) "col-none") columns))
            column-sort-ids (mapv (comp column-sortable-id :id) real-columns)
            dragged-column  (when (column-id? @active-id)
                              (->> real-columns
                                   (filter #(= (column-sortable-id (:id %)) @active-id))
                                   first))]
        [:> DragAndDropContext
         {:collisionDetection column-drag-collision
          :onDragStart (fn [e] (reset! active-id (.. e -active -id)))
          :onDragOver  (fn [e] (reset! over-id (some-> (.. e -over) (.. -id))))
          :onDragEnd   (fn [e]
                         (if (column-id? @active-id)
                           (when @over-id
                             (let [old-idx (.indexOf column-sort-ids @active-id)
                                   new-idx (.indexOf column-sort-ids @over-id)]
                               (when (and (>= old-idx 0) (>= new-idx 0) (not= old-idx new-idx))
                                 (let [values    (mapv :value real-columns)
                                       reordered (array-move values old-idx new-idx)]
                                   (board-handlers/update-board-column-order! board-uid reordered)))))
                           (let [over-column-id (find-container-id e :over)
                                 new-value      (get id->value over-column-id)]
                             (update-card-group! @active-id group-by-key new-value)))
                         (reset! active-id nil)
                         (reset! over-id nil))}
         [:> KanbanBoard
          [:> KanbanSwimlane {:name "All" :bg "background.basement"}
           [:> SortableContext {:id "board-columns"
                                :items column-sort-ids
                                :strategy horizontalListSortingStrategy}
            (doall
              (for [{:keys [id value]} real-columns]
                (let [cards-here (get cards-by-value value)
                      sort-id    (column-sortable-id id)]
                  [:> Droppable {:key id :id id}
                   (fn [over?]
                     (r/as-element
                       [:> SortableContext {:id id
                                            :items (or (mapv (comp str #(get % ":block/uid")) cards-here) [])
                                            :strategy verticalListSortingStrategy}
                        [:> Sortable {:id sort-id :handle (r/as-element (column-header value cards-here true))}
                         (fn [handle-el dragging?]
                           (r/as-element
                             [:> KanbanColumn {:key id
                                               :isOver (and over? (not (column-id? @active-id)))
                                               :style {:opacity (if dragging? 0.4 1)}}
                              handle-el
                              (column-cards cards-here group-by-key over-id)]))]]))])))]
           (when none-column
             (let [{:keys [id value]} none-column
                   cards-here (get cards-by-value value)]
               [:> Droppable {:key id :id id}
                (fn [over?]
                  (r/as-element
                    [:> SortableContext {:id id
                                         :items (or (mapv (comp str #(get % ":block/uid")) cards-here) [])
                                         :strategy verticalListSortingStrategy}
                     [:> KanbanColumn {:key id :isOver (and over? (not (column-id? @active-id)))}
                      (column-header value cards-here false)
                      (column-cards cards-here group-by-key over-id)]]))]))]
          [:> DragOverlay
           (cond
             dragged-column
             (let [{:keys [id value]} dragged-column
                   cards-here (get cards-by-value value)]
               [:> Box {:boxShadow "lg" :borderRadius "md" :opacity 0.95}
                [:> KanbanColumn {:key id}
                 (column-header value cards-here true)
                 (column-cards cards-here group-by-key over-id)]])

             (and @active-id (not (column-id? @active-id)))
             [:<> [render-card @active-id group-by-key false]])]]]))))
