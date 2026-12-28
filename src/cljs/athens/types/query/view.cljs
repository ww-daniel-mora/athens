(ns athens.types.query.view
  "Views for the query block. Nothing here is hardcoded to one entity
  type or a fixed property schema: the entity-type picker is populated
  from whatever :entity/type values exist in the graph right now
  (graph/values-of), and the group-by picker plus
  every rendered column/property is computed client-side from whatever
  properties the current result set actually has. See
  docs/adr/0008-user-defined-types-and-one-query-block.md."
  (:require
    ["/components/Block/EnumPicker" :refer [EnumPicker]]
    ["/components/Block/PropertyDatePicker" :refer [PropertyDatePicker]]
    ["/components/Chip/Chip"            :refer [ChipRow]]
    ["/components/Icons/Icons"      :refer [XmarkIcon]]
    ["/components/Madlibs/FieldSlot"    :refer [FieldSlot]]
    ["/components/Madlibs/Sentence"     :refer [Sentence]]
    ["/components/Query/TableScroller" :refer [TableScroller]]
    ["@chakra-ui/react" :refer [Box
                                Button
                                Grid
                                Heading
                                HStack
                                IconButton
                                Input
                                Text
                                VStack]]
    [athens.features.block-types.core :as block-types]
    [athens.features.graph.core :as graph]
    [athens.features.people.core :as people]
    [athens.lib.stepper.core :as stepper]
    [athens.parse-renderer :as parser]
    [athens.screen :as screen]
    [athens.types.properties.editors :as editors]
    [athens.types.properties.kinds :as kinds]
    [athens.types.query.handlers :as handlers]
    [athens.types.query.kanban :refer [DragAndDropBoard]]
    [athens.types.query.run :as run]
    [athens.types.query.shared :as shared]
    [athens.types.user-types.db :as types-db]
    [athens.types.user-types.view :as typed-view]
    [athens.views.loading :as loading]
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
  client-side from data already fetched for the query, so it
  needs no reactive query of its own."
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
  "The fields in the order that the sentence reads."
  [:entity-type :layout :sort-by :sort-direction :group-by])


(def ^:private STEP->PROP-KEY
  "Maps each step to the property it sets."
  {:entity-type    "select"
   :layout         "layout"
   :sort-by        "sort/by"
   :sort-direction "sort/direction"
   :group-by       "group/by"})


(defn- config-step-wrapper-id
  [uid step]
  (str "query-config-" (name step) "-" uid))


(defn- focus-config-step!
  "Moves focus back a field after Backspace emptied one. The combobox being
  left takes focus back while it closes, so this waits until that is done."
  [uid step]
  (js/setTimeout
    #(some-> (.getElementById js/document (config-step-wrapper-id uid step))
             (.querySelector "input, select")
             .focus)
    0))


