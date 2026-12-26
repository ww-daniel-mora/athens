(ns ^:no-doc athens.features.bottom-bar.view
  "The bottom bar on screen. Only the page frame uses this."
  (:require
    ["/components/NavigationBar/NavigationBar" :refer [LayoutNavigationBar]]
    [athens.autosize                     :as autosize]
    [athens.features.bottom-bar.core     :as bottom-bar]
    [athens.features.bottom-bar.impl.editing-bar :refer [editing-bar]]
    [athens.features.notifications.core  :as notifications]
    [athens.lib.dates.core               :as dates]
    [athens.router                       :as router]
    [re-frame.core                       :as rf]
    [reagent.core                        :as r]))


(defn- go-today!
  []
  ;; An empty feed starts at today, wherever the person was before.
  (rf/dispatch [:daily-note/reset []])
  (router/navigate :home))


(defn- navigation
  []
  (let [place     {:route-name @(rf/subscribe [:current-route/name])
                   :page-uid   @(rf/subscribe [:current-route/uid])
                   :page-title @(rf/subscribe [:current-route/page-title])}
        notifying (notifications/enabled?)
        unread    (if notifying (notifications/unread-count) 0)]
    [:> LayoutNavigationBar
     {:isToday         (bottom-bar/today? place (dates/get-day))
      :notificationsName (notifications/button-name unread)
      :unreadLabel     (notifications/unread-label unread)
      :onToday         go-today!
      :onSearch        #(rf/dispatch [:athena/toggle])
      :onNotifications (when notifying
                         #(notifications/set-panel-open! true))}]))


(defn- other-field?
  "Is `element` somewhere to type that is not a block?"
  [element]
  (boolean (and element
                (.matches element "input, textarea, [contenteditable=true]")
                (not (.matches element ".block-input-textarea")))))


(defn bottom-bar
  "Puts the bar that `bottom-bar/bar` names on screen. 'Being edited' is app
  state, not DOM focus, so that the editing bar stays put while an editor
  remounts; another field taking focus ends it."
  []
  (let [elsewhere? (r/atom false)
        on-focus   #(reset! elsewhere? (other-field? (.-target %)))]
    (r/create-class
      {:display-name           "bottom-bar"
       :component-did-mount    #(.addEventListener js/document "focusin" on-focus)
       :component-will-unmount #(.removeEventListener js/document "focusin" on-focus)
       :reagent-render
       (fn []
         (let [editing-uid @(rf/subscribe [:editing/uid])
               textarea    (when editing-uid
                             @(r/track autosize/registered-node (str "editable-uid-" editing-uid)))]
           (case (bottom-bar/bar
                   {:coarse?        @(rf/subscribe [:pointer/coarse?])
                    :narrow?        @(rf/subscribe [:viewport/narrow?])
                    :editing-block? (boolean (and textarea
                                                  (not @elsewhere?)
                                                  (.. textarea -classList (contains "block-input-textarea"))))})
             :editing    [editing-bar editing-uid textarea]
             :navigation [navigation]
             nil)))})))
