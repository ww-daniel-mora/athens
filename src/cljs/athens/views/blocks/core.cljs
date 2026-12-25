(ns athens.views.blocks.core
  (:require
    ["/components/App/ContextMenuContext"      :refer [ContextMenuContext]]
    ["/components/Block/Anchor"                :refer [Anchor]]
    ["/components/Block/Container"             :refer [Container]]
    ["/components/Block/PropertyName"          :refer [PropertyName]]
    ["/components/Block/Reactions"             :refer [Reactions]]
    ["/components/Block/Toggle"                :refer [Toggle]]
    ["/components/Comments/CommentChip"        :refer [CommentChip]]
    ["/components/Comments/CommentsRail"       :refer [CommentsRailPortal]]
    ["/components/Icons/Icons"                 :refer [ArrowRightOnBoxIcon
                                                       BlockEmbedIcon
                                                       BookmarkFillIcon
                                                       BookmarkIcon
                                                       ChatBubbleIcon
                                                       ExpandIcon
                                                       TemplateIcon
                                                       TextIcon
                                                       TrashIcon]]
    ["/components/Page/Page"                   :refer [Page
                                                       PageHeader
                                                       PageBody
                                                       PageFooter
                                                       TitleContainer]]
    ["/components/References/References"       :refer [PageReferences
                                                       ReferenceBlock
                                                       ReferenceGroup]]
    ["@chakra-ui/react"                        :refer [Box
                                                       BreadcrumbRoot
                                                       BreadcrumbItem
                                                       BreadcrumbLink
                                                       ListRoot
                                                       ListItem
                                                       Button
                                                       HStack
                                                       MenuSeparator
                                                       MenuItemGroup
                                                       MenuItemGroupLabel
                                                       MenuItem
                                                       VStack]]
    ["react"                                   :as react]
    ["react-intersection-observer"             :refer [useInView]]
    [athens.common-db                          :as common-db]
    [athens.common.logging                     :as log]
    [athens.db                                 :as db]
    [athens.events.dragging                    :as drag.events]
    [athens.events.inline-refs                 :as inline-refs.events]
    [athens.events.linked-refs                 :as linked-ref.events]
    [athens.events.selection                   :as select-events]
    [athens.features.notifications.core        :as notifications]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.parse-renderer                     :as parse-renderer]
    [athens.reactive                           :as reactive]
    [athens.router                             :as router]
    [athens.self-hosted.presence.views         :as presence]
    [athens.subs.dragging                      :as drag.subs]
    [athens.subs.inline-refs                   :as inline-refs.subs]
    [athens.subs.linked-refs                   :as linked-ref.subs]
    [athens.subs.selection                     :as select-subs]
    [athens.time-controls                      :as time-controls]
    ;; need to require it for multimethod participation
    [athens.types.core                         :as types]
    ;; need to require it for multimethod participation
    [athens.types.default.view]
    [athens.types.dispatcher                   :as block-type-dispatcher]
    [athens.types.query.handlers               :as query-handlers]
    [athens.types.query.view]
    [athens.types.user-types.db                :as types-db]
    [athens.types.user-types.handlers          :as type-handlers]
    ;; need to require it for multimethod participation
    [athens.types.user-types.view]
    [athens.util                               :as util]
    [athens.views.blocks.bullet                :as block-bullet]
    [athens.views.blocks.context-menu          :as ctx-menu]
    [athens.views.blocks.drop-area-indicator   :as drop-area-indicator]
    [athens.views.blocks.reactions             :as block-reaction]
    [athens.views.comments.core                :as comments]
    [athens.views.comments.inline              :as inline-comments]
    [athens.views.comments.rail                :as comments-rail]
    [com.rpl.specter                           :as s]
    [re-frame.core                             :as rf]
    [re-frame.db                               :as rf-db]
    [reagent.core                              :as r]))


;; Components


