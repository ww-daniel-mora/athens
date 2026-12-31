(ns athens.views.left-sidebar.pinned-queries
  "Pinned queries (ADR-0008): every query pinned to the menu gets a section
  here with its rows and a count."
  (:require
    ["/components/MainMenu/MenuList" :refer [MenuList]]
    ["/components/Widget/Widget" :refer [Widget WidgetBody WidgetHeader WidgetTitle WidgetToggle]]
    ["@chakra-ui/react"          :refer [HStack Link Text VStack]]
    [athens.features.graph.core  :as graph]
    [athens.features.queries.core :as queries]
    [athens.features.types.core  :as types]
    [athens.parse-renderer       :as parse-renderer]
    [athens.router               :as router]
    [athens.views.left-sidebar.subs :as left-sidebar-subs]
    [athens.views.loading        :as loading]
    [clojure.string              :as str]
    [re-frame.core               :as rf]
    [reagent.core                :as r]))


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
     [types/checkbox uid]
     [:> Link {:fontSize "sm" :py 1 :layerStyle "touchTarget"
               :onClick  #(router/navigate-uid uid %)}
      ;; Clamped inside the link: a clamped box taller than its line would
      ;; show the lines it cuts off.
      [:> Text {:as "span" :lineClamp 1}
       (if (str/blank? title) "Untitled" [parse-renderer/parse-and-render title uid])]]]))


(defn- pinned-query-section
  [query-uid]
  (let [{:keys [rows on-its-way]} (queries/results query-uid)
        title      (section-title query-uid (:block/string (graph/block query-uid)))
        widget-key (str "pinned-query-" query-uid)
        open?      (left-sidebar-subs/get-widget-open? widget-key)]
    [:> Widget {:defaultIsOpen open? :className "pinned-query"}
     [:> WidgetHeader {:pl 6 :pr 4 :pb 2}
      [:> WidgetTitle
       [:> Link {:layerStyle "touchTarget" :onClick #(router/navigate-uid query-uid %)} title]]
      (when-not on-its-way
        [:> Text {:fontSize "xs" :color "foreground.secondary" :className "pinned-query-count"} (count rows)])
      [:> WidgetToggle {:onClick #(rf/dispatch [:left-sidebar.widgets/toggle-widget widget-key])}]]
     [:> WidgetBody {:as VStack :pl 6 :pr 4 :gap 0 :alignItems "stretch"}
      (cond
        (seq rows)
        [:<>
         (doall
           (for [row (take max-rows rows)]
             ^{:key (get row ":block/uid")}
             [result-row row]))
         (when (< (count rows) max-rows)
           (into [loading/lines] on-its-way))]

        on-its-way
        (into [loading/lines] on-its-way)

        :else
        [:> Text {:fontSize "sm" :py 1 :color "foreground.secondary"} "Nothing matches now"])]]))


(defn pinned-queries
  []
  (let [pinned (queries/pinned)]
    (when (seq pinned)
      [:> VStack {:align "stretch" :gap 4}
       (doall
         (for [uid pinned]
           ^{:key uid}
           [pinned-query-section uid]))])))


;; So that they leave room for what is under them.
(def ^:private most-at-first 3)


(defn- section-in-menu
  [query-uid]
  (r/with-let [unfolded? (r/atom false)]
              (let [{:keys [rows on-its-way]} (queries/results query-uid)]
                [:> MenuList {:className  "pinned-query"
                              :title      (section-title query-uid (:block/string (graph/block query-uid)))
                              :count      (when-not on-its-way (count rows))
                              :isLonger   (< most-at-first (count rows))
                              :isUnfolded @unfolded?
                              :onToggle   #(swap! unfolded? not)}
                 [:> VStack {:align "stretch" :gap 0 :px 2}
                  (for [row (take (if @unfolded? max-rows most-at-first) rows)]
                    ^{:key (get row ":block/uid")}
                    [result-row row])]])))


(defn in-menu
  "The pinned queries in the menu: the first rows of each, and more once it is unfolded."
  []
  [:div {:style {:minWidth 0}}
   (for [uid (queries/pinned)]
     ^{:key uid} [section-in-menu uid])])
