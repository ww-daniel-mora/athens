(ns athens.views.pages.node-page
  (:require
    ["/components/Block/Anchor" :refer [Anchor]]
    ["/components/Block/Container" :refer [Container]]
    ["/components/Confirmation/Confirmation" :refer [Confirmation]]
    ["/components/Icons/Icons" :refer [CalendarIcon ArrowRightOnBoxIcon ArrowLeftOnBoxIcon EllipsisHorizontalIcon GraphIcon BookmarkIcon BookmarkFillIcon TrashIcon TimeNowIcon TemplateIcon]]
    ["/components/Page/Page" :refer [Page PageHeader PageOverline PageHeaderImage PageBody PageFooter TitleContainer]]
    ["/components/References/References" :refer [PageReferences ReferenceBlock ReferenceGroup]]
    ["@chakra-ui/react" :refer [ButtonGroup Input Field Button Box HStack Portal IconButton Menu MenuItem BreadcrumbRoot BreadcrumbList BreadcrumbItem BreadcrumbLink BreadcrumbSeparator Text VStack]]
    [athens.autosize :as autosize]
    [athens.common-db :as common-db]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.common.logging :as log]
    [athens.db :as db]
    [athens.editing :as editing]
    [athens.editor-elements :as editor-elements]
    [athens.features.find.core :as find]
    [athens.features.graph.core :as graph]
    [athens.features.page-history.core :as page-history]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.lib.dates.core :as dates]
    [athens.parse-renderer :as parse-renderer :refer [parse-and-render]]
    [athens.router :as router]
    [athens.types.properties.schema-view :as property-schema]
    [athens.types.user-types.db :as types-db]
    [athens.types.user-types.handlers :as type-handlers]
    [athens.types.user-types.schema-view :as type-schema]
    [athens.util :refer [get-caret-position recursively-modify-block-for-embed]]
    [athens.views.blocks.core :as blocks]
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [athens.views.loading :as loading]
    [clojure.string :as str]
    [datascript.core :as d]
    [re-frame.core :as rf :refer [dispatch subscribe]]
    [re-frame.db :as rf-db]
    [reagent.core :as r])
  (:import
    (goog.events
      KeyCodes)))


;; Helpers


(defn handle-enter
  [e uid _state children]
  (.. e preventDefault)
  (let [node-page             (.. e -target (closest ".node-page"))
        block-page            (.. e -target (closest ".block-page"))
        {:keys [start value]} (textarea-keydown/destruct-key-down e)]
    (cond
      block-page (editing/split-block! {:uid      uid
                                        :value    value
                                        :index    start
                                        :relation :first})
      node-page (if (empty? children)
                  (editing/add-child! uid)
                  (dispatch [:down uid])))))


(defn handle-page-arrow-key
  [e uid state]
  (let [{:keys [key-code target]} (textarea-keydown/destruct-key-down e)
        start?          (textarea-keydown/block-start? e)
        end?            (textarea-keydown/block-end? e)
        {caret-position :caret-position} @state
        textarea-height (.. target -offsetHeight)
        {:keys [top height]} caret-position
        rows            (js/Math.round (/ textarea-height height))
        row             (js/Math.ceil (/ top height))
        top-row?        (= row 1)
        bottom-row?     (= row rows)
        up?             (= key-code KeyCodes.UP)
        down?           (= key-code KeyCodes.DOWN)
        left?           (= key-code KeyCodes.LEFT)
        right?          (= key-code KeyCodes.RIGHT)]

    (cond
      (or (and up? top-row?)
          (and left? start?)) (do (.. e preventDefault)
                                  (dispatch [:up uid e]))
      (or (and down? bottom-row?)
          (and right? end?)) (do (.. e preventDefault)
                                 (dispatch [:down uid e])))))


(defn handle-key-down
  [e uid state children]
  (let [{:keys [key-code shift]} (textarea-keydown/destruct-key-down e)
        caret-position (get-caret-position (.. e -target))]
    (swap! state assoc :caret-position caret-position)
    (cond
      (textarea-keydown/arrow-key-direction e) (handle-page-arrow-key e uid state)
      (and (not shift) (= key-code KeyCodes.ENTER)) (handle-enter e uid state children))))


(defn auto-inc-untitled
  ([] (auto-inc-untitled nil))
  ([n]
   (if (empty? (d/q '[:find [?e ...]
                      :in $ ?t
                      :where
                      [?e :node/title ?t]]
                    @db/dsdb (str "Untitled" (when n (str "-" n)))))
     (str "Untitled" (when n (str "-" n)))
     (auto-inc-untitled (+ n 1)))))


