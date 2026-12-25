(ns athens.types.query.view
  "Views for the query block. Nothing here is hardcoded to one entity
  type or a fixed property schema: the entity-type picker is populated
  from whatever :entity/type values exist in the graph right now
  (reactive/get-reactive-distinct-values), and the group-by picker plus
  every rendered column/property is computed client-side from whatever
  properties the current result set actually has. See
  docs/adr/0008-user-defined-types-and-one-query-block.md."
  (:require
    ["/components/Block/EnumPicker" :refer [EnumPicker]]
    ["/components/Block/PropertyDatePicker" :refer [PropertyDatePicker]]
    ["/components/Icons/Icons"      :refer [XmarkIcon]]
    ["/components/Madlibs/FieldSlot"    :refer [FieldSlot]]
    ["/components/Madlibs/Sentence"     :refer [Sentence]]
    ["@chakra-ui/react" :refer [Box
                                Button
                                Flex
                                Grid
                                Heading
                                HStack
                                IconButton
                                Input
                                Text
                                VStack]]
    [athens.madlibs.stepper :as stepper]
    [athens.parse-renderer :as parser]
    [athens.reactive :as reactive]
    [athens.types.core :as types]
    [athens.types.dispatcher :as dispatcher]
    [athens.types.properties.editors :as editors]
    [athens.types.properties.kinds :as kinds]
    [athens.types.query.handlers :as handlers]
    [athens.types.query.kanban :refer [DragAndDropBoard]]
    [athens.types.query.run :as run]
    [athens.types.query.shared :as shared]
    [athens.types.user-types.db :as types-db]
    [athens.types.user-types.view :as typed-view]
    [clojure.string :as string]
    [re-frame.core :as rf]
    [reagent.core :as r]))


;; CONSTANTS


(def LAYOUTS
  ["table" "board" "list"])


(def SORT_DIRECTIONS
  ["asc" "desc"])


(def DEFAULT-PROPS
  "Only genuinely nullable properties. Layout/sort-by/sort-direction are
  written as real properties at creation
  (athens.types.query.handlers/convert-block-to-query!), so the config
  sentence never shows a value nobody picked. There is no default
  entity type: the picker is populated from the graph, and
  invalid-query? surfaces an explicit prompt instead of an empty render."
  {":entity/type"            handlers/entity-type
   "athens/query/select"     nil
   "athens/query/group/by"   nil})


(def get* (shared/property-getter handlers/prefix))


;; Helpers


(defn update-query-property
  [uid key new-value]
  (shared/update-namespaced-property handlers/prefix uid key new-value))


(defn order-children
  [children]
  (->> (sort-by :block/order children)))


(defn get-query-props
  "Parses a query block's properties (children and nested properties
  included) into a flat map, merged over DEFAULT-PROPS."
  [properties]
  (->> properties
       (reduce-kv
         (fn [acc k {:block/keys [children string] nested-properties :block/properties :as _v}]
           (assoc acc k (cond
                          (and (seq children) (not (string/blank? string))) {:key string :values (order-children children)}
                          (seq children) (order-children children)
                          nested-properties (reduce-kv (fn [acc k v]
                                                         (assoc acc k (:block/string v)))
                                                       {}
                                                       nested-properties)
                          :else string)))
         {})
       (merge DEFAULT-PROPS)))


(defn- sort-dir-fn
  [sort-direction]
  (if (= sort-direction "asc")
    compare
    (comp - compare)))


(defn sort-data
  [query-data sort-key sort-direction]
  (->> query-data
       (sort-by #(get % sort-key)
                (sort-dir-fn sort-direction))))


(defn group-by-options
  "Every property key present anywhere in the live result set, computed
  client-side from data already fetched for the query - the one thing
  the plan calls out as not needing a new reactive query of its own."
  [query-data]
  (->> query-data
       (mapcat keys)
       (remove shared/hidden-property-keys)
       distinct
       sort))


