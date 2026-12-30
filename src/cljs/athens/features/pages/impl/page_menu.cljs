(ns ^:no-doc athens.features.pages.impl.page-menu
  "The menu of a page, the same beside its title and in the line at the top."
  (:require
    ["/components/Icons/Icons" :refer [ArrowRightOnBoxIcon BookmarkFillIcon BookmarkIcon EllipsisHorizontalIcon ExpandIcon GraphIcon LinkIcon TimeNowIcon TrashIcon]]
    ["@chakra-ui/react" :refer [IconButton Menu MenuItem Portal]]
    [athens.features.graph.core         :as graph]
    [athens.features.page-history.core  :as page-history]
    [athens.features.pages.impl.events  :as events]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.features.types.core         :as types]
    [athens.lib.dates.core              :as dates]
    [athens.router                      :as router]
    [athens.subs                        :as subs]
    [athens.util                        :as util]
    [re-frame.core                      :as rf]
    [re-frame.db                        :as rf-db]))


(defn- copy-link!
  [title]
  (let [{:keys [name url]} (subs/selected-db-value @rf-db/app-db)]
    (util/copy-to-clipboard! (router/page-link title name url))
    (util/toast (clj->js {:status "info"
                          :title  "Copied the link to this page"}))))


(defn- delete!
  [title uid]
  (right-sidebar/remove-page! title)
  (let [app-db @rf-db/app-db]
    (when (or (= (router/current-route-page-title-value app-db) title)
              (= (router/current-route-uid-value app-db) uid))
      (router/go-back!)))
  (rf/dispatch (if (dates/is-daily-note uid)
                 [::events/delete-day uid title]
                 [::events/delete title])))


(defn menu
  "`openable?` adds an entry that opens the page on its own."
  [title openable?]
  (let [uid       (graph/page-uid title)
        shortcut? (boolean (some (fn [[_order pinned]] (= title pinned)) (graph/shortcuts)))]
    [:> (.-Root Menu)
     [:> (.-Trigger Menu) {:asChild true}
      [:> IconButton {"aria-label"  "Page menu"
                      :gridArea     "menu"
                      :justifySelf  "flex-end"
                      :size         "sm"
                      :alignSelf    "center"
                      :fontSize     "xs"
                      :color        "color-mix(in srgb, currentColor 72%, transparent)"
                      :variant      "ghost"
                      :borderRadius "full"
                      :css          {"span" {:display "contents"}}}
       [:> EllipsisHorizontalIcon]]]
     [:> Portal
      [:> (.-Positioner Menu)
       [:> (.-Content Menu)
        [:<> {}
         (when openable?
           [:> MenuItem {:value   "open-page"
                         :onClick #(router/navigate-page title %)}
            [:> ExpandIcon]
            "Open page"])
         [:> MenuItem {:value    "open-in-sidebar"
                       :onClick  #(right-sidebar/open-item! [:page title])
                       :disabled (right-sidebar/shows? [:page title])}
          [:> ArrowRightOnBoxIcon]
          "Open in right sidebar"]
         (if shortcut?
           [:> MenuItem {:value "remove-shortcut" :onClick #(rf/dispatch [:left-sidebar/remove-shortcut title])}
            [:> BookmarkFillIcon]
            "Remove shortcut"]
           [:> MenuItem {:value "add-shortcut" :onClick #(rf/dispatch [:left-sidebar/add-shortcut title])}
            [:> BookmarkIcon]
            "Add shortcut"])
         [:> MenuItem {:value "copy-link" :onClick #(copy-link! title)}
          [:> LinkIcon]
          "Copy link to page"]
         [:> (.-Separator Menu)]
         (types/page-menu-items title)
         [:> MenuItem {:value "show-local-graph" :onClick #(right-sidebar/open-item! [:graph title])}
          [:> GraphIcon]
          "Show local map"]
         [:> MenuItem {:value "page-history" :onClick #(page-history/open! title)}
          [:> TimeNowIcon]
          "Page history"]]
        [:> (.-Separator Menu)]
        [:> MenuItem {:value "delete-page" :onClick #(delete! title uid)}
         [:> TrashIcon]
         "Delete page"]]]]]))