(defn handle-change
  [e state]
  (let [value (.. e -target -value)]
    (swap! state assoc :title/local value)))


(declare init-state)


(defn handle-blur
  "When textarea blurs and its value is different from initial page title:
   - if no other page exists, rewrite page title and linked refs
   - else page with same title does exists: prompt to merge
     - confirm-fn: delete current page, rewrite linked refs, merge blocks, and navigate to existing page
     - cancel-fn: reset state
  The current blocks will be at the end of the existing page."
  [node state]
  (let [{page-uid :block/uid} node
        {:title/keys [initial
                      local]} @state
        do-nothing?           (= initial local)]
    (log/debug "handle-blur: do-nothing?" do-nothing?
               ", local:" (pr-str local)
               ", page-uid:" page-uid)
    (when-not do-nothing?
      (let [existing-page-uid (common-db/get-page-uid @db/dsdb local)
            merge?            (not (nil?  existing-page-uid))]
        (log/debug "new-page-name:" (pr-str local)
                   ", existing-page-uid:" (pr-str existing-page-uid))
        (if-not merge?
          (dispatch [:page/rename {:page-uid page-uid
                                   :old-name initial
                                   :new-name local
                                   :callback #(swap! state assoc :title/initial local)}])

          (let [cancel-fn  #(swap! state merge init-state)
                confirm-fn (fn []
                             (router/navigate-page local)
                             (dispatch [:page/merge {:from-name initial
                                                     :to-name   local
                                                     :callback  cancel-fn}]))]
            ;; display alert
            ;; NOTE: alert should be global reusable component, not local to node_page
            (swap! state assoc
                   :alert/show true
                   :alert/message (str "\"" local "\"" " already exists. Merge pages?")
                   :alert/confirm-text "Merge"
                   :alert/confirm-fn confirm-fn
                   :alert/cancel-fn cancel-fn)))))))


;; Components

(defn placeholder-block-el
  [parent-uid]
  [:> Container
   [:div.block-body
    [:> Anchor]
    [:> Button {:flex "1 1 100%"
                :py 0
                :height "100%"
                :px 2
                :textAlign "left"
                :gridArea "content"
                :color "foreground.secondary"
                :justifyContent "flex-start"
                :cursor "text"
                :fontWeight "normal"
                :onClick #(editing/add-child! parent-uid)}
     "Type to begin..."]]])


(defn sync-title
  "Ensures :title/initial is synced to node/title.
  Cases:
  - User opens a page for the first time.
  - User navigates from a page to another page.
  - User merges current page with existing page, navigating to existing page."
  [title state]
  (when (not= title (:title/initial @state))
    (swap! state assoc :title/initial title :title/local title)))


(def init-state
  {:menu/show            false
   :title/initial        nil
   :title/local          nil
   :alert/show           nil
   :alert/message        nil
   :alert/confirm-fn     nil
   :alert/cancel-fn      nil
   :alert/confirm-text   nil
   "Linked References"   true
   "Unlinked References" false})


(defn menu-dropdown
  [_node _daily-note?]
  (fn [node daily-note?]
    (let [{:block/keys [uid]
           sidebar :page/sidebar
           title :node/title} node
          ;; Not held over from the first render: the component stays mounted
          ;; from one page to the next.
          contains-item? (right-sidebar/shows? [:page title])]
      [:> (.-Root Menu) {:size "sm"}
       [:> (.-Trigger Menu) {:asChild true}
        [:> IconButton {"aria-label"  "Page menu"
                        :gridArea     "menu"
                        :justifySelf  "flex-end"
                        :size         "sm"
                        :alignSelf    "center"
                        :fontSize     "xs"
                        :color        "foreground.secondary"
                        :bg           "transparent"
                        :borderRadius "full"
                        :css           {"span" {:display "contents"}}}
         [:> EllipsisHorizontalIcon]]]
       [:> Portal
        [:> (.-Positioner Menu)
         [:> (.-Content Menu)
          [:<>
           (if sidebar
             [:> MenuItem {:value "remove-shortcut" :onClick #(dispatch [:left-sidebar/remove-shortcut title])}
              [:> BookmarkFillIcon]
              "Remove Shortcut"]
             [:> MenuItem {:value "add-shortcut" :onClick #(dispatch [:left-sidebar/add-shortcut title])}
              [:> BookmarkIcon]
              [:span "Add Shortcut"]])
           (if (types-db/type-page-reactive? title)
             [:> MenuItem {:value "unmake-type" :onClick #(type-handlers/unmake-type! title)}
              [:> TemplateIcon]
              "Stop being a type"]
             [:> MenuItem {:value "make-type" :onClick #(type-handlers/make-page-a-type! title)}
              [:> TemplateIcon]
              "Make this page a type"])
           [:> MenuItem {:value "show-local-graph" :onClick #(right-sidebar/open-item! [:graph title])}
            [:> GraphIcon]
            "Show Local Graph"]
           [:> MenuItem {:value    "open-in-sidebar"
                         :onClick  #(right-sidebar/open-item! [:page title])
                         :disabled contains-item?}
            [:> ArrowRightOnBoxIcon]
            "Open in Sidebar"]
           [:> MenuItem {:value "page-history"
                         :onClick #(page-history/open! title)}
            [:> TimeNowIcon]
            "Page history"]]
          [:> (.-Separator Menu)]
          [:> MenuItem {:value "delete-page"
                        :onClick (fn []
                                   (right-sidebar/remove-page! title)
                                   ;; if page being deleted is open, navigate to back. A
                                   ;; plain, one-off deref, not rf/subscribe - this onClick
                                   ;; handler only fires later, imperatively, outside any
                                   ;; Reagent render pass - see
                                   ;; athens.views.blocks.textarea-keydown/textarea-key-down's
                                   ;; own docstring for the full reasoning (first fixed
                                   ;; there).
                                   (let [app-db @rf-db/app-db]
                                     (when (or (= (router/current-route-page-title-value app-db) title)
                                               (= (router/current-route-uid-value app-db) uid))
                                       (router/go-back!)))
                                   ;; if daily note, delete page and remove from daily notes, otherwise just delete page
                                   (if daily-note?
                                     (dispatch [:daily-note/delete uid title])
                                     (dispatch [:page/delete title])))}
           [:> TrashIcon]
           "Delete Page"]]]]])))


(defn ref-comp
  [block]
  (let [state           (r/atom {:block     block
                                 :embed-id  (random-uuid)
                                 :parents   (rest (:block/parents block))})
        linked-ref-data {:linked-ref     true
                         :initial-open   true
                         :linked-ref-uid (:block/uid block)
                         :parent-uids    (set (map :block/uid (:block/parents block)))}]
    (fn [_]
      (let [{:keys [block parents embed-id]} @state
            block (graph/block (:block/uid block))]
        [:> VStack {:gap 0
                    :align "stretch"}
         [:> BreadcrumbRoot {:fontSize "sm"
                             :variant "strict"
                             :color "foreground.secondary"}
          [:> BreadcrumbList
           ;; v3's Breadcrumb has no automatic CSS-inserted separator
           ;; between items (unlike some other breadcrumb libraries) -
           ;; BreadcrumbSeparator must be rendered explicitly between each
           ;; BreadcrumbItem, confirmed against
           ;; node_modules/@chakra-ui/react's breadcrumb.js source (the
           ;; theme already styles a 'separator' slot in theme.js, it was
           ;; just never rendered here) - without it, consecutive
           ;; breadcrumb segments run together with no visible boundary at
           ;; all (e.g. "How to Use AthensMarkup Features"). Built with
           ;; map-indexed (not interpose) so each separator gets a stable,
           ;; index-derived key rather than needing a fresh one generated
           ;; on every render.
           (doall
             (mapcat
               (fn [index {:keys [block/uid]}]
                 (cond-> []
                   (pos? index) (conj [:> BreadcrumbSeparator {:key (str "breadcrumb-sep-" uid)}])
                   true (conj [:> BreadcrumbItem {:key (str "breadcrumb-" uid)}
                               [:> BreadcrumbLink
                                {:onClick #(let [new-B (db/get-block [:block/uid uid])
                                                 new-P (drop-last parents)]
                                             (swap! state assoc :block new-B :parents new-P))}
                                [parse-and-render (common-db/breadcrumb-string @db/dsdb uid) uid]]])))
               (range)
               parents))]]
         [:> Box {:class "block-embed"}
          [:f> blocks/block-el
           (recursively-modify-block-for-embed block embed-id)
           linked-ref-data
           {:block-embed? true}]]]))))


(defn- grouped-blocks
  "The blocks that a function of `graph` returns by page. `question` is its name, as for
  `graph/loading?`."
  [question f & args]
  (let [groups (apply f args)]
    [:<>
     (doall
       (for [[group-title group] groups]
         [:> ReferenceGroup {:key (str "group-" group-title)
                             :title group-title
                             :onClickTitle (fn [e]
                                             (let [parsed-title (parse-renderer/parse-title group-title)]
                                               (router/navigate-page parsed-title e)))}
          (doall
            (for [block group]
              [:> ReferenceBlock {:key (str "ref-" (:block/uid block))}
               [ref-comp block]]))]))
     (if (apply graph/loading? question args)
       (into [loading/lines question] args)
       (when (empty? groups)
         [:> Text {:color "foreground.secondary" :py 2} "Nothing here."]))]))


;; A list with more than this starts closed. What is in it is loaded when it opens.
(def ^:private most-to-open 20)


(defn- linked-blocks
  "A list with its number, which is known before the blocks are here."
  [title n & list-of]
  (when (pos? n)
    [:> PageReferences {:count n
                        :title title
                        :defaultIsOpen (<= n most-to-open)}
     (into [grouped-blocks] list-of)]))


(defn linked-ref-el
  [uid]
  (linked-blocks "Linked References" (graph/link-count uid) :links-to graph/links-to uid))


(defn linked-prop-el
  [uid]
  (linked-blocks "Linked Properties" (graph/use-count uid) :uses-of-property graph/uses-of-property uid))


(defn- edited-on
  "The blocks that were edited on the day of a daily note. The server is asked for them
  once, as the graph here has only the last edit of a block. New edits show at once."
  [day-uid]
  (r/with-let [date   (dates/uid-to-date day-uid)
               from   (inst-ms (:inst (dates/get-day date 0)))
               before (inst-ms (:inst (dates/get-day date -1)))
               time   #(.toISOString (js/Date. %))
               also   (r/atom [])
               asker  [::edited-on day-uid]
               _      (find/blocks! asker
                                    {:edited-from (time from) :edited-before (time before)}
                                    {:on-found #(reset! also (mapv :block/uid %))})]
              [grouped-blocks :edited-between graph/edited-between from before @also]
              (finally
                (find/forget! asker))))


(defn edited-on-el
  "Starts closed, as a day can have many. They are looked for when it opens."
  [day-uid]
  [:> PageReferences {:defaultIsOpen false :showIfEmpty true :title "Edited on this day"}
   [edited-on day-uid]])


(defn unlinked-ref-el
  "The blocks that have the title of the page without a link to it. `blocks` is an atom
  with those that are found. They are looked for when the list is opened, and do not
  follow what is written after that."
  [blocks title]
  (let [link! (fn [event these]
                (dispatch event)
                (swap! blocks (partial into [] (remove (set these)))))]
    [:> PageReferences {:defaultIsOpen false
                        :count (count @blocks)
                        :showIfEmpty true
                        :title "Unlinked References"
                        :extras (r/as-element [:> Button {:variant "link"
                                                          :size "sm"
                                                          :flexShrink 0
                                                          :onClick #(link! [:unlinked-references/link (mapv :block/uid @blocks) title] @blocks)}
                                               "Link all"])
                        :onOpen  #(find/blocks! ::unlinked {:mentions title} {:on-found (partial reset! blocks)})
                        :onClose #(find/forget! ::unlinked)}
     (doall
       (for [[group-title group] (sort-by key (group-by (comp :node/title :block/page) @blocks))]
         [:> ReferenceGroup
          {:key (str "group-" group-title)
           :title group-title
           :onClickTitle (fn [e]
                           (let [parsed-title (parse-renderer/parse-title group-title)]
                             (router/navigate-page parsed-title e)))}
          (doall
            (for [{:block/keys [uid page path] :as block} group]
              [:> ReferenceBlock
               {:key (str "ref-" uid)
                :actions (r/as-element [:> Button {:marginTop "1.5em"
                                                   :size "xs"
                                                   :flex "0 0"
                                                   :float "right"
                                                   :variant "link"
                                                   :onClick #(link! [:unlinked-references/link [uid] title] [block])}
                                        "Link"])}
               [ref-comp (assoc block :block/parents (into [page] path))]]))]))]))


;; TODO: where to put page-level link filters?
(defn node-page-el
  "title/initial is the title when a page is first loaded.
  title/local is the value of the textarea.
  We have both, because we want to be able to change the local title without transacting to the db until user confirms.
  Similar to atom-string in blocks. Hacky, but state consistency is hard!"
  [_]
  (let [state         (r/atom init-state)
        unlinked-refs (r/atom [])
        properties-open?  (r/atom false)
        properties-enabled? (subscribe [:feature-flags/enabled? :properties])
        cover-photo-enabled? (subscribe [:feature-flags/enabled? :cover-photo])]
    (fn [node opts]
      (let [{:block/keys [children uid properties] title :node/title}           node
            {:alert/keys [message confirm-fn cancel-fn confirm-text] alert-show :alert/show} @state
            daily-note?                                                         (dates/is-daily-note uid)
            on-daily-notes?                                                     (= :home @(subscribe [:current-route/name]))]

        (sync-title title state)

        [:> Page (merge opts {:class "node-page"})

         [:> Confirmation {:isOpen      alert-show
                           :title       message
                           :confirmText confirm-text
                           :onConfirm   confirm-fn
                           :onClose     cancel-fn}]

         ;; Header
         [:> PageHeader {}

          (when daily-note?
            [:> PageOverline [:> CalendarIcon] "Daily Note"])

          [:> HStack {:justifyContent "space-between" :flexGrow 1 :flexWrap "wrap"}

           [:> TitleContainer {:isEditing @(subscribe [:editing/is-editing uid])}
            ;; Prevent editable textarea if a node/title is a date
            ;; Don't allow title editing from daily notes, right sidebar, or node-page itself.

            (when-not daily-note?
              [autosize/textarea
               {:value       (:title/local @state)
                :enterKeyHint "enter"
                :aria-label  "Page title"
                :id          (editor-elements/editor-id uid)
                :class       (when @(subscribe [:editing/is-editing uid]) "is-editing")
                :on-blur     (fn [_]
                               ;; add title Untitled-n for empty titles
                               (when (empty? (:title/local @state))
                                 (swap! state assoc :title/local (auto-inc-untitled)))
                               (handle-blur node state))
                :on-key-down (fn [e] (handle-key-down e uid state children))
                :on-change   (fn [e] (handle-change e state))}])

            [:> HStack {:width "fit-content" :gridArea "main"}
             ;; empty word break to keep span on full height else it will collapse to 0 height (weird ui)
             (if (str/blank? (:title/local @state))
               [:wbr]
               [parse-and-render (:title/local @state) uid])

             ;; Dropdown
             [menu-dropdown node daily-note?]]]

           [:> ButtonGroup {:size "sm"
                            :colorPalette "subtle"
                            :variant "ghost"}
            (when @properties-enabled?
              [:> Button {:onClick #(swap! properties-open? not)} "Properties"])
            (when on-daily-notes?
              [:> IconButton {:aria-label "Open in Main View"
                              :onClick (fn [e] (router/navigate-page title e))}
               [:> ArrowLeftOnBoxIcon]])
            (when-not (right-sidebar/shows? [:page title])
              [:> IconButton {:aria-label "Open in Right sidebar"
                              :onClick #(right-sidebar/open-item! [:page title])}
               [:> ArrowRightOnBoxIcon]])]]

          (when @properties-open?
            [:> VStack {:align "stretch"}
             [property-schema/property-schema-el title]
             [:> (.-Root Field)
              [:> (.-Label Field) "Header Image URL"]
              [:> Input {:defaultValue (-> properties (get ":header/url") :block/string)
                         :enterKeyHint "done"
                         :onBlur (fn [e]
                                   (dispatch [:graph/update-in [:node/title title] [":header/url"]
                                              (fn [db uid] [(graph-ops/build-block-save-op db uid (.. e -target -value))])]))}]]])


          (when (and @cover-photo-enabled? (-> properties (get ":header/url") :block/string))
            [:> PageHeaderImage {:src (-> properties (get ":header/url") :block/string)}])]

         [:> PageBody {}

          (when (types-db/type-page-reactive? title)
            [type-schema/type-schema-el title])

          (when (and (empty? children) (not (graph/loading? :page title)))
            [placeholder-block-el uid])

          ;; Properties
          [:<>
           (when (and @properties-enabled?
                      (seq properties))
             (for [prop (common-db/sort-block-properties properties)
                   :let  [prop-uid (:block/uid prop)]]
               ^{:key prop-uid}
               [:f> blocks/block-el prop]))]

          ;; Children
          [:<>
           (for [{:block/keys [uid] :as child} children]
             ^{:key uid}
             [:f> blocks/block-el child])]
          [loading/lines :page title]]

         ;; References
         [:> PageFooter
          [:> VStack {:gap 2 :py 4 :align "stretch"}
           [linked-ref-el uid]
           [linked-prop-el uid]
           (when (and daily-note?
                      (not on-daily-notes?))
             ^{:key uid} [edited-on-el uid])
           (when-not on-daily-notes?
             [unlinked-ref-el unlinked-refs title])]]]))))


(defn page
  [title opts]
  (let [node (graph/page title)]
    (graph/load-neighbours! (:block/uid node))
    ;; The key gives every page its own component. Without it a page took over
    ;; the open panels, half-typed fields and menu state of the one before it.
    ^{:key (:block/uid node)}
    [node-page-el node opts]))