(defn block-drag-over
  "If block or ancestor has CSS is-dragging class, do not show drop indicator; do not allow block to drop onto itself.
  If above midpoint, show drop indicator above block.
  If no children and over X pixels from the left, show child drop indicator.
  If below midpoint, show drop indicator below."
  [e block]
  (.. e preventDefault)
  (.. e stopPropagation)
  ;; A plain, one-off deref, not rf/subscribe - block-drag-over is wired
  ;; as a single imperative :onDragOver handler prop, never a Reagent
  ;; render pass, so there's no reaction for subscribe to attach to. See
  ;; athens.views.blocks.textarea-keydown/textarea-key-down's own
  ;; docstring for the full reasoning (first fixed there).
  (let [app-db               @rf-db/app-db
        {:block/keys [children
                      uid
                      open]} block
        closest-container    (.. e -target (closest ".block-container"))
        {:keys [x y]}        (util/mouse-offset e closest-container)
        middle-y             (util/vertical-center closest-container)
        dragging?            (.. e -target (closest ".is-dragging"))
        is-selected?         (select-subs/selected?-value app-db uid)
        target               (cond
                               dragging?           nil
                               is-selected?        nil
                               (or (neg? y)
                                   (< y middle-y)) :before
                               (and (< middle-y y)
                                    (> 50 x))      :after
                               (or (not open)
                                   (and (empty? children)
                                        (< 50 x))) :first)
        prev-target          (drag.subs/drag-target-value app-db uid)]
    (when (and target
               (not= prev-target target))
      (rf/dispatch [::drag.events/set-drag-target! uid target]))))


(defn block-drag-leave
  "When mouse leaves block, remove any drop area indicator.
  Ignore if target-uid and related-uid are the same — user went over a child component and we don't want flicker."
  [e block]
  (.. e preventDefault)
  (.. e stopPropagation)
  (let [{target-uid :block/uid} block
        related-uid (util/get-dataset-uid (.. e -relatedTarget))]
    (when-not (= related-uid target-uid)
      (rf/dispatch [::drag.events/cleanup! target-uid]))))


(defn drop-bullet
  "Terminology :
    - source-uid        : The block which is being dropped.
    - target-uid        : The block on which source is being dropped.
    - drag-target       : Represents where the block is being dragged. It can be `:first` meaning
                          dragged as a child, `:before` meaning the source block is dropped above the
                          target block, `:after` meaning the source block is dropped below the target block.
    - action-allowed    : There can be 2 types of actions.
        - `link` action : When a block is DnD by dragging a bullet while
                         `shift` key is pressed to create a block link.
        - `move` action : When a block is DnD to other part of Athens page. "

  [source-uid target-uid drag-target action-allowed]
  (let [move-action? (= action-allowed "move")
        event         [(if move-action?
                         :block/move
                         :block/link)
                       {:source-uid source-uid
                        :target-uid target-uid
                        :target-rel drag-target}]]
    (log/debug "drop-bullet" (pr-str {:source-uid     source-uid
                                      :target-uid     target-uid
                                      :drag-target    drag-target
                                      :action-allowed action-allowed
                                      :event          event}))
    (rf/dispatch event)))


(defn drop-bullet-multi
  "
  Terminology :
    - source-uids       : Uids of the blocks which are being dropped
    - target-uid        : Uid of the block on which source is being dropped"
  [source-uids target-uid drag-target]
  (let [source-uids          (mapv (comp first db/uid-and-embed-id) source-uids)
        target-uid           (first (db/uid-and-embed-id target-uid))
        event                (if (= drag-target :first)
                               [:drop-multi/child {:source-uids source-uids
                                                   :target-uid  target-uid}]
                               [:drop-multi/sibling {:source-uids source-uids
                                                     :target-uid  target-uid
                                                     :drag-target drag-target}])]
    (rf/dispatch [::select-events/clear])
    (rf/dispatch event)))


(defn block-drop
  "Handle dom drop events, read more about drop events at:
  : https://developer.mozilla.org/en-US/docs/Web/API/HTML_Drag_and_Drop_API#Define_a_drop_zone"

  [e block]
  (.. e stopPropagation)
  ;; Plain deref, not rf/subscribe - see block-drag-over above.
  (let [app-db                  @rf-db/app-db
        {target-uid :block/uid} block
        [target-uid _]          (db/uid-and-embed-id target-uid)
        drag-target             (drag.subs/drag-target-value app-db target-uid)
        source-uid              (.. e -dataTransfer (getData "text/plain"))
        effect-allowed          (.. e -dataTransfer -effectAllowed)
        items                   (array-seq (.. e -dataTransfer -items))
        item                    (first items)
        datatype                (.. item -type)
        valid-text-drop         (and (not (nil? drag-target))
                                     (not= source-uid target-uid)
                                     (or (= effect-allowed "link")
                                         (= effect-allowed "move")))
        selected-items          (select-subs/items-value app-db)]

    (cond
      (re-find #"text/plain" datatype) (when valid-text-drop
                                         (if (empty? selected-items)
                                           (drop-bullet source-uid target-uid drag-target effect-allowed)
                                           (drop-bullet-multi selected-items target-uid drag-target))))

    (rf/dispatch [:mouse-down/unset])
    (rf/dispatch [::drag.events/cleanup! target-uid])))


