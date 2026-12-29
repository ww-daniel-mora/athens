(ns athens.views.app-toolbar
  (:require
    ["/components/AppToolbar/AppToolbar" :refer [AppToolbar]]
    [athens.features.graph.core          :as graph]
    [athens.features.pages.core          :as pages]
    [athens.features.right-sidebar.core  :as right-sidebar]
    [athens.features.themes.core         :as themes]
    [athens.screen                       :as screen]
    [athens.subs]
    [athens.views.menu-parts             :as menu-parts]
    [re-frame.core                       :as rf]
    [reagent.core                        :as r]))


(def ^:private place-name
  "The name of a place that is not one page."
  {:home  "Daily Notes"
   :pages "All Pages"
   :graph "Map"})


(defn app-toolbar
  "The line at the top, and the one under it where the theme has one. `handed` is described
  in `menu-parts`."
  [handed]
  (let [;; An address names a page by its title, or by its uid.
        title   (or @(rf/subscribe [:current-route/page-title])
                    (graph/page-title @(rf/subscribe [:current-route/uid])))
        narrow? (screen/narrow?)
        layout  (themes/layout)
        element #(some-> % r/as-element)]
    [:> AppToolbar
     {:pageName                 (or title (place-name @(rf/subscribe [:current-route/name])))
      :pageMenu                 (when title (r/as-element [pages/page-menu title]))
      :isLeftSidebarOpen        @(rf/subscribe [:left-sidebar/open])
      :isRightSidebarOpen       (right-sidebar/open?)
      :onPressLeftSidebarToggle #(rf/dispatch [:left-sidebar/toggle])
      :onPressSearch            #(rf/dispatch [:athena/toggle])
      :notifications            (r/as-element ((handed :notifications) :toolbar))
      :graphSwitcher            (when (or narrow? (#{:left :top} (:graph layout)))
                                  (r/as-element [menu-parts/part handed :graph :line]))
      :first                    (when-not narrow? (element (menu-parts/first-line handed)))
      :last                     (when-not narrow? (element (menu-parts/last-of-first-line handed)))
      :second                   (when-not narrow? (element (menu-parts/second-line handed)))
      :tools                    (some->> [(when (or narrow? (= :top (:tools layout))) :tools)
                                          ;; A narrow screen has it in the navigation bar.
                                          (when (and (not narrow?) (= :top (:dictate layout))) :dictate)]
                                         (remove nil?)
                                         seq
                                         (into [:<>] (map #(vector menu-parts/part handed % :line)))
                                         r/as-element)}]))
