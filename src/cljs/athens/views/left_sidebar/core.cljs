(ns athens.views.left-sidebar.core
  (:require
    ["/components/Icons/Icons" :refer [CalendarNowIcon AllPagesIcon SearchIcon GraphIcon]]
    ["/components/Layout/MainSidebar" :refer [MainSidebar]]
    ["@chakra-ui/react" :refer [Button Flex VStack ButtonGroup Separator]]
    [athens.features.pages.core :as pages]
    [athens.router   :as router]
    [athens.self-hosted.presence.views :as presence]
    [athens.views.left-sidebar.events]
    [athens.views.left-sidebar.pinned-queries :as pinned-queries]
    [athens.views.left-sidebar.shortcuts :as shortcuts]
    [athens.views.left-sidebar.subs :as left-sidebar-subs]
    [re-frame.core   :as rf]
    [re-frame.db :as rf-db]
    [reagent.core    :as r]))


;; Components

(defn route-button
  []
  (fn [is-active? label icon on-click]
    [:> Button {:data-active     (when is-active? true)
                :layerStyle      "menuRow"
                :textAlign       "start"
                :justifyContent  "flex-start"
                :variant         "ghost"
                :onClick         on-click}
     [:span {:style {:display "inline-flex" :marginInlineEnd "0.5rem"}} icon]
     label]))


(defn left-sidebar
  "`notifications` is their row among the ways around the graph."
  [notifications]
  (let [current-route-name (rf/subscribe [:current-route/name])
        on-athena          #(rf/dispatch [:athena/toggle])
        route-name         @current-route-name
        is-open?          (left-sidebar-subs/get-sidebar-open?)]
    [:> MainSidebar {:isMainSidebarOpen is-open?}

     [:<>
      [:> Flex {:flexDirection "column" :gap 6 :alignItems "stretch" :flex "1 1 0" :minHeight 0
                :overflowY "auto" :overscrollBehavior "contain"}

       [:> VStack {:gap 0.5
                   :role "navigation"
                   :alignSelf "stretch"
                   :as ButtonGroup
                   :size "sm"
                   :align "stretch"
                   :px "var(--menu-gutter)"}
        [:> Button {:onClick on-athena
                    :variant "outline"
                    :fontSize "var(--athens-menu-size)"
                    :justifyContent "start"}
         [:span {:style {:display "inline-flex" :marginInlineEnd "0.5rem"}}
          [:> SearchIcon]]
         "Find or Create a Page"]
        [route-button (= route-name :home) "Daily Notes" (r/as-element [:> CalendarNowIcon]) (fn [_]
                                                                                               (pages/open-days! (router/current-route-uid-value @rf-db/app-db)))]
        [route-button (= route-name :pages) "All Pages" (r/as-element [:> AllPagesIcon]) (fn [_]
                                                                                           (router/navigate :pages))]

        [route-button (= route-name :graph) "Map" (r/as-element [:> GraphIcon]) (fn [_]
                                                                                  (router/navigate :graph))]
        notifications]

       [pinned-queries/pinned-queries]

       [:f> shortcuts/global-shortcuts]]

      [:> Flex {:as "footer"
                :align "stretch"
                :flexDirection "column"
                :flex "0 0 auto"
                :pt 1
                :px 2.5
                :pb 2}
       [:> Separator {:mb 2}]
       [presence/account-menu]]]]))
