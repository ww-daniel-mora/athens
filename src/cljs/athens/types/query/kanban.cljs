(ns athens.types.query.kanban
  "Views for Athens Tasks"
  (:require
    ["/components/DnD/DndContext" :refer [DragAndDropContext]]
    ["/components/DnD/Droppable" :refer [Droppable]]
    ["/components/Icons/Icons" :refer [PlusIcon]]
    ["/components/Query/KanbanBoard" :refer [KanbanBoard
                                             KanbanSwimlane
                                             KanbanColumn]]
    ["@chakra-ui/react" :refer [IconButton
                                Heading
                                ButtonGroup
                                Flex
                                Text]]
    ["@dnd-kit/core" :refer [closestCorners,
                             DragOverlay,]]
    ["@dnd-kit/sortable" :refer [SortableContext,
                                 verticalListSortingStrategy,]]
    [athens.common-db :as common-db]
    [athens.common-events :as common-events]
    [athens.common-events.bfs :as bfs]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.common.utils :as utils]
    [athens.dates :as dates]
    [athens.db :as db]
    [athens.reactive :as reactive]
    [athens.types.card-shell :as card-shell]
    [athens.types.core :as types]
    [athens.types.dispatcher :as dispatcher]
    [athens.utils.in-flight :as in-flight]
    [re-frame.core :as rf]
    [reagent.core :as r]))


(defn context-to-block-properties
  [context]
  (apply hash-map
         (->> context
              (map (fn [[k v]]
                     [k #:block{:string v
                                :uid    (utils/gen-block-uid)}]))
              flatten)))


(defn new-card
  "new-card needs to know the context of where it was pressed. For example, pressing it in a given column and swimlane
  would pass along those properties to the new card. Filter conditions would also be passed along. It doesn't matter if
  inherited properties are passed throughu group, subgroup, or filters. It just matters that they are true, and the view should be derived properly.

  context == {:task/status 'todo'
              :task/project '[[Project: ASD]]'"
  [context f-special query-uid]
  (let [context             (js->clj context)
        new-block-props     (context-to-block-properties context)
        parent-of-new-block (if (= f-special "On this page")
                              {:block/uid query-uid}
                              {:page/title (-> (dates/get-day) :title)})
        position            (merge {:relation :last} parent-of-new-block)
        evt                 (->> (bfs/internal-representation->atomic-ops
                                   @athens.db/dsdb
                                   [#:block{:uid        (utils/gen-block-uid)
                                            :string     ""
                                            :properties (merge {":entity/type" #:block{:string "[[athens/task]]"
                                                                                       :uid    (utils/gen-block-uid)}
                                                                ":task/title" #:block{:string "Untitled task"
                                                                                      :uid    (utils/gen-block-uid)}}
                                                               new-block-props)}]
                                   position)
                                 (composite/make-consequence-op {:op/type :new-type})
                                 common-events/build-atomic-event)]
    (re-frame.core/dispatch [:resolve-transact-forward evt])))


;; UPDATE


(defn update-card-container
  "Dragging a card can change its swimlane (:task/assignee), its column
  (:task/status), or both at once (a diagonal drag). Both changes are one
  :task/move-card semantic event built from one db snapshot, so no observer
  can see a card in a half-moved state and no caller has to infer ordering
  from render timing. Rapid moves for the same card are serialized and
  coalesced to the latest destination; they cannot interleave or silently
  discard the user's final drag."
  [id active-container-context over-container-context]
  (let [{active-swimlane-id :swimlane-id active-column-id :column-id} active-container-context
        {over-swimlane-id :swimlane-id over-column-id :column-id} over-container-context
        diff-column?   (not= active-column-id over-column-id)
        diff-swimlane? (not= active-swimlane-id over-swimlane-id)
        nil-swimlane?  (= over-swimlane-id "None")
        nil-column?    (= over-column-id "None")
        new-column     (str "((" over-column-id "))")
        updates        (cond-> []
                         diff-swimlane?
                         (conj [[:block/uid id] [":task/assignee"]
                                (fn [db prop-uid]
                                  [(if nil-swimlane?
                                     (graph-ops/build-block-remove-op db prop-uid)
                                     (graph-ops/build-block-save-op db prop-uid over-swimlane-id))])])
                         diff-column?
                         (conj [[:block/uid id] [":task/status"]
                                (fn [db prop-uid]
                                  [(if nil-column?
                                     (graph-ops/build-block-remove-op db prop-uid)
                                     (graph-ops/build-block-save-op db prop-uid new-column))])]))]
    (when (seq updates)
      (let [operation-id [:task-move id]]
        (in-flight/run-or-queue-latest!
          operation-id
          (fn []
            (let [complete [[:in-flight/complete operation-id]]]
              (rf/dispatch
                [:graph/transact
                 :task/move-card
                 (fn [db]
                   (mapcat (fn [[eid ks f]]
                             (let [[prop-uid path-ops] (graph-ops/build-path db eid ks)]
                               (concat path-ops (f db prop-uid))))
                           updates))
                 {:on-success complete
                  :on-failure complete}]))))))))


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


