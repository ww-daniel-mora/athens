(ns athens.types.card-shell
  "Shared kanban card shell for /board and /query's kanban view - the
  drag handle, hover/drag-over styling, and open-in-sidebar action every
  card needs regardless of entity type. Per-entity-type title/metadata
  content is dispatched separately via athens.types.core/card-view (see
  athens.types.dispatcher) and passed in as `content`; this namespace has
  no entity-type awareness of its own."
  (:require
    ["/components/DnD/Sortable"      :refer [Sortable]]
    ["/components/Icons/Icons"       :refer [ArrowRightOnBoxIcon]]
    ["/components/Query/KanbanBoard" :refer [KanbanCard]]
    ["@chakra-ui/react"              :refer [ButtonGroup HStack IconButton VStack]]
    [athens.features.right-sidebar.core :as right-sidebar]))


(defn card-shell
  "uid identifies the draggable card itself (the Sortable id). open-uid
  is what the sidebar button opens - defaults to uid, but query's kanban
  passes a different uid (a task can appear as a card under more than one
  parent context; the sidebar should open the underlying task, not this
  particular card instance)."
  [{:keys [uid open-uid over?]} content]
  (let [id    (str uid)
        open! #(right-sidebar/open-item! [:block (or open-uid uid)])]
    [:> Sortable {:id id :key id}
     [:> KanbanCard {:isOver          over?
                     :onOpenInSidebar open!}
      [:> VStack {:gap 0 :align "stretch" :py 1}
       content
       [:> HStack {:justifyContent "flex-end" :fontSize "sm" :color "foreground.secondary"}
        [:> ButtonGroup {:size "xs" :variant "ghost" :colorPalette "subtle"
                         ;; The card root carries the drag listeners
                         ;; (useDragSensors.ts); the button is not a handle.
                         :onMouseDown #(.stopPropagation %)
                         :onTouchStart #(.stopPropagation %)}
         [:> IconButton {:aria-label "Open in right sidebar"
                         :onClick    open!}
          [:> ArrowRightOnBoxIcon]]]]]]]))
