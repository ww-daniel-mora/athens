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
    [re-frame.core                   :as rf]))


(defn card-shell
  "uid identifies the draggable card itself (the Sortable id). open-uid
  is what the sidebar button opens - defaults to uid, but query's kanban
  passes a different uid (a task can appear as a card under more than one
  parent context; the sidebar should open the underlying task, not this
  particular card instance)."
  [{:keys [uid open-uid over?]} content]
  (let [id    (str uid)
        open! #(rf/dispatch [:right-sidebar/open-item [:block/uid (or open-uid uid)]])]
    [:> Sortable {:id id :key id}
     [:> KanbanCard {:isOver          over?
                     :onOpenInSidebar open!}
      [:> VStack {:gap 0 :align "stretch" :py 1}
       content
       [:> HStack {:justifyContent "flex-end" :fontSize "sm" :color "foreground.secondary"}
        [:> ButtonGroup {:size "xs" :variant "ghost" :colorPalette "subtle"
                         ;; Sortable.tsx spreads dnd-kit's drag listeners
                         ;; onto the whole card root, so this button needs
                         ;; to escape them to stay clickable/tappable.
                         ;; :onPointerDown alone covered PointerSensor, but
                         ;; DndContext.tsx also registers a TouchSensor
                         ;; (see its own comment) - Pointer Events and
                         ;; legacy Touch Events are separate, parallel
                         ;; event streams for the same physical touch, so
                         ;; stopping one's propagation does nothing to the
                         ;; other. Without this, TouchSensor's own
                         ;; touchstart listener still saw every tap here as
                         ;; a potential drag start on the card underneath -
                         ;; confirmed live: this button stopped responding
                         ;; to taps once TouchSensor was added.
                         :onPointerDown #(.stopPropagation %)
                         :onTouchStart #(.stopPropagation %)}
         [:> IconButton {:aria-label "Open in right sidebar"
                         :onClick    open!}
          [:> ArrowRightOnBoxIcon]]]]]]]))
