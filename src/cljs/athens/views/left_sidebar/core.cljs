(ns athens.views.left-sidebar.core
  (:require
    ["/components/Layout/MainSidebar" :refer [MainSidebar]]
    ["@chakra-ui/react" :refer [Box Flex]]
    [athens.features.themes.core :as themes]
    [athens.screen :as screen]
    [athens.views.left-sidebar.events]
    [athens.views.left-sidebar.subs :as left-sidebar-subs]
    [athens.views.main-menu :as main-menu]
    [athens.views.menu-parts :as menu-parts]))


(defn left-sidebar
  "The menu standing open at the left, with the parts that the theme has there. A narrow
  screen has none. `handed` is described in `menu-parts`."
  [handed]
  (when-not (screen/narrow?)
    [:> MainSidebar {:isMainSidebarOpen (left-sidebar-subs/get-sidebar-open?)}
     [:<>
      [:> Flex {:flexDirection "column" :gap 6 :alignItems "stretch" :flex "1 1 0" :minHeight "9rem"
                :overflowY "auto"}
       [menu-parts/rows handed (set (menu-parts/parts-in :left (keys (themes/layout))))]]
      [:> Box {:as "footer" :flex "0 0 auto" :pt 2 :px "var(--menu-gutter)" :pb 3}
       [main-menu/foot]]]]))
