(ns athens.views.app-toolbar
  (:require
    ["/components/AppToolbar/AppToolbar" :refer [AppToolbar]]
    [athens.common-db                    :as common-db]
    [athens.db                           :as db]
    [athens.features.help.core           :as help]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.router                       :as router]
    [athens.self-hosted.presence.views   :refer [toolbar-presence-el]]
    [athens.subs]
    [athens.views.comments.core          :as comments]
    [re-frame.core                       :as rf]
    [reagent.core                        :as r]))


(def name-from-route
  {:home "Daily Notes"
   :graph "Graph"})


(defn location-actions
  "The current-location dropdown's action list, exposed once you've scrolled
  past the page title so page actions stay reachable without scrolling back
  up. Reuses the same events as the page-header `menu-dropdown` (node_page.cljs) -
  a deliberately small starting set (exploratory, meant to grow) rather than
  a full mirror of that menu."
  [title contains-item?]
  (when title
    (clj->js
      [{:type "action"
        :title "Show Local Graph"
        :fn #(right-sidebar/open-item! [:graph title])}
       {:type "action"
        :title "Open in Sidebar"
        :disabled contains-item?
        :fn #(right-sidebar/open-item! [:page title])}])))


(defn app-toolbar
  "`notification-popover` is handed in by the page frame."
  [{:keys [notification-popover]}]
  (let [current-page-title     (rf/subscribe [:current-route/page-title])
        left-open?             (rf/subscribe [:left-sidebar/open])
        right-open?            (right-sidebar/open?)
        help-open?             (help/open?)
        athena-open?           (rf/subscribe [:athena/open])
        show-comments?         (rf/subscribe [:comment/show-comments?])
        route-name             (rf/subscribe [:current-route/name])
        route-uid              (rf/subscribe [:current-route/uid])
        theme-dark             (rf/subscribe [:theme/dark])
        ;; The :page-by-title route (navigating via a [[title]] link) fills
        ;; current-page-title directly; the :page route (e.g. a freshly
        ;; created page, addressed by uid) leaves it nil, so the page's
        ;; title has to come from the uid instead - via get-page-title
        ;; (:node/title), not get-block-string (:block/string, which pages
        ;; don't have; this always returned nil for uid-addressed pages).
        resolved-page-title    (or @current-page-title
                                   (common-db/get-page-title @db/dsdb @route-uid))
        current-page-in-sidebar? (right-sidebar/shows? [:page resolved-page-title])
        on-left-sidebar-toggle #(rf/dispatch [:left-sidebar/toggle])
        on-daily-pages         (fn [_]
                                 (router/nav-daily-notes))
        on-all-pages           (fn [_]
                                 (router/navigate :pages))
        on-graph               (fn [_]
                                 (router/navigate :graph))
        on-settings            (fn [_]
                                 (rf/dispatch [:settings/toggle-open]))
        on-athena              #(rf/dispatch [:athena/toggle])
        on-help                help/toggle!
        on-theme               #(rf/dispatch [:theme/toggle])
        on-right-sidebar       right-sidebar/toggle!]

    [:> AppToolbar
     (merge
       {:currentLocationName       (or resolved-page-title
                                       (name-from-route @route-name))
        :isHelpOpen                help-open?
        :isThemeDark               @theme-dark
        :isLeftSidebarOpen         @left-open?
        :isRightSidebarOpen        right-open?
        :isCommandBarOpen          @athena-open?
        :onPressLeftSidebarToggle  on-left-sidebar-toggle
        :onPressDailyNotes         on-daily-pages
        :onPressAllPages           on-all-pages
        :onPressGraph              on-graph
        :onPressCommandBar         on-athena
        :onPressHelp               on-help
        :onPressThemeToggle        on-theme
        :onPressSettings           on-settings
        :onPressRightSidebarToggle on-right-sidebar
        :currentPageTitle          (or resolved-page-title nil)
        :locationActions           (location-actions resolved-page-title current-page-in-sidebar?)
        :presenceDetails           (r/as-element [toolbar-presence-el])
        :notificationPopover       (r/as-element [:f> notification-popover])}
       (when (comments/enabled?)
         {:isShowComments  @show-comments?
          :onClickComments #(rf/dispatch [:comment/toggle-comments])}))]))
