(ns athens.views.left-sidebar.shortcuts
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyTitle EmptyIcon]]
    ["/components/Icons/Icons" :refer [BookmarkIcon]]
    ["/components/MainMenu/MenuList" :refer [MenuList]]
    ["/components/SidebarShortcuts/List" :refer [List]]
    ["/components/Widget/Widget" :refer [Widget WidgetHeader WidgetBody WidgetToggle]]
    [athens.features.graph.core :as graph]
    [athens.router :as router]
    [athens.views.left-sidebar.subs :as left-sidebar-subs]
    [re-frame.core :as rf]
    [reagent.core :as r]))


(defn- shortcut-list
  [shortcuts]
  [:> List {:items              shortcuts
            ;; An address names a page by its title, or by its uid.
            :currentPageName    (or @(rf/subscribe [:current-route/page-title])
                                    (graph/page-title @(rf/subscribe [:current-route/uid])))
            :onOpenItem         (fn [e [_order page]]
                                  (router/navigate-page page e))
            :onUpdateItemsOrder (fn [oldIndex newIndex]
                                  (cond
                                    (< oldIndex newIndex) (rf/dispatch [:left-sidebar/drop oldIndex newIndex :after])
                                    (> oldIndex newIndex) (rf/dispatch [:left-sidebar/drop oldIndex newIndex :before])))}])


;; So that a long list leaves room for the tasks.
(def ^:private most-at-first 4)


(defn in-menu
  "The shortcuts in the menu: the first ones, and all of them once it is unfolded."
  []
  (r/with-let [unfolded? (r/atom false)]
              (let [shortcuts (graph/shortcuts)]
                [:> MenuList {:title      "Shortcuts"
                              :count      (count shortcuts)
                              :isLonger   (< most-at-first (count shortcuts))
                              :isUnfolded @unfolded?
                              :onToggle   #(swap! unfolded? not)}
                 [:div {:data-closes true}
                  [shortcut-list (if @unfolded? shortcuts (take most-at-first shortcuts))]]])))


(defn global-shortcuts
  "The shortcuts in the left menu."
  []
  (let [shortcuts (graph/shortcuts)
        is-open? (left-sidebar-subs/get-widget-open? "shortcuts")]
    [:> Widget
     {:defaultIsOpen is-open?}
     [:> WidgetHeader {:title "Shortcuts"
                       :pl    6
                       :pr    4}
      [:> WidgetToggle {:onClick #(rf/dispatch [:left-sidebar.widgets/toggle-widget "shortcuts"])}]]

     [:> WidgetBody

      (if (seq shortcuts)
        [shortcut-list shortcuts]

        [:> Empty {:size "sm" :pr 2 :pl 4}
         [:> EmptyIcon {:Icon BookmarkIcon}]
         [:> EmptyTitle "No shortcuts yet"]])]]))
