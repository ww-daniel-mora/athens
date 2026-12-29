(ns athens.views.left-sidebar.shortcuts
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyTitle EmptyIcon EmptyMessage]]
    ["/components/Icons/Icons" :refer [BookmarkIcon]]
    ["/components/SidebarShortcuts/List" :refer [List]]
    ["/components/Widget/Widget" :refer [Widget WidgetHeader WidgetBody WidgetToggle]]
    [athens.features.graph.core :as graph]
    [athens.router :as router]
    [athens.views.left-sidebar.subs :as left-sidebar-subs]
    [re-frame.core :as rf]))


(defn global-shortcuts
  []
  (let [shortcuts (graph/shortcuts)
        ;; An address names a page by its title, or by its uid.
        current-route-page-name (or @(rf/subscribe [:current-route/page-title])
                                    (graph/page-title @(rf/subscribe [:current-route/uid])))
        is-open? (left-sidebar-subs/get-widget-open? "shortcuts")]
    [:> Widget
     {:defaultIsOpen is-open?}
     [:> WidgetHeader {:title "Shortcuts"
                       :pl    6
                       :pr    4}
      [:> WidgetToggle {:onClick #(rf/dispatch [:left-sidebar.widgets/toggle-widget "shortcuts"])}]]

     [:> WidgetBody

      (if (seq shortcuts)


        [:> List {:items              shortcuts
                  :currentPageName    current-route-page-name
                  :onOpenItem         (fn [e [_order page]]
                                        (router/navigate-page page e))
                  :onUpdateItemsOrder (fn [oldIndex newIndex]
                                        (cond
                                          (< oldIndex newIndex) (rf/dispatch [:left-sidebar/drop oldIndex newIndex :after])
                                          (> oldIndex newIndex) (rf/dispatch [:left-sidebar/drop oldIndex newIndex :before])))}]

        [:> Empty {:size "sm" :pr 2 :pl 4}
         [:> EmptyIcon {:Icon BookmarkIcon}]
         [:> EmptyTitle "No shortcuts"]
         [:> EmptyMessage "Add shortcuts to mark important pages in your workspace."]])]]))
