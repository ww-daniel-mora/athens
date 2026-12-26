(ns athens.types.user-types.view
  "Renderer for blocks whose :entity/type is a user-defined type
  (ADR-0008). The block's own text is its title and is edited by the
  ordinary block editor (athens.types.default.view), so typing, refs,
  Enter and Backspace behave like any block. Under it, a metadata rail
  shows one slot per type property, in type order, read live from the
  type page: a filled pill, or a dashed pill named after the property.
  Clicking a pill swaps it for that property's kind editor.

  When the type has a choice property with a complete value, a checkbox
  before the title toggles that property between complete and the first
  other value."
  (:require
    ["/components/Block/Taskbox"     :refer [Taskbox]]
    ["/components/Madlibs/FieldSlot" :refer [FieldSlot]]
    ["@chakra-ui/react"              :refer [Badge Box Button Flex HStack Text]]
    [athens.editing                 :as editing]
    [athens.madlibs.stepper         :as stepper]
    [athens.parse-renderer          :as parser]
    [athens.reactive                :as reactive]
    [athens.router                  :as router]
    [athens.screen :as screen]
    [athens.types.core              :as types]
    [athens.types.dispatcher        :as dispatcher]
    [athens.types.properties.editors :as editors]
    [athens.types.properties.kinds  :as kinds]
    [athens.types.query.handlers    :as query-handlers]
    [athens.types.user-types.creation :as creation]
    [athens.types.user-types.db     :as types-db]
    [clojure.string                 :as str]
    [re-frame.core                  :as rf]
    [reagent.core                   :as r]))


(defn- default-renderer
  [args-map]
  (dispatcher/block-type->protocol :default args-map))


(defn slot-wrapper-id
  [block-uid key]
  (str "typed-slot-" block-uid "-" (js/encodeURIComponent key)))


(defn- hold-keyboard!
  "iOS Safari only opens the on-screen keyboard for a focus() made
  synchronously inside the tap's own handler, and a slot's editor doesn't
  exist until the next render. So the tap focuses an off-screen proxy
  input right away (raising the keyboard), and focus-slot! then moves
  focus to the real editor, which keeps the keyboard up. Harmless with a
  hardware keyboard."
  []
  (let [proxy (or (.getElementById js/document "typed-focus-proxy")
                (let [el (.createElement js/document "input")]
                  (set! (.-id el) "typed-focus-proxy")
                  (.setAttribute el "aria-hidden" "true")
                  (.setAttribute el "tabindex" "-1")
                  (set! (.. el -style -cssText)
                        "position:fixed;top:0;left:-9999px;width:1px;height:1px;opacity:0;font-size:16px;")
                  (.appendChild (.-body js/document) el)
                  el))]
    (.focus proxy)))


(defn focus-slot!
  "Opens the editor of a slot that the state already says is open, and focuses
  its first control. It renders at once, so that the next key pressed goes to
  the slot."
  [block-uid key]
  (r/flush)
  (some-> (.getElementById js/document (slot-wrapper-id block-uid key))
          (.querySelector "input, select, button")
          .focus))


(defn checkbox-property
  "The first choice property of the type that has a complete value, with
  its choices - or nil."
  [type-props]
  (some (fn [{:keys [key]}]
          (when (= "choice" (kinds/property-kind-reactive key))
            (let [choices (kinds/choice-values-reactive key)]
              (when (kinds/complete-uid choices)
                {:key key :choices choices}))))
        type-props))