(defn- get-container-context
  [container-id]
  (let [swimlane-id (-> (re-find #"swimlane-(@?\w+)" container-id) second)
        column-id   (-> (re-find #"column-(\w+)" container-id) second)]
    {:swimlane-id swimlane-id
     :column-id column-id}))


(defn render-card
  "Card content is dispatched per :entity/type via
  athens.types.dispatcher/block-type->protocol + types/card-view - this
  namespace has no entity-type-specific rendering of its own anymore
  (previously duplicated athens.types.tasks.view's TaskSurface/pill
  composition directly; now shares the one real implementation there).
  open-uid stays parent-uid, not uid - unchanged from before this
  consolidation: a task can appear as a card under more than one project,
  so the sidebar opens the underlying task via its parent, not this
  particular card instance (see the TODO below about a card's own id)."
  [uid over?]
  (let [entity-type (reactive/reactive-get-entity-type [:block/uid uid])
        ff          @(rf/subscribe [:feature-flags])
        renderer-k  (dispatcher/block-type->protocol-k entity-type ff)
        renderer    (dispatcher/block-type->protocol renderer-k {})
        parent-uid  (:block/uid (common-db/get-parent @db/dsdb [:block/uid uid]))]
    ;; TODO: figure out how to give unique id when one card can show up multiple times on a query, e.g. a card that belongs to multiple projects
    ;; could use swimlane and column data for uniqueness
    [card-shell/card-shell {:uid uid :open-uid parent-uid :over? over?}
     [types/card-view renderer uid {}]]))


(defn- humanize-group-by
  "\":task/status\" -&gt; \"Status\", \":create/auth\" -&gt; \"Author\" - just
  enough to turn one of GROUP_BY_OPTIONS' raw keyword-like strings
  (view.cljs) into a real board-heading word, replacing the literal
  \"TODO: Create title handler for queries\" string that used to render
  here unconditionally."
  [group-by]
  (case group-by
    ":create/auth" "Author"
    (some-> group-by
            (clojure.string/replace #"^:[a-z]+/" "")
            (clojure.string/replace "-" " ")
            clojure.string/capitalize)))


(defn DragAndDropKanbanBoard
  [_props]
  (let [active-id (r/atom nil)
        over-id   (r/atom nil)]
    (fn [props]
      (let [{:keys [query-uid f-special boardData all-possible-group-by-columns groupBy subgroupBy]} props]
        [:> DragAndDropContext {:collisionDetection closestCorners
                                :onDragStart (fn [e]
                                               (reset! active-id (.. e -active -id)))
                                :onDragOver  (fn [e]
                                               (reset! over-id (.. e -over -id)))
                                :onDragEnd   (fn [e]
                                               ;; TODO: should context metadata be stored at the card level or the container level?
                                               (let [over-container           (find-container-id e :over)
                                                     active-container         (find-container-id e :active)
                                                     over-container-context   (get-container-context over-container)
                                                     active-container-context (get-container-context active-container)]
                                                 (update-card-container @active-id active-container-context over-container-context)
                                                 (reset! active-id nil)
                                                 (reset! over-id nil)))}

         [:> KanbanBoard
          [:> Heading {:size "md"} (str "Grouped by " (humanize-group-by groupBy))]
          (doall
            (for [swimlanes boardData]
              (let [[swimlane-id swimlane-columns] swimlanes
                    nil-swimlane-id? (nil? swimlane-id)
                    ;; TODO: doesn't handle empty assignee well, or values that are not expected
                    swimlane-id      (if swimlane-id swimlane-id "None")
                    swimlane-key     (if nil-swimlane-id? "None" swimlane-id)]

                [:> KanbanSwimlane {:name swimlane-key
                                    :key swimlane-key
                                    :bg "background.basement"}
                 (doall
                   (for [possible-group-by-column all-possible-group-by-columns]
                     (let [{:block/keys [string uid]} possible-group-by-column
                           cards-from-a-column (if (= string "None")
                                                 (get swimlane-columns nil)
                                                 (get swimlane-columns uid))
                           ;; context-object assumes group-by is always status, because of the uid stuff
                           context-object      (cond-> {}
                                                 (and (= groupBy ":task/status")
                                                      (not (nil? uid))) (assoc groupBy (str "((" uid "))"))
                                                 (not nil-swimlane-id?) (assoc subgroupBy (str "[[" swimlane-id "]]")))
                           column-id           (if uid uid "None")
                           column-id           (str "swimlane-" swimlane-id "-column-" column-id)]

                       [:> Droppable {:key column-id :id column-id}
                        (fn [over?]
                          (r/as-element
                            [:> SortableContext {:id column-id
                                                 :items (or cards-from-a-column [])
                                                 :strategy verticalListSortingStrategy}
                             [:> KanbanColumn {:key column-id
                                               :isOver over?}
                              [:> Flex {:color "foreground.secondary"
                                        :gap 2
                                        :px 4
                                        :py 1
                                        :alignItems "center"}
                               [:> Heading {:fontWeight "medium"
                                            :mr "auto"
                                            :size "sm"}
                                string]
                               [:> Text {:fontWeight "medium"
                                         :fontSize "sm"}
                                (str (count cards-from-a-column))]
                               [:> ButtonGroup {:size "sm"
                                                :variant "ghost"}
                                [:> IconButton {:onClick #(new-card context-object f-special query-uid)
                                                :aria-label "Add card"}
                                 [:> PlusIcon]]]]
                              (doall
                                (for [card cards-from-a-column]
                                  (let [card-uid (get card ":block/uid")
                                        over?    (= @over-id card-uid)]
                                    ^{:key card-uid} [render-card card-uid over?])))]]))])))])))

          [:> DragOverlay
           (when @active-id
             [:<>
              ;; [:h1 @over-id]
              [render-card @active-id]])]]]))))


#_(defn update-status
    [id new-status]
    (rf/dispatch [:graph/update-in [:block/uid id] [":task/status"]
                  (fn [db prop-uid]
                    [(graph-ops/build-block-save-op db prop-uid new-status)])]))


;; All commented out for when we modify kanban columns
#_(defn new-kanban-column
    "This creates a new block/child at the property/values key, but the kanban board doesn't trigger a re-render because it isn't aware of property/values yet."
    [group-by-id]
    (rf/dispatch [:graph/update-in [:node/title group-by-id] [":property/values"]
                  (fn [db prop-uid]
                    [(graph-ops/build-block-new-op db (utils/gen-block-uid) {:block/uid prop-uid :relation :last})])]))


#_(defn update-many-properties
    [db key value new-value]
    (->> (common-db/get-instances-of-key-value db key value)
         (map #(get-in % [key :block/uid]))
         (map (fn [uid]
                (graph-ops/build-block-save-op db uid new-value)))))


#_(defn update-kanban-column
    "Update the property page that is the source of values for a property.
  Also update all the blocks that are using that property."
    [property-key property-value new-value]
    (rf/dispatch [:graph/update-in [:node/title property-key] [":property/values"]
                  (fn [db prop-uid]
                    (let [{:block/keys [children]} (common-db/get-block-document db [:block/uid prop-uid])
                          update-uid (->> children
                                          (map (fn [{:block/keys [string uid]}] [string uid]))
                                          (filter #(= (first %) property-value))
                                          (first)
                                          second)
                          ;; update all blocks that match key:value to key:new-value
                          update-ops (update-many-properties db property-key property-value new-value)]

                      (vec (concat [(graph-ops/build-block-save-op db update-uid new-value)]
                                   update-ops))))]))