(defn board-columns
  "The distinct values `group-by-key` actually has across the current
  result set, plus a trailing None column for entities missing it - the
  query block can't assume any property has a curated enum page.

  `custom-order` is the user's own drag-reordered column-value sequence
  (see athens.types.query.handlers/update-query-column-order!), or
  nil/empty before anyone's ever reordered. When present: values already
  in custom-order keep that relative order (any value that's dropped out
  of the live data just drops out, no gap left behind); any value that's
  newly appeared and isn't in custom-order yet is sorted and appended
  after. When absent, falls back to plain alphabetical sort, matching
  the original pre-reorder behavior.

  :id is derived from the value itself (js/encodeURIComponent, prefixed
  \"col-v-\" so it's still cheaply distinguishable from a real card's
  block-uid id), not from its position in `ordered` - a positional
  \"col-0\"/\"col-1\"/... id (the original shape here) is unstable
  across a reorder: the same value gets a DIFFERENT id the moment its
  index shifts, which is also this id's React key and its dnd-kit
  sortable id, so a reorder was forcing every shifted column to fully
  unmount/remount instead of smoothly reflowing (confirmed live via a
  frame-by-frame recording of a drag+drop: a column's slot visibly went
  blank for a frame before the whole board \"popped\" into its settled
  layout, textbook React key-churn, not a missing-animation issue)."
  [query-data group-by-key custom-order]
  (let [present (->> query-data
                     (map #(get % group-by-key))
                     distinct
                     (remove nil?)
                     set)
        ordered (if (seq custom-order)
                  (let [known    (filter present custom-order)
                        new-ones (->> present (remove (set custom-order)) sort)]
                    (concat known new-ones))
                  (sort present))]
    (vec (map (fn [v] {:id (str "col-v-" (js/encodeURIComponent v)) :value v}) ordered))))


;; Views


(def ^:private CONFIG-STEPS
  "Order Tab/Shift+Tab traverses the sentence below - matches reading
  order left to right, not the get* call's own argument order."
  [:entity-type :layout :sort-by :sort-direction :group-by])


(def ^:private STEP->PROP-KEY
  "Maps each CONFIG-STEPS keyword to its get*/update-query-property key -
  used by options-el's on-backspace-try-clear to look up a step's current
  value and default without a second, parallel case statement."
  {:entity-type    "select"
   :layout         "layout"
   :sort-by        "sort/by"
   :sort-direction "sort/direction"
   :group-by       "group/by"})


(defn- config-step-wrapper-id
  [uid step]
  (str "query-config-" (name step) "-" uid))


(defn- focus-config-step!
  "Unlike Task's steps (swapped between a compact pill and a real widget,
  so the target field's input is always freshly mounted right before this
  runs), every one of the query block's fields stays a live EnumPicker/Zag
  combobox at all times - confirmed live that focusing the next field
  synchronously (or on the next r/after-render, the same timing Task's own
  focus-step! uses successfully) lost focus to <body> here specifically,
  a combobox-to-combobox transition Task's own tab sequence never hits
  (its own assignee->tags step blurs a combobox into a non-combobox
  field). Zag's combobox appears to run its own blur/close cleanup
  asynchronously and steals focus back before a same-tick/rAF re-focus
  lands; a macrotask (setTimeout 0) runs after that settles."
  [uid step]
  (js/setTimeout
    #(some-> (.getElementById js/document (config-step-wrapper-id uid step))
             (.querySelector "input, select")
             .focus)
    0))