(defn- toggle-complete!
  "Flips a checkbox property between its complete value and the first
  other value."
  [block-uid {:keys [key choices]}]
  (let [current  (kinds/choice-uid (editors/raw-value-now block-uid key))
        done-uid (kinds/complete-uid choices)
        not-done (or (some #(when-not (:complete? %) (:uid %)) choices) done-uid)]
    (editors/save-property! block-uid key (kinds/choice-ref (if (= current done-uid) not-done done-uid)))))


(defn- checkbox-el
  [block-uid {:keys [key choices]}]
  (let [raw        (editors/raw-value block-uid key)
        label      (or (kinds/display-value "choice" raw choices) "")
        done       (some #(when (:complete? %) %) choices)
        not-done   (or (some #(when-not (:complete? %) %) choices) done)
        label->uid (into {} (map (juxt :label :uid)) choices)]
    [:> Taskbox {:status          label
                 :options         (mapv :label choices)
                 :showStatusMenu  true
                 :completeValue   (:label done)
                 :incompleteValue (:label not-done)
                 :onClick         #(.stopPropagation %)
                 :onChange        #(when-let [uid (label->uid %)]
                                     (editors/save-property! block-uid key (kinds/choice-ref uid)))}]))


(defn block-checkbox
  "The checkbox for a typed block `uid`, or nil when its type has none -
  for compact listings such as pinned queries in the sidebar."
  [uid]
  (let [title (types-db/type-title (reactive/reactive-get-entity-type [:block/uid uid]))]
    (when-let [checkbox (and title (checkbox-property (types-db/type-properties-reactive title)))]
      [checkbox-el uid checkbox])))


(defn- type-badge
  [title]
  [:> Badge {:size        "sm"
             :variant     "plain"
             :color       "foreground.secondary"
             :cursor      "pointer"
             :title       (str "Open the " title " type")
             :onClick     #(router/navigate-page title %)}
   title])


(defn- slot
  "One rail slot: the property's editor when `editing?`, otherwise its pill."
  [{:keys [block-uid key editing? active? on-open! on-commit! on-escape!]}]
  [:> Box {:display   "inline-flex"
           :onKeyDown (fn [e]
                        (when (and on-escape! (= "Escape" (.-key e)))
                          (.stopPropagation e)
                          (on-escape!)))}
   [:> FieldSlot {:id     (slot-wrapper-id block-uid key)
                  :active (boolean active?)}
    (if editing?
      [editors/property-editor {:block-uid   block-uid
                                :key         key
                                :placeholder key
                                :on-commit!  on-commit!}]
      [editors/property-pill {:block-uid block-uid
                              :key       key
                              :on-click  (fn [e]
                                           (.stopPropagation e)
                                           (on-open!))}])]])


(defn- browse-rail
  "Outside creation: every slot is a pill; clicking one opens its editor
  in place. `editing-key` is a ratom holding the open slot's key."
  [block-uid title type-props editing-key]
  [:> HStack {:gap 1.5 :flexWrap "wrap" :align "center" :className "typed-rail"}
   [type-badge title]
   (doall
     (for [{:keys [key]} type-props]
       ^{:key key}
       [slot {:block-uid  block-uid
              :key        key
              :editing?   (= @editing-key key)
              :on-open!   (fn []
                            (hold-keyboard!)
                            (reset! editing-key key)
                            (focus-slot! block-uid key))
              :on-commit! #(reset! editing-key nil)
              :on-escape! #(reset! editing-key nil)}]))])


(defn- creating-rail
  "During creation: the slot at the current step is open, the rest are
  pills. Tab/Shift+Tab/Enter/Backspace follow the shared mad-libs
  contract (athens.madlibs.stepper/keyboard-driver); Escape ends
  creation, leaving the remaining slots empty. Shift+Tab or Backspace
  past the first slot returns to the title."
  [block-uid title type-props steps step-idx]
  (let [flow-id         (creation/flow-id block-uid)
        coarse-pointer? (screen/coarse-pointer?)
        on-finish       [[:typed.creation/finish! block-uid]]
        focus-current!  #(when-let [idx @(rf/subscribe [:madlibs.step/current flow-id])]
                           (focus-slot! block-uid (nth steps idx)))
        back-to-title!  (fn []
                          (rf/dispatch-sync [:madlibs.step/set! flow-id nil])
                          (rf/dispatch [:editing/uid block-uid]))
        ;; On a touch screen, committing a value is the advance gesture
        ;; (doc/adr/0028-mobile-responsive-web.md, Rule 2); with a
        ;; keyboard, Tab advances.
        ;; Not left to the step event after the last step: the events that it sends
        ;; in turn run after the tap, too late to keep the keyboard.
        finish!         (fn []
                          (hold-keyboard!)
                          (rf/dispatch-sync [:typed.creation/finish! block-uid])
                          ;; Removes the slot's editor at once: a combobox left
                          ;; in the page takes the focus back a frame later.
                          (r/flush))
        advance!        #(when coarse-pointer?
                           (if (= step-idx (dec (count steps)))
                             (finish!)
                             (do (hold-keyboard!)
                                 (rf/dispatch-sync [:madlibs.step/advance! flow-id {:steps steps :on-finish on-finish}])
                                 (focus-current!))))
        driver          (stepper/keyboard-driver
                          {:flow-id                flow-id
                           :steps                  steps
                           :on-finish              on-finish
                           :on-cancel              [[:madlibs.step/set! flow-id nil] [:editing/uid block-uid]]
                           :on-step-change         focus-current!
                           :on-backspace-try-clear (stepper/clear-from-fields
                                                     (into {}
                                                           (map (fn [k]
                                                                  [k {:value   (not-empty (editors/raw-value block-uid k))
                                                                      :default nil
                                                                      :clear!  #(query-handlers/clear-namespaced-property! "" block-uid k)}]))
                                                           steps))
                           :on-backspace-exhausted back-to-title!})
        current-key     (some->> step-idx (nth steps))]
    [:> HStack {:gap 1.5 :flexWrap "wrap" :align "center" :className "typed-rail"
                :onKeyDown (fn [e]
                             (cond
                               (= "Escape" (.-key e))
                               (do (.preventDefault e) (.stopPropagation e)
                                   (some-> js/document.activeElement .blur)
                                   (rf/dispatch [:typed.creation/end! block-uid])
                                   (rf/dispatch [:editing/uid nil]))

                               ;; On a touch screen Enter commits and moves on
                               ;; (doc/adr/0028, Rule 2). An editor that commits
                               ;; on Enter has done both and prevented the
                               ;; default; the driver's Enter would finish.
                               (and coarse-pointer? (= "Enter" (.-key e)))
                               (when-not (.-defaultPrevented e)
                                 (.preventDefault e)
                                 (advance!))

                               :else
                               (driver e)))}
     [type-badge title]
     (doall
       (for [{:keys [key]} type-props]
         ^{:key key}
         [slot {:block-uid  block-uid
                :key        key
                :editing?   (= key current-key)
                :active?    (= key current-key)
                :on-open!   (fn []
                              (when-let [idx (first (keep-indexed #(when (= %2 key) %1) steps))]
                                (hold-keyboard!)
                                (rf/dispatch-sync [:madlibs.step/set! flow-id idx])
                                (focus-slot! block-uid key)))
                :on-commit! advance!}]))
     ;; A keyboard finishes with Enter. A finger needs a control for it.
     (when coarse-pointer?
       [:> Button {:size    "xs"
                   :variant "ghost"
                   :onClick (fn [e]
                              (.stopPropagation e)
                              (finish!))}
        "Done"])]))


(defn- creation-callbacks
  "Title hooks while the block is in creation mode: Tab enters the first
  slot (or finishes when the type asks nothing), Escape and Enter finish
  - Enter then also does what Enter always does."
  [block-uid steps]
  (let [flow-id (creation/flow-id block-uid)]
    {:tab-handler   (fn [_uid _embed-id {:keys [shift]}]
                      (when-not shift
                        (if (seq steps)
                          (do (rf/dispatch-sync [:madlibs.step/set! flow-id 0])
                              (focus-slot! block-uid (first steps)))
                          (rf/dispatch [:typed.creation/finish! block-uid]))))
     :esc-handler   (fn [_e _uid]
                      (rf/dispatch [:typed.creation/end! block-uid])
                      (rf/dispatch [:editing/uid nil]))
     :enter-handler (fn [uid d-key-down]
                      (rf/dispatch-sync [:typed.creation/end! block-uid])
                      (editing/enter! uid d-key-down))}))


(defn- backspace-handler
  "Backspace at the start of the title: an empty title deletes the block
  (when it has no real children); a non-empty one does nothing - merging
  a typed block into its neighbour would carry its property blocks along."
  [block-uid]
  (fn [_uid value]
    (when (str/blank? value)
      (rf/dispatch [:typed.creation/end! block-uid])
      (query-handlers/delete-block-via-backspace! :type/backspace-delete block-uid))))


(defn typed-outline-el
  [_this _block-data _callbacks]
  (let [editing-key (r/atom nil)
        default     (default-renderer {})]
    (fn [_this block callbacks]
      (let [uid        (:block/uid block)
            title      (types-db/type-title (reactive/reactive-get-entity-type [:block/uid uid]))
            type-props (types-db/type-properties-reactive title)
            steps      (types-db/creation-keys type-props)
            creating?  @(rf/subscribe [:typed.creation/creating? uid])
            step-idx   (when creating? @(rf/subscribe [:madlibs.step/current (creation/flow-id uid)]))
            checkbox   (checkbox-property type-props)
            callbacks  (cond-> (assoc callbacks :backspace-handler (backspace-handler uid))
                         ;; Cmd+Enter toggles the checkbox, like it cycles
                         ;; TODO markup on a plain block.
                         checkbox  (assoc :cmd-enter-handler (fn [_uid _d] (toggle-complete! uid checkbox)))
                         creating? (merge (creation-callbacks uid steps)))]
        [:> Flex {:direction "column" :gap 0.5 :className "typed-block"}
         [:> HStack {:gap 1 :align "flex-start"}
          (when checkbox
            [:> Box {:pt 0.5} [checkbox-el uid checkbox]])
          [:> Box {:flex "1 1 auto" :minWidth 0}
           (types/outline-view default block callbacks)]]
         (if creating?
           [creating-rail uid title type-props steps step-idx]
           [browse-rail uid title type-props editing-key])]))))


(defn- card-view-el
  "Query-board card: title plus every filled slot as a pill, skipping the
  board's own group-by property (the column already says it)."
  [uid {:keys [hide-property]}]
  (let [block      (reactive/get-reactive-block-document [:block/uid uid])
        title      (types-db/type-title (reactive/reactive-get-entity-type [:block/uid uid]))
        type-props (types-db/type-properties-reactive title)
        string     (:block/string block)]
    [:<>
     [:> Text {:fontWeight "medium" :lineHeight "short"}
      (if (str/blank? string) "Untitled" [parser/parse-and-render string uid])]
     [:> HStack {:gap 1 :flexWrap "wrap"}
      (doall
        (for [{:keys [key]} type-props
              :when (and (not= key hide-property)
                         (not (str/blank? (editors/raw-value uid key))))]
          ^{:key key}
          [editors/property-pill {:block-uid uid :key key}]))]]))


(defrecord TypedView
  [linked-ref-data]

  types/BlockTypeProtocol

  (text-view
    [_this block-data attr]
    (types/text-view (default-renderer {}) block-data attr))


  (inline-ref-view
    [_this block attr ref-uid uid callbacks with-breadcrumb?]
    (types/inline-ref-view (default-renderer {:linked-ref-data linked-ref-data})
                           block attr ref-uid uid callbacks with-breadcrumb?))


  (outline-view
    [this block-data callbacks]
    [typed-outline-el this block-data callbacks])


  (supported-transclusion-scopes
    [_this]
    #{:embed})


  (transclusion-view
    [_this block-el block-uid callback transclusion-scope]
    (types/transclusion-view (default-renderer {}) block-el block-uid callback transclusion-scope))


  (zoomed-in-view
    [_this block-data callbacks]
    (types/zoomed-in-view (default-renderer {}) block-data callbacks))


  (supported-breadcrumb-styles
    [_this]
    #{:string})


  (breadcrumbs-view
    [_this _block-data _callbacks _breadcrumb-style])


  (card-view
    [_this uid context]
    [card-view-el uid context]))


(defmethod dispatcher/block-type->protocol :athens/typed [_k args-map]
  (TypedView. (:linked-ref-data args-map)))