(defn- block-open-toggle!
  [block-uid open]
  (rf/dispatch [:block/open {:block-uid block-uid
                             :open?     open}]))


(defn block-refs-count-el
  [count click-fn active?]
  [:> Button {:gridArea "refs"
              :size "xs"
              :height "var(--control-height)"
              :variant "ghost"
              :colorPalette "subtle"
              :alignSelf "flex-start"
              :zIndex 10
              :visibility (if (pos? count) "visible" "hidden")
              :data-active (when active? true)
              :onClick (fn [e]
                         (.. e stopPropagation)
                         (click-fn e))}
   count])


(defn ref-comp
  [block-el block]
  (let [orig-uid            (:block/uid block)
        has-children?       (-> block :block/children boolean)
        parents             (cond-> (:block/parents block)
                              ;; If the ref has children, move it to breadcrumbs and show children.
                              has-children? (conj block))
        state-reset         {:block    block
                             :embed-id (random-uuid)
                             :open?    true
                             :parents  parents
                             :focus?   (not has-children?)}
        linked-ref-data     {:linked-ref     true
                             :initial-open   false
                             :linked-ref-uid (:block/uid block)
                             :parent-uids    (set (map :block/uid (:block/parents block)))}
        inline-ref-open?    (rf/subscribe [::inline-refs.subs/state-open? orig-uid])
        inline-ref-focus?   (rf/subscribe [::inline-refs.subs/state-focus? orig-uid])
        inline-ref-block    (rf/subscribe [::inline-refs.subs/state-block orig-uid])
        inline-ref-parents  (rf/subscribe [::inline-refs.subs/state-parents orig-uid])
        inline-ref-embed-id (rf/subscribe [::inline-refs.subs/state-embed-id orig-uid])]
    ;; Reset state on parent each time the component is created.
    ;; To clear state, open/close the inline refs.
    (rf/dispatch [::inline-refs.events/set-state! orig-uid state-reset])
    (fn [_ _]
      (let [block (reactive/get-reactive-block-document (:db/id @inline-ref-block))]
        [:<>
         [:> HStack {:lineHeight "1"}
          [:> Toggle {:isOpen   @inline-ref-open?
                      :on-click (fn [e]
                                  (.. e stopPropagation)
                                  (rf/dispatch [::inline-refs.events/toggle-state-open! orig-uid]))}]

          [:> BreadcrumbRoot {:fontSize "xs" :color "foreground.secondary"}
           (doall
             (for [{:keys [block/uid] :as breadcrumb-block}
                   (if (or @inline-ref-open?
                           (not @inline-ref-focus?))
                     @inline-ref-parents
                     (conj @inline-ref-parents block))]
               [:> BreadcrumbItem {:key (str "breadcrumb-" uid)}
                [:> BreadcrumbLink {:onClick (fn [e]
                                               (let [new-B (db/get-block [:block/uid uid])
                                                     new-P (concat
                                                             (take-while (fn [b] (not= (:block/uid b) uid)) @inline-ref-parents)
                                                             [breadcrumb-block])]
                                                 (.. e stopPropagation)
                                                 (rf/dispatch [::inline-refs.events/set-block! orig-uid new-B])
                                                 (rf/dispatch [::inline-refs.events/set-parents! orig-uid new-P])
                                                 (rf/dispatch [::inline-refs.events/set-focus! orig-uid false])))}
                 [parse-renderer/parse-and-render (common-db/breadcrumb-string @db/dsdb uid) uid]]]))]]

         (when @inline-ref-open?
           (if @inline-ref-focus?

             ;; Display the single child block only when focusing.
             ;; This is the default behaviour for a ref without children, for brevity.
             [:div.block-embed {:fontSize "0.7em"}
              [:f> block-el
               (util/recursively-modify-block-for-embed block @inline-ref-embed-id)
               linked-ref-data
               {:block-embed? true}]]


             ;; Otherwise display children of the parent directly.
             (for [child (:block/children block)]
               [:<> {:key (:block/uid child)}
                [:f> block-el
                 (util/recursively-modify-block-for-embed child @inline-ref-embed-id)
                 linked-ref-data
                 {:block-embed? true}]])))]))))