(defn options-el
  "The query block's config row as a mad-libs sentence (Sentence/FieldSlot/
  EnumPicker/athens.madlibs.stepper - same generic framework Task's
  own creation/editing flow uses) instead of a ButtonGroup of
  QueryRadioMenus - see the mad-libs-framework plan for why. Unlike
  Task's flow, there's nothing to finish or cancel here: every field is
  always live and commits independently the moment a value is picked
  (update-query-property, unchanged), so the stepper is only used for
  Tab/Shift-Tab traversal and the :active outline, not for gating what
  renders.

  On a coarse pointer (doc/adr/0028-mobile-responsive-web.md's Rule 2:
  the query block needs no tap-driver at all), Tab-interception is simply never
  wired up - every field here is already always-mounted and independently
  tappable, so there's nothing a mobile driver would need to add."
  [{:keys [uid parsed-properties entity-types group-options]}]
  (let [[select layout s-by s-direction g-by]
        (get* parsed-properties ["select" "layout" "sort/by" "sort/direction" "group/by"])
        flow-id  [:madlibs.flow/query-config uid]
        step-idx @(rf/subscribe [:madlibs.step/current flow-id])
        coarse-pointer? @(rf/subscribe [:madlibs.pointer/coarse?])
        field    (fn [idx step {:keys [value options placeholder on-select!]}]
                   [:> FieldSlot {:id (config-step-wrapper-id uid step) :active (= step-idx idx)}
                    [:> EnumPicker {:value            (or value "")
                                        :options           options
                                        :placeholder       placeholder
                                        :creatable         false
                                        :onSelectExisting  on-select!}]])
        step->value {:entity-type select :layout layout :sort-by s-by
                     :sort-direction s-direction :group-by g-by}
        ;; Declares, per step, what its current/default values are and
        ;; how to clear it back to unset - stepper/clear-from-fields (the
        ;; one shared place every mad-libs sentence's Backspace-clearing
        ;; decision logic lives) does the actual "does this differ from
        ;; default, so clear it" comparison and reports back to
        ;; keyboard-driver. :default is always nil here, same as every
        ;; one of Task's own metadata fields - layout/sort-by/sort-
        ;; direction no longer have a separate non-nil "default" concept
        ;; of their own (query.handlers/convert-block-to-query! writes
        ;; them as real properties at creation instead), so unset really
        ;; does mean nil for every step alike, not "matches some other
        ;; value nobody chose."
        fields (into {}
                 (map (fn [[step prop-key]]
                        [step {:value   (get step->value step)
                               :default nil
                               :clear!  #(handlers/clear-namespaced-property! handlers/prefix uid prop-key)}]))
                 STEP->PROP-KEY)]
    [:> Sentence
     {:onKeyDown (when-not coarse-pointer?
                   (stepper/keyboard-driver
                     {:flow-id flow-id
                      :steps CONFIG-STEPS
                      :on-step-change
                      (fn []
                        (when-let [idx @(rf/subscribe [:madlibs.step/current flow-id])]
                          (focus-config-step! uid (nth CONFIG-STEPS idx))))
                      :on-backspace-try-clear (stepper/clear-from-fields fields)
                      ;; entity-type is already the first/outermost
                      ;; field - once it's also empty, there's nothing
                      ;; left to hand off to, so the next Backspace
                      ;; deletes the board block itself (real-children
                      ;; guarded, same as Task's own title-backspace).
                      :on-backspace-exhausted #(handlers/delete-query-via-backspace! uid)}))
      :items
      ["Show"
       (r/as-element (field 0 :entity-type
                            {:value select :options entity-types
                             :placeholder "Pick a type…"
                             :on-select! #(update-query-property uid "select" %)}))
       "as a"
       (r/as-element (field 1 :layout
                            {:value layout :options LAYOUTS
                             :on-select! #(update-query-property uid "layout" %)}))
       ", sorted by"
       (r/as-element (field 2 :sort-by
                            {:value s-by :options (cons ":create/time" group-options)
                             :on-select! #(update-query-property uid "sort/by" %)}))
       (r/as-element (field 3 :sort-direction
                            {:value s-direction :options SORT_DIRECTIONS
                             :on-select! #(update-query-property uid "sort/direction" %)}))
       ", grouped by"
       (r/as-element (field 4 :group-by
                            {:value g-by :options group-options
                             :placeholder "Pick a property…"
                             :on-select! #(update-query-property uid "group/by" %)}))
       "."]}]))


(defn table-el
  "Below md, a static minmax(20em, 1fr) title column plus 12em per
  property column (dozens of columns' worth of desktop assumption, per
  MOBILE_READINESS_ROADMAP.md's audit) leaves almost nothing for even
  the first property before overflowX (already present) kicks in - a
  real, if lower-severity, gap: the row was already scrollable, not
  broken, but effectively scrolled from character one. Narrower minimums
  below md - a layout decision, so viewport width per
  doc/adr/0028-mobile-responsive-web.md's Rule 1, not a column count
  change (the columns themselves stay whatever this board's own
  properties are).

  Header and every row used to be their own separate Grid, each with its
  own independently `position: sticky` title cell - structurally each
  one computes its own sticky offset correctly, but N independent sticky
  contexts stacked vertically inside one shared overflowX scroller is a
  known rough edge for mobile compositors (confirmed live: reported as
  visibly glitching/overlapping specifically during scroll, not present
  in a static layout snapshot - a paint/compositing issue, not a layout
  one, so it never showed up in getBoundingClientRect checks). One
  continuous Grid for the whole table - header cells and every row's
  cells as flat siblings, letting the column count wrap them into rows
  automatically - is the standard, well-supported sticky-first-column
  pattern and removes the N-sticky-contexts issue at the root rather
  than working around it."
  [{:keys [query-data columns]}]
  (let [narrow?            @(rf/subscribe [:viewport/narrow?])
        title-col          (if narrow? "minmax(8em, 1fr)" "minmax(20em, 1fr)")
        property-col-width (if narrow? "8em" "12em")
        grid-template-cols (str title-col " " (string/join " " (repeat (count columns) property-col-width)))]
    ;; The class is how mobile-invariants.spec.ts allows this scroller (D7).
    [:> Flex {:className "query-table-scroller"
              :flexDirection "column" :align "stretch" :py 4 :width "100%" :overflowX "auto"}
     [:> Grid {:templateColumns grid-template-cols :textAlign "start"}
      [:> Heading {:size "sm" :fontWeight "normal" :color "foreground.secondary" :position "sticky" :left 0 :bg "background.floor"} "Title"]
      (for [column columns]
        ^{:key column}
        [:> Heading {:size "sm" :fontWeight "normal" :color "foreground.secondary"}
         (string/replace column #"^:" "")])
      (for [row query-data]
        ^{:key (get row ":block/uid")}
        (let [row-uid (get row ":block/uid")
              title   (get row ":block/string")]
          [:<>
           [:> Text {:position "sticky" :left 0 :bg "background.floor" :color "foreground.primary"
                      :borderTop "1px solid" :borderColor "separator.border"}
            (if (string/blank? title)
              "Untitled"
              [parser/parse-and-render title row-uid])]
           (for [column columns]
             ^{:key column}
             ;; A property's raw :block/string value can itself be
             ;; ordinary block syntax - a ((block-ref)) status/assignee
             ;; property, a [[page-ref]] - not just plain text. Rendering
             ;; it verbatim showed the literal, unresolved "((af6f20717))"
             ;; syntax instead of what it actually refers to (reported
             ;; live as "task status is broken looking"). parse-and-render
             ;; is the same resolution every other block-content renderer
             ;; in the app already goes through - generic, not a
             ;; task-specific special case, matching this namespace's own
             ;; "nothing hardcoded to one entity type" design.
             [:> Text {:color "foreground.secondary" :borderTop "1px solid" :borderColor "separator.border"}
              [parser/parse-and-render (get row column) row-uid]])]))]]))


(defn list-el
  "One row per result: the block's checkbox when its type has one, its
  title, and its filled values as pills."
  [{:keys [query-data]}]
  (if (empty? query-data)
    [:> Text {:color "foreground.secondary" :py 2} "Nothing matches."]
    [:> VStack {:align "stretch" :gap 0 :className "query-list" :py 2}
     (doall
       (for [row query-data
             :let [uid   (get row ":block/uid")
                   title (get row ":block/string")]]
         ^{:key uid}
         [:> HStack {:gap 2 :align "center" :py 1 :borderTop "1px solid" :borderColor "separator.border"
                     :className "query-list-row"}
          [typed-view/block-checkbox uid]
          [:> Box {:flex "1 1 auto" :minWidth 0}
           (if (string/blank? title) "Untitled" [parser/parse-and-render title uid])]
          [:> HStack {:gap 1 :flexWrap "wrap" :justify "flex-end"}
           (doall
             (for [[k v] (shared/visible-properties row)]
               ^{:key k}
               [editors/pill {:label (shared/resolve-property-label v)}]))]]))]))


(defn board-el
  [{:keys [query-data parsed-properties uid]}]
  (let [[layout s-by s-direction g-by] (get* parsed-properties ["layout" "sort/by" "sort/direction" "group/by"])
        query-data (sort-data query-data s-by s-direction)
        group-options (group-by-options query-data)]
    [:> VStack {:className "board-el" :key uid :align "stretch"}
     (cond
       (= layout "list")
       [list-el {:query-data query-data}]

       (empty? group-options)
       [:> Text {:color "foreground.secondary"} "No properties to group or list by yet."]

       (= layout "board")
       (let [group-by-key   (or g-by (first group-options))
             custom-order   (->> (first (get* parsed-properties ["column-order"]))
                                 (mapv :block/string))
             cards-by-value (group-by #(get % group-by-key) query-data)
             real-columns   (board-columns query-data group-by-key custom-order)
             ;; Only show the None column when at least one entity in the
             ;; current result set actually lacks group-by-key - it used
             ;; to be conj'd unconditionally, so it showed up (empty,
             ;; count 0) even when every entity had the property set.
             columns        (cond-> real-columns
                              (seq (get cards-by-value nil)) (conj {:id "col-none" :value nil}))
             id->value      (into {} (map (juxt :id :value) columns))]
         [DragAndDropBoard {:query-uid      uid
                            :group-by-key   group-by-key
                            :columns        columns
                            :id->value      id->value
                            :cards-by-value cards-by-value}])

       :else
       [table-el {:query-data query-data :columns group-options}])]))


(defn invalid-query?
  [parsed-props]
  (nil? (first (get* parsed-props ["select"]))))


(defn- operand-editor
  "The value blank of a condition, shaped by what its op takes."
  [{:keys [uid prop op value]}]
  (let [kind    (kinds/property-kind-reactive prop)
        operand (kinds/operand-type kind op)
        pick    (fn [options placeholder]
                  [:> EnumPicker {:value            value
                                  :options          options
                                  :placeholder      placeholder
                                  :creatable        false
                                  :onSelectExisting #(handlers/set-condition-value! uid %)}])
        typed   (fn [{:keys [width input-mode placeholder]}]
                  ^{:key value}
                  [:> Input {:size         "sm"
                             :width        width
                             :inputMode    input-mode
                             :enterKeyHint "done"
                             :defaultValue value
                             :placeholder  placeholder
                             :onBlur       #(let [v (.. % -target -value)]
                                              (when (not= v value) (handlers/set-condition-value! uid v)))
                             :onKeyDown    #(when (= "Enter" (.-key %)) (.blur (.-target %)))}])]
    (case operand
      nil     nil
      :choice (pick (mapv :label (kinds/choice-values-reactive prop)) "a value")
      :person (pick (into [kinds/me-operand] (map :user/display-name) @(rf/subscribe [:users/directory])) "someone")
      :page   (pick (reactive/get-reactive-page-titles) "a page")
      :date   [:> PropertyDatePicker {:value value :onChange #(handlers/set-condition-value! uid %)}]
      :days   [:> HStack {:gap 1}
               [typed {:width "6ch" :input-mode "numeric" :placeholder "7"}]
               [:> Text {:color "foreground.secondary"} "days"]]
      :number [typed {:width "8ch" :input-mode "decimal" :placeholder "0"}]
      [typed {:width "16ch" :placeholder "text"}])))


(defn conditions-el
  "The \"where\" clauses under the config sentence, joined by \"and\".
  Each is property, op, then a value shaped by the op; the op list
  depends on the property's kind."
  [{:keys [uid conditions prop-options]}]
  [:> VStack {:align "stretch" :gap 1 :className "query-conditions"}
   (doall
     (for [[i {cond-uid :uid :keys [prop op] :as c}] (map-indexed vector conditions)]
       ^{:key cond-uid}
       [:> HStack {:gap 2 :flexWrap "wrap" :className "query-condition"}
        [:> Text {:color "foreground.secondary" :minWidth "5ch"} (if (zero? i) "where" "and")]
        [:> EnumPicker {:value            (or prop "")
                        :options          prop-options
                        :placeholder      "Pick a property…"
                        :creatable        false
                        :onSelectExisting #(handlers/set-condition-property!
                                             cond-uid % (first (kinds/ops-for-kind (kinds/property-kind-reactive %))))}]
        (when prop
          [:> EnumPicker {:value            (or op "")
                          :options          (kinds/ops-for-kind (kinds/property-kind-reactive prop))
                          :creatable        false
                          :onSelectExisting #(handlers/set-condition-op! cond-uid %)}])
        (when (and prop op) [operand-editor c])
        [:> IconButton {:size       "xs"
                        :variant    "ghost"
                        :aria-label "Remove condition"
                        :onClick    #(handlers/remove-condition! cond-uid)}
         [:> XmarkIcon]]]))
   [:> Box
    [:> Button {:size "xs" :variant "ghost" :color "foreground.secondary"
                :onClick #(handlers/add-condition! uid)}
     "+ Add condition"]]])


(defn- condition-prop-options
  "Properties a condition can test: the selected user type's own
  properties first (so empty slots are testable too), then any other
  property present in the results."
  [select rows]
  (let [type-keys (some->> select types-db/type-title (types-db/type-properties-reactive) (map :key))]
    (vec (distinct (concat type-keys (group-by-options rows))))))


(defn query-block
  [block-data]
  (let [block-uid         (:block/uid block-data)
        properties        (:block/properties block-data)
        parsed-properties (get-query-props properties)
        spec              (run/spec block-data)
        select            (:select spec)
        entity-types      (reactive/get-reactive-distinct-values ":entity/type")
        all-rows          (when select
                            (->> (reactive/get-reactive-instances-of-key-value ":entity/type" select)
                                 (map shared/block-to-flat-map)))
        query-data        (run/rows spec)]
    [:<>
     [options-el {:uid               block-uid
                  :parsed-properties parsed-properties
                  :entity-types      entity-types
                  :group-options     (group-by-options all-rows)}]
     (when select
       [conditions-el {:uid          block-uid
                       :conditions   (:conditions spec)
                       :prop-options (condition-prop-options select all-rows)}])
     (if (invalid-query? parsed-properties)
       [:> Box {:color "foreground.secondary" :py 2} "Pick an entity type above to get started."]
       [board-el {:query-data        query-data
                  :uid               block-uid
                  :parsed-properties parsed-properties}])]))


(defrecord QueryView
  []

  types/BlockTypeProtocol

  (text-view
    [_this block-data _attr]
    (str "Query: " (:block/uid block-data)))

  (inline-ref-view
    [_this _block-data _attr _ref-uid _uid _callbacks _with-breadcrumb?])


  (outline-view
    [_this block-data _callbacks]
    (let [block-uid (:block/uid block-data)]
      (fn [_block-data _callbacks]
        (let [block (-> [:block/uid block-uid] reactive/get-reactive-block-document)]
          [query-block block]))))


  (supported-transclusion-scopes
    [_this])


  (transclusion-view
    [_this _block-el _block-uid _callback _transclusion-scope])


  (zoomed-in-view
    [_this _block-data _callbacks])


  (supported-breadcrumb-styles
    [_this])


  (breadcrumbs-view
    [_this _block-data _callbacks _breadcrumb-style])


  (card-view
    [_this _uid _context]))


(defmethod dispatcher/block-type->protocol "[[athens/query]]" [_k _args-map]
  (QueryView.))
