(ns athens.views.app-toolbar
  (:require
    ["/components/AppToolbar/AppToolbar" :refer [AppToolbar]]
    [athens.features.graph.core          :as graph]
    [athens.features.pages.core          :as pages]
    [athens.features.right-sidebar.core  :as right-sidebar]
    [athens.features.themes.core         :as themes]
    [athens.screen                       :as screen]
    [athens.subs]
    [athens.views.main-menu              :as main-menu]
    [athens.views.menu-parts             :as menu-parts]
    [re-frame.core                       :as rf]
    [reagent.core                        :as r]))


(def ^:private place-name
  "The name of a place that is not one page."
  {:pages "All Pages"
   :graph "Graph view"})


(defn app-toolbar
  "The line at the top, and the one under it where the theme has one. `handed` is described
  in `menu-parts`."
  [handed]
  (let [;; An address names a page by its title, or by its uid.
        title   (or @(rf/subscribe [:current-route/page-title])
                    (graph/page-title @(rf/subscribe [:current-route/uid])))
        day     (when-not title (pages/day-at-top))
        named   (or title day)
        narrow? (screen/narrow?)
        layout  (themes/layout)
        element #(some-> % r/as-element)]
    [:> AppToolbar
     {:pageName                 (or named (place-name @(rf/subscribe [:current-route/name])))
      :pageMenu                 (when named (r/as-element ^{:key named} [pages/page-menu named (some? day)]))
      :isPageMenuFixed          (some? title)
      :onPressPageName          pages/scroll-to-title!
      :graph                    (main-menu/here)
      :isLeftSidebarOpen        @(rf/subscribe [:left-sidebar/open])
      :isRightSidebarOpen       (right-sidebar/open?)
      :onPressLeftSidebarToggle #(rf/dispatch [:left-sidebar/toggle])
      :onPressSearch            #(rf/dispatch [:athena/toggle])
      :notifications            (r/as-element ((handed :notifications) :toolbar))
      :door                     (when (and (not narrow?) (#{:left :top} (:graph layout)))
                                  (r/as-element [menu-parts/part handed :graph :line]))
      :first                    (when-not narrow? (element (menu-parts/first-line handed)))
      :second                   (when-not narrow? (element (menu-parts/second-line handed)))
      :tools                    (some->> [(when (or narrow? (= :top (:tools layout))) :tools)
                                          ;; A narrow screen has it in the navigation bar.
                                          (when (and (not narrow?) (= :top (:dictate layout))) :dictate)]
                                         (remove nil?)
                                         seq
                                         (into [:<>] (map #(vector menu-parts/part handed % :line)))
                                         r/as-element)}]))