(defn is-event-target-current-block-and-not-child
  [e block-uid]
  ;; If the closest block container to the target has the given block, return true.
  (let [target-el (.-target e)
        closest-block-container (or (.closest target-el ".block-container") nil)
        closest-block-uid (if closest-block-container (.. closest-block-container -dataset -uid) nil)]
    (= closest-block-uid block-uid)))


(defn inline-linked-refs-el
  [block-el uid]
  (let [refs (reactive/get-reactive-linked-references [:block/uid uid])]
    (when (not-empty refs)
      [:> VStack {:as "aside"
                  :align "stretch"
                  :gap 3
                  :key "Inline Linked References"
                  :zIndex 2
                  :ml 8
                  :pl 4
                  :p2 2
                  :borderRadius "md"
                  :background "background.basement"}
       (doall
         (for [[group-title group] refs]
           [:> ReferenceGroup {:title group-title
                               :key (str "group-" group-title)}
            (doall
              (for [block' group]
                [:> ReferenceBlock {:key (str "ref-" (:block/uid block'))}
                 [ref-comp block-el block']]))]))])))


(defn block-debug-properties
  [sanitized-block]
  (let [{:block/keys [uid refs id order open?]} sanitized-block]
    [:> ListRoot
     [:> ListItem "uid: " uid]
     [:> ListItem "db/id " id]
     [:> ListItem "order " order]
     [:> ListItem "open?: " open?]
     [:> ListItem "refs: " (count refs)]]))


(defn block-menu
  [selected-items uid block-type uid-sanitized-block comments-enabled? block-o reactions-enabled? user-id show-debug-details?]
  [:> MenuItemGroup
   [:> MenuItemGroupLabel "Block"]
   (when (< (count @selected-items) 2)
     [:> MenuItem {:value    "open-block"
                   :onClick  (fn [e]
                               (router/navigate-uid uid e))}
      [:> ExpandIcon]
      "Open block"])
   [:> MenuItem {:value    "open-in-right-sidebar"
                 :onClick  (fn [_]
                             (right-sidebar/open-item! [:block uid]))}
    [:> ArrowRightOnBoxIcon]
    "Open in right sidebar"]
   (when (= block-type query-handlers/entity-type)
     (let [pinned? (= "true" (-> block-o :block/properties (get (str query-handlers/prefix "pinned")) :block/string))]
       [:> MenuItem {:value   (if pinned? "unpin-query" "pin-query")
                     :onClick #(query-handlers/set-pinned! uid (not pinned?))}
        [:> (if pinned? BookmarkFillIcon BookmarkIcon)]
        (if pinned? "Unpin from sidebar" "Pin to sidebar")]))
   ;; A query block has no text to empty with Backspace on a touch screen,
   ;; so the menu is its way out.
   (when (and (= block-type query-handlers/entity-type)
              (empty? (:block/children block-o)))
     [:> MenuItem {:value   "delete-query"
                   :onClick #(query-handlers/delete-block! :query/menu-delete uid)}
      [:> TrashIcon]
      "Delete query"])
   (when (and (nil? block-type)
              (seq (type-handlers/type-candidate-keys (:block/properties block-o))))
     [:> MenuItem {:value   "make-type"
                   :onClick #(rf/dispatch [:user-types/prompt-type-name uid])}
      [:> TemplateIcon]
      "Make a type from these properties"])
   [:> MenuItem {:value    "copy-block-ref"
                 :onClick  #(ctx-menu/handle-copy-refs nil uid)}
    [:> BlockEmbedIcon]
    (if (> (count @selected-items) 1)
      "Copy selected block refs"
      "Copy block ref")]
   [:> MenuItem {:value    "copy-unformatted-text"
                 :onClick  #(ctx-menu/handle-copy-unformatted uid)}
    [:> TextIcon]
    "Copy unformatted text"]
   (when comments-enabled?
     [:> MenuItem {:value    "add-comment"
                   :onClick  #(ctx-menu/handle-click-comment % uid)}
      [:> ChatBubbleIcon]
      "Add comment"])
   (when reactions-enabled?
     [:<>
      [:> MenuSeparator]
      [block-reaction/reactions-menu-list uid user-id]])
   ;; There used to be an "Archive" item here, shown when the block being
   ;; right-clicked was itself a raw notification block. It was only ever
   ;; reachable because notification blocks leaked into the outline as
   ;; ordinary content (see notifications/internal-property?); now that
   ;; the inbox is hidden, no notification block renders as a block at
   ;; all, so the item could never appear. Archiving lives in the
   ;; notification popover, where the notification is actually shown.
   (when show-debug-details?
     [block-debug-properties uid-sanitized-block])])


(def CONTAINER_CONTEXT_MENU_FILTERED_TAGS
  #js ["A" "BUTTON" "INPUT" "TEXTAREA" "LABEL" "VIDEO" "EMBED" "IFRAME" "IMG"])


(defn block-el
  "Two checks dec to make sure block is open or not: children exist and :block/open bool"
  ([block]
   [:f> block-el block {:linked-ref false} {}])
  ([block linked-ref-data]
   [:f> block-el block linked-ref-data {}])
  ([block linked-ref-data _opts]
   (let [[block-uid _embed-id]    (-> block :block/uid common-db/uid-and-embed-id)
         {:keys [initial-open
                 parent-uids
                 linked-ref]} linked-ref-data
         ident                    [:block/uid block-uid]
         is-hovered-not-child?    (r/atom false)
         !container-ref           (clojure.core/atom nil)
         !anchor-ref              (clojure.core/atom nil)
         linked-ref-open?         (rf/subscribe [::linked-ref.subs/open? block-uid])
         editing?                 (rf/subscribe [:editing/is-editing block-uid])
         dragging?                (rf/subscribe [::drag.subs/dragging? block-uid])
         drag-target              (rf/subscribe [::drag.subs/drag-target block-uid])
         selected?                (rf/subscribe [::select-subs/selected? block-uid])
         selected-items           (rf/subscribe [::select-subs/items])
         feature-flags            (rf/subscribe [:feature-flags])
         current-user             (rf/subscribe [:auth/current-user])
         show-comments?           (rf/subscribe [:comment/show-comments?])
         show-textarea?           (rf/subscribe [:comment/show-editor? block-uid])
         inline-refs-open?        (rf/subscribe [::inline-refs.subs/open? block-uid])
         enable-properties?       (rf/subscribe [:feature-flags/enabled? :properties])
         on-block-mount           (fn []
                                    (rf/dispatch [::linked-ref.events/set-open! block-uid (or (false? linked-ref) initial-open)])
                                    (rf/dispatch [::inline-refs.events/set-open! block-uid false]))
         on-unmount-block         (fn []
                                    (rf/dispatch [::linked-ref.events/cleanup! block-uid])
                                    (rf/dispatch [::inline-refs.events/cleanup! block-uid]))]

     (fn block-core-render
       [block linked-ref-data opts]
       (let [block-o                (reactive/get-reactive-block-document ident)
             {:block/keys [uid
                           open
                           children
                           key
                           properties
                           _refs]}  (merge block block-o)
             block-type             (reactive/reactive-get-entity-type [:block/uid block-uid])
             children-uids          (set (map :block/uid children))
             children?              (seq children-uids)
             container-ref-ref      #js {:current @!container-ref}
             anchor-ref-ref         #js {:current @!anchor-ref}
             comments-enabled?      (:comments @feature-flags)
             reactions-enabled?     (:reactions @feature-flags)
             uid-sanitized-block    (s/transform
                                      (util/specter-recursive-path #(contains? % :block/uid))
                                      (fn [{:block/keys [original-uid uid] :as block}]
                                        (assoc block :block/uid (or original-uid uid)))
                                      block)
             ;; Reactions' own identity, not comments'/presence's - see
             ;; reactions.cljs's permission-model comment. Accounts are
             ;; mandatory, so :auth/current-user is always populated by
             ;; the time any block renders.
             user-id                (:user/uid @current-user)
             reactions              (and reactions-enabled?
                                         (block-reaction/props->reactions properties))
             ff             @(rf/subscribe [:feature-flags])
             renderer-k     (block-type-dispatcher/block-type->protocol-k block-type ff)
             renderer       (block-type-dispatcher/block-type->protocol renderer-k {:linked-ref-data linked-ref-data})
             typed-slot-keys (if (= renderer-k :athens/typed)
                               (into #{types-db/entity-type-key}
                                     (map :key)
                                     (types-db/type-properties-reactive (types-db/type-title block-type)))
                               #{})
             context-menu   (react/useContext ContextMenuContext)
             has-menu-open? (.getIsMenuOpen context-menu container-ref-ref)
             show-debug-details? (util/re-frame-10x-open?)
             menu-component #(r/as-element [block-menu selected-items uid block-type uid-sanitized-block comments-enabled? block-o reactions-enabled? user-id show-debug-details?])
             [ref in-view?] (useInView {:delay 250})
             _              (react/useEffect (fn []
                                               (on-block-mount)
                                               on-unmount-block)
                                             #js [])]

         #_(log/debug "block open render: block-o:" (pr-str (:block/open block-o))
                      "block:" (pr-str (:block/open block))
                      "merge:" (pr-str (:block/open (merge block-o block))))

         [:> Container {:isActive          has-menu-open?
                        :isHoveredNotChild @is-hovered-not-child?
                        :isOpen            open
                        :isEditing         @editing?
                        :isSelected        @selected?
                        :hasChildren       (seq children)
                        :uid               uid
                        :ref               (fn [el] (reset! !container-ref el))
                        :childrenUids      children-uids
                        :isDragging        (and @dragging? (not @selected?))
                        :onMouseOver (fn [e]
                                       (reset! is-hovered-not-child? (is-event-target-current-block-and-not-child e uid)))
                        :onMouseLeave (fn [_] (reset! is-hovered-not-child? false))
                        :onDragOver   (fn [e]
                                        (block-drag-over e block))
                        :onDragLeave  (fn [e]
                                        (block-drag-leave e block))
                        :onDrop       (fn [e]
                                        (block-drop e block))
                        :onContextMenu (fn [e]
                                         (if
                                           (.includes CONTAINER_CONTEXT_MENU_FILTERED_TAGS (.-tagName (.-target e)))
                                           (.preventDefault e)
                                           (.addToContextMenu context-menu
                                                              #js {:ref container-ref-ref
                                                                   :event e
                                                                   :component menu-component
                                                                   :key "block"})))
                        :css        (merge {} (time-controls/block-styles block-o))}
          (when (= @drag-target :before) [drop-area-indicator/drop-area-indicator {:placement "above"}])

          [:<>
           ^{:key (str "block-body-" uid)}
           [:div.block-body {:ref ref}
            (when (and children?
                       (or (seq children)
                           (seq properties)))
              (when in-view?
                [:> Toggle {:isOpen  (if (or (and (true? linked-ref) @linked-ref-open?)
                                             (and (false? linked-ref) open))
                                       true
                                       false)
                            :onClick (fn [e]
                                       (.. e stopPropagation)
                                       (if (true? linked-ref)
                                         (rf/dispatch [::linked-ref.events/toggle-open! uid])
                                         (block-open-toggle! uid (not open))))}]))

            (when key
              [:> PropertyName {:name          (:node/title key)
                                :onClick       (fn [e]
                                                 (router/navigate-page (:node/title key) e))
                                :on-drag-start (fn [e]
                                                 (block-bullet/bullet-drag-start e uid))
                                :on-drag-end   (fn [e]
                                                 (block-bullet/bullet-drag-end e uid))}])

            [:> Anchor {:isClosedWithChildren   (when (and (seq children)
                                                           (or (and (true? linked-ref) (not @linked-ref-open?))
                                                               (and (false? linked-ref) (not open))))
                                                  "closed-with-children")
                        :draggable true
                        :ref (fn [el] (reset! !anchor-ref el))
                        :onContextMenu (fn [e]
                                         (.addToContextMenu context-menu
                                                            #js {:ref container-ref-ref
                                                                 :event e
                                                                 :anchorEl anchor-ref-ref
                                                                 :component menu-component
                                                                 :key "block"}))
                        :onClick (fn [e]
                                   (.addToContextMenu context-menu
                                                      #js {:ref container-ref-ref
                                                           :event e
                                                           :anchorEl anchor-ref-ref
                                                           :component menu-component
                                                           :key "block"}))
                        :onDoubleClick (fn [e]
                                         (.onCloseMenu context-menu)
                                         (router/navigate-uid uid e))
                        :onDragStart          (fn [e]
                                                (block-bullet/bullet-drag-start e uid))
                        :onDragEnd            (fn [e]
                                                (block-bullet/bullet-drag-end e uid))}]

            ;; `BlockTypeProtocol` dispatch placement
            [:> Box {:gridArea "content" :overflow "hidden"}
             ^{:key renderer-k}
             [types/outline-view renderer block {:show-edit? is-hovered-not-child?}]]

            ;; The permanent marker that this block carries discussion.
            ;; Deliberately NOT gated on @show-comments?: that preference
            ;; governs whether the conversation is displayed, not whether
            ;; the fact of one is knowable. Hiding comments used to make a
            ;; block with an active thread completely indistinguishable
            ;; from one without - no count, no dot, no trace - which is
            ;; invisible state, against the design language's own
            ;; "visible state, quiet chrome" principle.
            (when-let [summary (and comments-enabled?
                                    (comments/block-comment-summary properties))]
              [:> CommentChip {:count          (:count summary)
                               :participants   (clj->js (:participants summary))
                               :hasUnresolved  (:unresolved? summary)
                               :onOpen         #(rf/dispatch [:comment/reveal-threads uid])}])

            (when (and in-view? reactions-enabled? reactions)
              [:> Reactions {:reactions        (clj->js reactions)
                             :currentUser      user-id
                             :onToggleReaction (partial block-reaction/toggle-reaction [:block/uid uid])}])

            ;; threads read off the already-reactive `properties` map
            ;; destructured above (comments/threads-from-properties)
            ;; instead of a fresh @db/dsdb snapshot read - see that
            ;; function's own docstring. Visibility goes through one
            ;; shared predicate so this and the zoomed block page below
            ;; can't drift apart again (they previously disagreed: the
            ;; outline suppressed even an open composer while the zoomed
            ;; page did not).
            ;; One conversation, two possible homes. The block always
            ;; owns it - a thread exists exactly while its block is
            ;; rendered - and the rail is reached by portal rather than
            ;; by the rail enumerating threads itself (which would mount
            ;; every conversation in the graph; see CommentsRail.tsx).
            (let [threads (comments/threads-from-properties properties)]
              (when (comments/show-panel? @show-comments? @show-textarea? threads)
                (if (comments-rail/active?)
                  [:> CommentsRailPortal {:anchorUid uid}
                   [inline-comments/inline-comments-panel uid threads]]
                  [inline-comments/inline-comments-panel uid threads])))

            (when (and in-view?
                       (> (count _refs) 0)
                       (not= :block-embed? opts))
              [block-refs-count-el
               (count _refs)
               (fn [e]
                 (if (.. e -shiftKey)
                   (right-sidebar/open-item! [:block uid])
                   (rf/dispatch [::inline-refs.events/toggle-open! uid])))
               @inline-refs-open?])

            (when in-view?
              [presence/inline-presence-el uid])]


           ;; Inline refs
           ^{:key (str "inline-refs-" uid)}
           (when (and in-view?
                      (> (count _refs) 0)
                      (not= :block-embed? opts)
                      @inline-refs-open?)
             [inline-linked-refs-el block-el uid])

           ;; Properties
           ^{:key (str "properties-" uid)}
           (when (and @enable-properties?
                      (or (and (true? linked-ref) @linked-ref-open?)
                          (and (false? linked-ref) open)))
             (for [prop  (->> (common-db/sort-block-properties properties)
                              (remove #(-> % :block/key :node/title notifications/internal-property?))
                              ;; A typed block's own slots are shown in its
                              ;; metadata rail, not again as child blocks.
                              (remove #(-> % :block/key :node/title typed-slot-keys)))
                   :let  [prop-uid (:block/uid prop)]]
               ^{:key prop-uid}
               [:f> block-el prop
                (assoc linked-ref-data :initial-open (contains? parent-uids prop-uid))
                opts]))

           ;; Children
           ^{:key (str "children-" uid)}
           (when (and (seq children)
                      (or (and (true? linked-ref) @linked-ref-open?)
                          (and (false? linked-ref) open)))
             (for [child children
                   :let  [child-uid (:block/uid child)]]
               ^{:key child-uid}
               [:f> block-el child
                (assoc linked-ref-data :initial-open (contains? parent-uids child-uid))
                opts]))]

          (when (= @drag-target :first) [drop-area-indicator/drop-area-indicator {:placement "below" :child? true}])
          (when (= @drag-target :after) [drop-area-indicator/drop-area-indicator {:placement "below"}])])))))


;; Block page


(defn breadcrumb-handle-click
  "If block is in main, navigate to page. If in right sidebar, replace right sidebar item."
  [e uid breadcrumb-uid breadcrumb-node-title]
  (let [right-sidebar? (right-sidebar/inside? (.-target e))]
    (if right-sidebar?
      (right-sidebar/replace-item! [:block uid] (if breadcrumb-node-title
                                                  [:page breadcrumb-node-title]
                                                  [:block breadcrumb-uid]))
      (router/navigate-uid breadcrumb-uid e))))


(defn linked-refs-el
  [id]
  (let [linked-refs (reactive/get-reactive-linked-references id)]
    (when (seq linked-refs)
      [:> PageReferences {:title "Linked References"
                          :count (count linked-refs)}
       (doall
         (for [[group-title group] linked-refs]
           [:> ReferenceGroup {:key (str "group-" group-title)
                               :title group-title
                               :onClickTitle (fn [_e]
                                               (let [parsed-title (parse-renderer/parse-title group-title)]
                                                 (router/navigate-page parsed-title)))}
            (doall
              (for [block group]
                [:> ReferenceBlock {:key (str "ref-" (:block/uid block))}
                 [ref-comp block]]))]))])))


(defn parents-el
  [uid id]
  (let [parents (reactive/get-reactive-parents-recursively id)]
    [:> BreadcrumbRoot {:gridArea "breadcrumb" :opacity 0.75}
     (doall
       (for [{breadcrumb-uid :block/uid breadcrumb-node-title :node/title} parents]
         ^{:key breadcrumb-uid}
         [:> BreadcrumbItem {:key (str "breadcrumb-" breadcrumb-uid)}
          [:> BreadcrumbLink {:onClick #(breadcrumb-handle-click % uid breadcrumb-uid breadcrumb-node-title)}
           [:span {:style {:pointer-events "none"}}
            [parse-renderer/parse-and-render (common-db/breadcrumb-string @db/dsdb breadcrumb-uid)]]]]))]))


(defn block-page-el
  [block opts]
  (let [state                          (r/atom {:string/local    nil
                                                :string/previous nil})
        uid                            (:block/uid block)
        show-comments?                 (rf/subscribe [:comment/show-comments?])
        show-textarea?                 (rf/subscribe [:comment/show-editor? uid])
        is-editing?                    (rf/subscribe [:editing/is-editing uid])
        properties-enabled?            (rf/subscribe [:feature-flags/enabled? :properties])]

    (fn [block]
      (let [{:block/keys [string
                          children
                          uid
                          properties]
             :db/keys [id]}            block
            ;; Read off the already-reactive `properties` (see
            ;; comments/threads-from-properties' own docstring) instead
            ;; of a fresh @db/dsdb snapshot read.
            threads                    (comments/threads-from-properties properties)
            block-type                 (reactive/reactive-get-entity-type [:block/uid uid])
            ff                         @(rf/subscribe [:feature-flags])
            renderer-k                 (block-type-dispatcher/block-type->protocol-k block-type ff)
            renderer                   (block-type-dispatcher/block-type->protocol renderer-k {})]

        (when (not= string (:string/previous @state))
          (swap! state assoc :string/previous string :string/local string))

        [:> Page (merge opts {:class "block-page"})

         ;; Header
         [:> PageHeader

          ;; Parent Context
          [parents-el uid id]
          [:> TitleContainer {:isEditing @is-editing?
                              :onClick (fn [e]
                                         (.. e preventDefault)
                                         (if (.. e -shiftKey)
                                           (router/navigate-uid uid e)
                                           (rf/dispatch-sync [:editing/uid uid])))}
           ^{:key (str renderer-k uid)}
           [types/zoomed-in-view renderer block {}]]]

         ;; Same shared predicate as the outline call site - see
         ;; comments/show-panel? for why these two must not spell it out
         ;; separately.
         [:> PageBody
          (when (comments/show-panel? @show-comments? @show-textarea? threads)
            ^{:key uid}
            (if (comments-rail/active?)
              [:> CommentsRailPortal {:anchorUid uid}
               [inline-comments/inline-comments-panel uid threads]]
              [inline-comments/inline-comments-panel uid threads]))

          ;; Properties
          (when (and @properties-enabled?
                     (seq properties))
            (for [prop (common-db/sort-block-properties properties)
                  :let  [prop-uid (:block/uid prop)]]
              ^{:key prop-uid}
              [:f> block-el prop]))


          ;; Children
          (for [child children]
            (let [{:block/keys [uid]} child]
              ^{:key uid} [:f> block-el child]))]

         ;; Refs
         [:> PageFooter
          [linked-refs-el id]]]))))


(defn page
  [ident opts]
  (let [block (reactive/get-reactive-block-document ident)]
    ;; A component per block, as for pages in node-page: this one's
    ;; subscriptions and draft belong to the block it was made for.
    ^{:key (:block/uid block)}
    [block-page-el block opts]))