(defn options-el
  "The query block's config row as a mad-libs sentence (Sentence/FieldSlot/
  EnumPicker/athens.lib.stepper.core, as for typed blocks). There is
  nothing to finish or cancel here: every field is always live and
  commits by itself the moment a value is picked
  (update-query-property). Every field is also always on the
  page, in reading order, so Tab is left to the browser and the current step
  follows the focus. The stepper's key handler adds only Backspace, Enter
  and Escape.

  On a coarse pointer the key handler is not wired up: every field is on the
  page and can be tapped."
  [{:keys [uid parsed-properties group-options]}]
  (let [[select layout s-by s-direction g-by]
        (get* parsed-properties ["select" "layout" "sort/by" "sort/direction" "group/by"])
        flow-id  [:madlibs.flow/query-config uid]
        step-idx (stepper/current flow-id)
        coarse-pointer? (screen/coarse-pointer?)
        field    (fn [idx step {:keys [value options placeholder on-select!]}]
                   [:> FieldSlot {:id      (config-step-wrapper-id uid step)
                                  :active  (= step-idx idx)
                                  :onFocus #(stepper/go-to! flow-id idx)
                                  :onBlur  #(stepper/close! flow-id)}
                    [:> EnumPicker {:value            (or value "")
                                    :options           options
                                    :placeholder       placeholder
                                    :creatable         false
                                    :onSelectExisting  on-select!}]])
        step->value {:entity-type select :layout layout :sort-by s-by
                     :sort-direction s-direction :group-by g-by}
        ;; Per step, its value and how to unset it, for Backspace.
        fields (into {}
                     (map (fn [[step prop-key]]
                            [step {:value   (get step->value step)
                                   :clear!  #(rf/dispatch [:graph/clear-property uid (str handlers/prefix prop-key)])}]))
                     STEP->PROP-KEY)]
    [:> Sentence
     {:onKeyDown (when-not coarse-pointer?
                   (let [drive (stepper/on-key
                                 {:flow-id flow-id
                                  :steps CONFIG-STEPS
                                  :on-step-change
                                  #(when % (focus-config-step! uid %))
                                  :fields fields
                                  ;; entity-type is already the first/outermost
                                  ;; field - once it's also empty, there's nothing
                                  ;; left to hand off to, so the next Backspace
                                  ;; deletes the query block itself (real-children
                                  ;; guarded).
                                  :on-backspace-exhausted #(handlers/delete-query-via-backspace! uid)})]
                     (fn [e]
                       (when-not (= "Tab" (.-key e))
                         (drive e)))))
      :items
      ["Show"
       (r/as-element (field 0 :entity-type
                            ;; All blocks that have a type come for this, so not before
                            ;; someone is about to choose.
                            {:value select
                             :options (if (= 0 step-idx)
                                        (graph/values-of ":entity/type")
                                        (if select [select] []))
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
  "The results as a table: the title, then a column per property. It scrolls
  sideways when the columns do not fit, with the title column pinned.

  Below md the title column is at most half the screen, leaves room for one
  property column, shows two lines of a title, and casts a shadow while
  columns are hidden to its right.

  Header and rows are cells of one Grid. A Grid per row gives every title cell
  its own sticky context, which mobile browsers paint wrongly while scrolling."
  [{:keys [query-data columns]}]
  (let [narrow?            (screen/narrow?)
        ;; cqw is the width of the scroller, an inline-size container.
        title-min-width    "20em"
        title-col          (if narrow?
                             "fit-content(min(50vw, calc(100cqw - 6em)))"
                             (str "minmax(" title-min-width ", 1fr)"))
        property-col-width (if narrow? "6em" "12em")
        grid-template-cols (str title-col " " (string/join " " (repeat (count columns) property-col-width)))
        title-cell         (cond-> {:position "sticky" :left 0 :bg "background.floor"
                                    :className "query-table-title"}
                             narrow? (assoc :minWidth 0 :pr 2 :overflowWrap "anywhere"))
        property-cell      (if narrow? {:px 1 :overflowWrap "anywhere"} {})]
    ;; The class is how test/e2e/state-utils.ts allows this scroller.
    [:> TableScroller (cond-> {:className "query-table-scroller" :py 4 :width "100%"}
                        narrow? (assoc :containerType "inline-size"
                                       :css #js {"&[data-more-right] .query-table-title"
                                                 #js {:boxShadow "8px 0 6px -6px {colors.foreground.secondary}"}}))
     ;; The grid is as wide as its columns. A grid only as wide as the scroller
     ;; unpins the title once the scroll passes that width.
     [:> Grid (cond-> {:templateColumns grid-template-cols :textAlign "start"
                       :minWidth (str "calc(" title-min-width " + " (count columns) " * " property-col-width ")")}
                narrow? (assoc :width "max-content" :minWidth "100%"))
      [:> Heading (merge title-cell {:size "sm" :fontWeight "normal" :color "foreground.secondary"}) "Title"]
      (for [column columns]
        ^{:key column}
        [:> Heading (merge property-cell {:size "sm" :fontWeight "normal" :color "foreground.secondary"})
         (string/replace column #"^:" "")])
      (for [row query-data]
        (let [row-uid (get row ":block/uid")
              title   (get row ":block/string")
              content (if (string/blank? title)
                        "Untitled"
                        [parser/parse-and-render title row-uid])]
          ;; On the vector: metadata on a `let` form is dropped.
          ^{:key row-uid}
          [:<>
           [:> Box (merge title-cell {:color "foreground.primary"
                                      :borderTop "1px solid" :borderColor "separator.border"})
            (if narrow?
              [:> Box {:lineClamp 2} content]
              content)]
           (for [column columns]
             ^{:key column}
             ;; A value can be block syntax, a ((block-ref)) or a [[page-ref]],
             ;; so it is rendered like any block text.
             [:> Text (merge property-cell {:color "foreground.secondary" :borderTop "1px solid"
                                            :borderColor "separator.border"})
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
          [:> ChipRow {:side "end"}
           (doall
             (for [[k v] (shared/visible-properties row)]
               ^{:key k}
               [editors/pill {:label (shared/resolve-property-label v)}]))]]))]))


(defn board-el
  [{:keys [query-data parsed-properties uid loading?]}]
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
                            :cards-by-value cards-by-value
                            :loading?       loading?}])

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
      :person (pick (into [kinds/me-operand] (people/everyone)) "someone")
      :page   (pick (graph/titles) "a page")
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
        all-rows          (when select
                            (->> (graph/blocks-with ":entity/type" select)
                                 (map shared/block-to-flat-map)))
        query-data        (run/rows spec)
        on-its-way        (run/on-its-way spec)
        loading?          (some? on-its-way)]
    [:<>
     [options-el {:uid               block-uid
                  :parsed-properties parsed-properties
                  :group-options     (group-by-options all-rows)}]
     (when select
       [conditions-el {:uid          block-uid
                       :conditions   (:conditions spec)
                       :prop-options (condition-prop-options select all-rows)}])
     (cond
       (invalid-query? parsed-properties)
       [:> Box {:color "foreground.secondary" :py 2} "Pick an entity type above to get started."]

       :else
       [:<> {}
        ;; Without rows, a view would say that there is nothing.
        (when-not (and (empty? query-data) loading?)
          [board-el {:query-data        query-data
                     :uid               block-uid
                     :loading?          loading?
                     :parsed-properties parsed-properties}])
        (into [loading/lines] on-its-way)])]))


(defrecord QueryView
  []

  block-types/BlockTypeProtocol

  (text-view
    [_this block-data _attr]
    (str "Query: " (:block/uid block-data)))


  (inline-ref-view
    [_this _block-data _attr _ref-uid _uid _callbacks _with-breadcrumb?])


  (outline-view
    [_this block-data _callbacks]
    (let [block-uid (:block/uid block-data)]
      (fn [_block-data _callbacks]
        (let [block (graph/block block-uid)]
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
    [_this _uid _context]
    ;; A query on a board has an empty card.
    [:<>]))


(block-types/register! handlers/entity-type
                       {:switch   :queries
                        :renderer (fn [_] (QueryView.))})
