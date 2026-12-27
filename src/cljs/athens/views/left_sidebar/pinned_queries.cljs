(ns athens.views.left-sidebar.pinned-queries
  "Pinned queries (ADR-0008): every query block pinned to the sidebar
  gets a section here listing its current results, with a count and an
  empty state. The section is a view of the query block, which stays
  where it is; its rows come from athens.types.query.run, so they always
  match the block itself. Replaces the old hardcoded \"Assigned to Me\"
  task list - a new graph gets an ordinary pinned \"My tasks\" query
  instead."
  (:require
    ["/components/Empty/Empty"   :refer [Empty EmptyMessage EmptyTitle]]
    ["/components/Widget/Widget" :refer [Widget WidgetBody WidgetHeader WidgetTitle WidgetToggle]]
    ["@chakra-ui/react"          :refer [HStack Link Text VStack]]
    [athens.features.graph.core  :as graph]
    [athens.parse-renderer       :as parse-renderer]
    [athens.router               :as router]
    [athens.types.query.run      :as run]
    [athens.types.user-types.view :as typed-view]
    [athens.views.left-sidebar.subs :as left-sidebar-subs]
    [athens.views.loading        :as loading]
    [clojure.string              :as str]
    [re-frame.core               :as rf]))


(def ^:private max-rows 20)


(defn- section-title
  "The query block's own text, or the title of the page it lives on."
  [query-uid string]
  (if (str/blank? string)
    (or (:node/title (first (graph/path query-uid))) "Pinned query")
    string))


(defn- result-row
  [row]
  (let [uid   (get row ":block/uid")
        title (get row ":block/string")]
    [:> HStack {:gap 1.5 :align "center" :className "pinned-query-row"}
     [typed-view/block-checkbox uid]
     [:> Link {:fontSize "sm" :py 1 :layerStyle "touchTarget"
               :onClick  #(router/navigate-uid uid %)}
      ;; Clamped inside the link: a clamped box taller than its line would
      ;; show the lines it cuts off.
      [:> Text {:as "span" :lineClamp 1}
       (if (str/blank? title) "Untitled" [parse-renderer/parse-and-render title uid])]]]))


(defn- pinned-query-section
  [query-uid]
  (let [query-doc  (graph/block query-uid)
        spec       (run/spec query-doc)
        rows       (run/rows spec)
        loading?   (run/loading? spec)
        title      (section-title query-uid (:block/string query-doc))
        widget-key (str "pinned-query-" query-uid)
        open?      (left-sidebar-subs/get-widget-open? widget-key)]
    [:> Widget {:defaultIsOpen open? :className "pinned-query"}
     [:> WidgetHeader {:pl 6 :pr 4 :pb 2}
      [:> WidgetTitle
       [:> Link {:layerStyle "touchTarget" :onClick #(router/navigate-uid query-uid %)} title]]
      (when-not loading?
        [:> Text {:fontSize "xs" :color "foreground.secondary" :className "pinned-query-count"} (count rows)])
      [:> WidgetToggle {:onClick #(rf/dispatch [:left-sidebar.widgets/toggle-widget widget-key])}]]
     [:> WidgetBody {:as VStack :pl 6 :pr 4 :gap 0 :align "stretch"}
      (cond
        (seq rows)
        [:<>
         (doall
           (for [row (take max-rows rows)]
             ^{:key (get row ":block/uid")}
             [result-row row]))
         (when (< (count rows) max-rows)
           [loading/lines :blocks-with ":entity/type" (:select spec)])]

        loading?
        [loading/lines :blocks-with ":entity/type" (:select spec)]

        :else
        [:> Empty {:size "sm" :pl 0}
         [:> EmptyTitle "All caught up"]
         [:> EmptyMessage "Nothing matches this query right now."]])]]))


(defn pinned-queries
  []
  (let [pinned (graph/blocks-with run/pinned-key "true")]
    (when (seq pinned)
      [:> VStack {:align "stretch" :gap 4}
       (doall
         (for [{:block/keys [uid]} pinned]
           ^{:key uid}
           [pinned-query-section uid]))])))
