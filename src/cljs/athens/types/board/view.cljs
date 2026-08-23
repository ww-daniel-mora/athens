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
    ["/components/Query/Query" :refer [QueryRadioMenu]]
    ["@chakra-ui/react" :refer [Box
                                ButtonGroup
                                Flex
                                Grid
                                Heading
                                Text
                                VStack]]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.reactive :as reactive]
    [athens.types.board.kanban :refer [DragAndDropBoard]]
    [athens.types.board.shared :as shared]
    [athens.types.core :as types]
    [athens.types.dispatcher :as dispatcher]
    [clojure.string :as string]
    [re-frame.core :as rf]))


;; CONSTANTS


(def LAYOUTS
  ["table" "board"])


(def SORT_DIRECTIONS
  ["asc" "desc"])


(def DEFAULT-PROPS
  {":entity/type"              "[[athens/board]]"
   "athens/board/layout"       "table"
   ;; No default entity-type to select - unlike /query (whose SCHEMA only
   ;; ever had one working entry), Board's own type picker is populated
   ;; dynamically from get-reactive-distinct-values, so there's no
   ;; "only real option" to get wrong by defaulting wrong. invalid-board?
   ;; (below) surfaces this as an explicit prompt instead of a silent
   ;; empty render.
   "athens/board/select"       nil
   "athens/board/sort/by"      ":create/time"
   "athens/board/sort/direction" "desc"
   "athens/board/group/by"     nil})


(defn get*
  [hm ks]
  (->> (map #(str "athens/board/" %) ks)
       (map #(get hm %))))


;; Helpers


(defn update-board-property
  [uid key new-value]
  (let [namespaced-key (str "athens/board/" key)]
    (rf/dispatch [:graph/update-in [:block/uid uid] [namespaced-key]
                  (fn [db prop-uid]
                    [(graph-ops/build-block-save-op db prop-uid new-value)])])))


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
  can't assume any property has a curated enum page."
  [query-data group-by-key]
  (let [values (->> query-data
                    (map #(get % group-by-key))
                    distinct
                    (remove nil?)
                    sort)]
    (vec (map-indexed (fn [i v] {:id (str "col-" i) :value v}) values))))


;; Views


(defn options-el
  [{:keys [uid parsed-properties entity-types group-options]}]
  (let [[layout select s-by s-direction g-by]
        (get* parsed-properties ["layout" "select" "sort/by" "sort/direction" "group/by"])
        menus-data [{:heading  "Entity Type"
                     :options  entity-types
                     :onChange #(update-board-property uid "select" %)
                     :value    select}
                    {:heading  "Layout"
                     :options  LAYOUTS
                     :onChange #(update-board-property uid "layout" %)
                     :value    layout}
                    {:heading  "Sort By"
                     :options  (cons ":create/time" group-options)
                     :onChange #(update-board-property uid "sort/by" %)
                     :value    s-by}
                    {:heading  "Sort Direction"
                     :options  SORT_DIRECTIONS
                     :onChange #(update-board-property uid "sort/direction" %)
                     :value    s-direction}
                    {:heading  "Group By (Board)"
                     :options  group-options
                     :onChange #(update-board-property uid "group/by" %)
                     :value    g-by}]]
    [:> ButtonGroup {:isAttached true :gap "1px" :size "xs"}
     (for [menu menus-data]
       ^{:key menu}
       (let [{:keys [heading options onChange value]} menu]
         [:> QueryRadioMenu {:key heading :heading heading :options options :onChange onChange :value value}]))]))


(defn table-el
  [{:keys [query-data columns]}]
  (let [grid-template-cols (str "minmax(20em, 1fr) " (string/join " " (repeat (count columns) "12em")))]
    [:> Flex {:flexDirection "column" :align "stretch" :py 4 :width "100%" :overflowX "auto"}
     [:> Grid {:templateColumns grid-template-cols :textAlign "start"}
      [:> Heading {:size "sm" :fontWeight "normal" :color "foreground.secondary" :position "sticky" :left 0} "Title"]
      (for [column columns]
        ^{:key column}
        [:> Heading {:size "sm" :fontWeight "normal" :color "foreground.secondary"}
         (string/replace column #"^:" "")])]
     (for [row query-data]
       ^{:key (get row ":block/uid")}
       [:> Grid {:templateColumns grid-template-cols
                 :textAlign "start"
                 :borderTop "1px solid"
                 :borderColor "separator.border"}
        [:> Text {:position "sticky" :left 0 :color "foreground.primary"} (or (get row ":block/string") "Untitled")]
        (for [column columns]
          ^{:key column}
          [:> Text {:color "foreground.secondary"} (get row column)])])]))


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
             columns        (conj (board-columns query-data group-by-key)
                                  {:id "col-none" :value nil})
             cards-by-value (group-by #(get % group-by-key) query-data)
             id->value      (into {} (map (juxt :id :value) columns))]
         [DragAndDropBoard {:group-by-key   group-by-key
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
