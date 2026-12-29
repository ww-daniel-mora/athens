(ns athens.views.left-sidebar.core
  (:require
    ["/components/Layout/MainSidebar" :refer [MainSidebar]]
    ["@chakra-ui/react" :refer [Flex Separator]]
    [athens.features.themes.core :as themes]
    [athens.screen :as screen]
    [athens.views.left-sidebar.events]
    [athens.views.left-sidebar.subs :as left-sidebar-subs]
    [athens.views.menu-parts :as menu-parts]))


(defn left-sidebar
  "The menu at the left, with the parts that the theme has there. On a narrow screen it is
  a drawer with all of them. `handed` is described in `menu-parts`."
  [handed]
  (let [left  (if (screen/narrow?)
                #{:find :days :pages :map :notifications :shortcuts :tasks :account}
                (set (menu-parts/parts-in :left (keys (themes/layout)))))]
    [:> MainSidebar {:isMainSidebarOpen (left-sidebar-subs/get-sidebar-open?)}
     [:<>
      [:> Flex {:flexDirection "column" :gap 6 :alignItems "stretch" :flex "1 1 0" :minHeight 0
                :overflowY "auto" :overscrollBehavior "contain"}
       [menu-parts/rows handed left]]
      (when (left :account)
        [:> Flex {:as "footer"
                  :align "stretch"
                  :flexDirection "column"
                  :flex "0 0 auto"
                  :pt 1
                  :px 2.5
                  :pb 2}
         [:> Separator {:mb 2}]
         [menu-parts/part handed :account :row]])]]))
