(ns athens.types.board.view
  "Views for the generic Board type - a second, parallel entry point to
  /query (athens.types.query.view), deliberately built as its own
  namespace family so both can be compared from real use (see
  athens.types.board.handlers/convert-block-to-board!'s docstring).
  Unlike /query, nothing here is hardcoded to one entity type or a fixed
  property schema: the entity-type picker is populated from whatever
  :entity/type values actually exist in the graph right now
  (reactive/get-reactive-distinct-values), and the group-by picker plus
  every rendered column/property is computed client-side from whatever
  properties the current result set actually has."
  (:require
    ["/components/Block/TaskEnumPicker" :refer [TaskEnumPicker]]
    ["/components/Madlibs/FieldSlot"    :refer [FieldSlot]]
    ["/components/Madlibs/Sentence"     :refer [Sentence]]
    ["@chakra-ui/react" :refer [Box
                                Flex
                                Grid
                                Heading
                                Text
                                VStack]]
    [athens.madlibs.stepper :as stepper]
    [athens.parse-renderer :as parser]
    [athens.reactive :as reactive]
    [athens.types.board.handlers :as board-handlers]
    [athens.types.board.kanban :refer [DragAndDropBoard]]
    [athens.types.board.shared :as shared]
    [athens.types.core :as types]
    [athens.types.dispatcher :as dispatcher]
    [athens.types.query.handlers :as query-handlers]
    [athens.types.query.shared :as query-shared]
    [clojure.string :as string]
    [re-frame.core :as rf]
    [reagent.core :as r]))


;; CONSTANTS


(def LAYOUTS
  ["table" "board"])


(def SORT_DIRECTIONS
  ["asc" "desc"])


(def DEFAULT-PROPS
  "Only genuinely nullable properties, plus the board entity-type marker
  - layout/sort-by/sort-direction used to live here too (a merge-time
  display fallback via get-board-props below), but that meant a brand
  new board's config sentence could show real-looking text
  (\"table\"/\":create/time\"/\"desc\") for a value nobody had actually
  picked, which athens.madlibs.stepper's Backspace mechanism then had
  to treat specially - two separate special-cased designs for exactly
  this, both reverted after direct user feedback that special-casing a
  default at all (however it's implemented) is itself what reads as
  arbitrary. Removed the special case at its root instead:
  athens.types.board.handlers/convert-block-to-board! now writes those
  three as real properties the moment a board is created, so by the
  time this map's own merge ever runs, they're never actually missing."
  {":entity/type"        "[[athens/board]]"
   ;; No default entity-type to select - unlike /query (whose SCHEMA only
   ;; ever had one working entry), Board's own type picker is populated
   ;; dynamically from get-reactive-distinct-values, so there's no
   ;; "only real option" to get wrong by defaulting wrong. invalid-board?
   ;; (below) surfaces this as an explicit prompt instead of a silent
   ;; empty render.
   "athens/board/select" nil
   "athens/board/group/by" nil})


(def get* (query-shared/property-getter "athens/board/"))


;; Helpers


(defn update-board-property
  [uid key new-value]
  (query-shared/update-namespaced-property "athens/board/" uid key new-value))


(defn order-children
  [children]
  (->> (sort-by :block/order children)))


(defn get-board-props
  "Same property-parsing shape as athens.types.query.view/get-query-props
  (children/nested-properties handling is generic infrastructure, not
  task-specific), merged over Board's own DEFAULT-PROPS instead of
  Query's."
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
  result set, plus a trailing None column for entities missing it -
  replaces /query's :property/enum-driven column list, since Board
  can't assume any property has a curated enum page.

  `custom-order` is the user's own drag-reordered column-value sequence
  (see athens.types.board.handlers/update-board-column-order!), or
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
  "Maps each CONFIG-STEPS keyword to its get*/update-board-property key -
  used by options-el's on-backspace-try-clear to look up a step's current
  value and default without a second, parallel case statement."
  {:entity-type    "select"
   :layout         "layout"
   :sort-by        "sort/by"
   :sort-direction "sort/direction"
   :group-by       "group/by"})


(defn- config-step-wrapper-id
  [uid step]
  (str "board-config-" (name step) "-" uid))


(defn- focus-config-step!
  "Unlike Task's steps (swapped between a compact pill and a real widget,
  so the target field's input is always freshly mounted right before this
  runs), every one of Board's fields stays a live TaskEnumPicker/Zag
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
  "Board's config row as a mad-libs sentence (Sentence/FieldSlot/
  TaskEnumPicker/athens.madlibs.stepper - same generic framework Task's
  own creation/editing flow uses) instead of a ButtonGroup of
  QueryRadioMenus - see the mad-libs-framework plan for why. Unlike
  Task's flow, there's nothing to finish or cancel here: every field is
  always live and commits independently the moment a value is picked
  (update-board-property, unchanged), so the stepper is only used for
  Tab/Shift-Tab traversal and the :active outline, not for gating what
  renders.

  On a coarse pointer (doc/adr/0028-mobile-responsive-web.md's Rule 2:
  Board needs no tap-driver at all), Tab-interception is simply never
  wired up - every field here is already always-mounted and independently
  tappable, so there's nothing a mobile driver would need to add."
  [{:keys [uid parsed-properties entity-types group-options]}]
  (let [[select layout s-by s-direction g-by]
        (get* parsed-properties ["select" "layout" "sort/by" "sort/direction" "group/by"])
        flow-id  [:madlibs.flow/board-config uid]
        step-idx @(rf/subscribe [:madlibs.step/current flow-id])
        coarse-pointer? @(rf/subscribe [:madlibs.pointer/coarse?])
        field    (fn [idx step {:keys [value options placeholder on-select!]}]
                   [:> FieldSlot {:id (config-step-wrapper-id uid step) :active (= step-idx idx)}
                    [:> TaskEnumPicker {:value            (or value "")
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
        ;; of their own (board.handlers/convert-block-to-board! writes
        ;; them as real properties at creation instead), so unset really
        ;; does mean nil for every step alike, not "matches some other
        ;; value nobody chose."
        fields (into {}
                 (map (fn [[step prop-key]]
                        [step {:value   (get step->value step)
                               :default nil
                               :clear!  #(query-handlers/clear-namespaced-property! "athens/board/" uid prop-key)}]))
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
                      :on-backspace-exhausted #(board-handlers/delete-board-via-backspace! uid)}))
      :items
      ["Show"
       (r/as-element (field 0 :entity-type
                            {:value select :options entity-types
                             :placeholder "Pick a type…"
                             :on-select! #(update-board-property uid "select" %)}))
       "as a"
       (r/as-element (field 1 :layout
                            {:value layout :options LAYOUTS
                             :on-select! #(update-board-property uid "layout" %)}))
       ", sorted by"
       (r/as-element (field 2 :sort-by
                            {:value s-by :options (cons ":create/time" group-options)
                             :on-select! #(update-board-property uid "sort/by" %)}))
       (r/as-element (field 3 :sort-direction
                            {:value s-direction :options SORT_DIRECTIONS
                             :on-select! #(update-board-property uid "sort/direction" %)}))
       ", grouped by"
       (r/as-element (field 4 :group-by
                            {:value g-by :options group-options
                             :placeholder "Pick a property…"
                             :on-select! #(update-board-property uid "group/by" %)}))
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
    [:> Flex {:flexDirection "column" :align "stretch" :py 4 :width "100%" :overflowX "auto"}
     [:> Grid {:templateColumns grid-template-cols :textAlign "start"}
      [:> Heading {:size "sm" :fontWeight "normal" :color "foreground.secondary" :position "sticky" :left 0 :bg "background.floor"} "Title"]
      (for [column columns]
        ^{:key column}
        [:> Heading {:size "sm" :fontWeight "normal" :color "foreground.secondary"}
         (string/replace column #"^:" "")])
      (for [row query-data]
        ^{:key (get row ":block/uid")}
        (let [row-uid (get row ":block/uid")
              ;; :block/string is blank for entities (e.g. a real Task)
              ;; whose title lives in a property instead - :task/title is
              ;; already excluded from `columns` (shared/hidden-property-
              ;; keys) so it doesn't also show up a second time as an
              ;; ordinary column.
              title   (or (get row ":block/string") (get row ":task/title"))]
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


(defn board-el
  [{:keys [query-data parsed-properties uid]}]
  (let [[layout s-by s-direction g-by] (get* parsed-properties ["layout" "sort/by" "sort/direction" "group/by"])
        query-data (sort-data query-data s-by s-direction)
        group-options (group-by-options query-data)]
    [:> VStack {:className "board-el" :key uid :align "stretch"}
     (cond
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
         [DragAndDropBoard {:board-uid      uid
                            :group-by-key   group-by-key
                            :columns        columns
                            :id->value      id->value
                            :cards-by-value cards-by-value}])

       :else
       [table-el {:query-data query-data :columns group-options}])]))


(defn invalid-board?
  [parsed-props]
  (nil? (first (get* parsed-props ["select"]))))


(defn board-block
  [block-data]
  (let [block-uid         (:block/uid block-data)
        properties        (:block/properties block-data)
        parsed-properties (get-board-props properties)
        [select]          (get* parsed-properties ["select"])
        entity-types      (reactive/get-reactive-distinct-values ":entity/type")
        query-data        (when select
                            (->> (reactive/get-reactive-instances-of-key-value ":entity/type" select)
                                 (map shared/block-to-flat-map)))]
    [:<>
     [options-el {:uid               block-uid
                  :parsed-properties parsed-properties
                  :entity-types      entity-types
                  :group-options     (group-by-options query-data)}]
     (if (invalid-board? parsed-properties)
       [:> Box {:color "foreground.secondary" :py 2} "Pick an entity type above to get started."]
       [board-el {:query-data        query-data
                  :uid               block-uid
                  :parsed-properties parsed-properties}])]))


(defrecord BoardView
  []

  types/BlockTypeProtocol

  (text-view
    [_this block-data _attr]
    (str "Board: " (:block/uid block-data)))

  (inline-ref-view
    [_this _block-data _attr _ref-uid _uid _callbacks _with-breadcrumb?])


  (outline-view
    [_this block-data _callbacks]
    (let [block-uid (:block/uid block-data)]
      (fn [_block-data _callbacks]
        (let [block (-> [:block/uid block-uid] reactive/get-reactive-block-document)]
          [board-block block]))))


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


(defmethod dispatcher/block-type->protocol "[[athens/board]]" [_k _args-map]
  (BoardView.))
