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
    ["/components/Block/Taskbox" :refer [Taskbox]]
    ["@chakra-ui/react"          :refer [Badge Box Flex HStack Text]]
    [athens.parse-renderer          :as parser]
    [athens.reactive                :as reactive]
    [athens.router                  :as router]
    [athens.types.core              :as types]
    [athens.types.dispatcher        :as dispatcher]
    [athens.types.properties.editors :as editors]
    [athens.types.properties.kinds  :as kinds]
    [athens.types.user-types.db     :as types-db]
    [clojure.string                 :as str]
    [reagent.core                   :as r]))


(defn- default-renderer
  [args-map]
  (dispatcher/block-type->protocol :default args-map))


(defn slot-wrapper-id
  [block-uid key]
  (str "typed-slot-" block-uid "-" (js/encodeURIComponent key)))


(defn focus-slot!
  "Focuses the first control inside a slot's wrapper once it has mounted.
  A macrotask, not a same-tick focus: the comboboxes run their own
  blur/close cleanup asynchronously and would otherwise steal focus back
  (same finding as the query sentence's focus-config-step!)."
  [block-uid key]
  (js/setTimeout
    #(some-> (.getElementById js/document (slot-wrapper-id block-uid key))
             (.querySelector "input, select, button")
             .focus)
    0))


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


(defn- type-badge
  [title]
  [:> Badge {:size        "sm"
             :variant     "plain"
             :color       "foreground.secondary"
             :cursor      "pointer"
             :title       (str "Open the " title " type")
             :onClick     #(router/navigate-page title %)}
   title])


(defn metadata-rail
  "One slot per type property. `editing-key` is a ratom holding the key
  whose editor is open, or nil."
  [block-uid title type-props editing-key]
  [:> HStack {:gap 1.5 :flexWrap "wrap" :align "center" :className "typed-rail"}
   [type-badge title]
   (doall
     (for [{:keys [key]} type-props]
       ^{:key key}
       [:> Box {:id        (slot-wrapper-id block-uid key)
                :display   "inline-flex"
                :onKeyDown (fn [e]
                             (when (= "Escape" (.-key e))
                               (.stopPropagation e)
                               (reset! editing-key nil)))}
        (if (= @editing-key key)
          [editors/property-editor {:block-uid  block-uid
                                    :key        key
                                    :placeholder key
                                    :on-commit! #(reset! editing-key nil)}]
          [editors/property-pill {:block-uid block-uid
                                  :key       key
                                  :on-click  (fn [e]
                                               (.stopPropagation e)
                                               (reset! editing-key key)
                                               (focus-slot! block-uid key))}])]))])


(defn typed-outline-el
  [_this _block-data _callbacks]
  (let [editing-key (r/atom nil)
        default     (default-renderer {})]
    (fn [_this block callbacks]
      (let [uid        (:block/uid block)
            title      (types-db/type-title (reactive/reactive-get-entity-type [:block/uid uid]))
            type-props (types-db/type-properties-reactive title)
            checkbox   (checkbox-property type-props)]
        [:> Flex {:direction "column" :gap 0.5 :className "typed-block"}
         [:> HStack {:gap 1 :align "flex-start"}
          (when checkbox
            [:> Box {:pt 0.5} [checkbox-el uid checkbox]])
          [:> Box {:flex "1 1 auto" :minWidth 0}
           (types/outline-view default block callbacks)]]
         [metadata-rail uid title type-props editing-key]]))))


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
