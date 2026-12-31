(ns ^:no-doc athens.features.bottom-bar.view
  "The bottom bar on screen. Only the page frame uses this."
  (:require
    ["/components/BottomBar/NavigationBar" :refer [LayoutNavigationBar]]
    ["/components/MenuParts/PartsBar" :refer [PartsBar]]
    ["/components/utils/isTextField" :refer [isTextField]]
    [athens.features.bottom-bar.core     :as bottom-bar]
    [athens.features.bottom-bar.impl.editing-bar :refer [editing-bar]]
    [athens.features.dictation.core      :as dictation]
    [athens.features.notifications.core  :as notifications]
    [athens.features.pages.core :as pages]
    [athens.lib.dates.core               :as dates]
    [athens.lib.editor-elements.core :as editor-elements]
    [athens.screen :as screen]
    [re-frame.core                       :as rf]
    [reagent.core                        :as r]))


(defn- navigation
  [{:keys [graph menu] panel :notifications}]
  (let [place     {:route-name @(rf/subscribe [:current-route/name])
                   :page-uid   @(rf/subscribe [:current-route/uid])
                   :page-title @(rf/subscribe [:current-route/page-title])
                   :feed-start (pages/first-day)}
        notifying (notifications/enabled?)
        unread    (if notifying (notifications/unread-count) 0)]
    [:> LayoutNavigationBar
     {:graph           (graph)
      :menu            (r/as-element (menu))
      :notifications   (r/as-element (panel))
      :isToday         (bottom-bar/today? place (dates/get-day))
      :notificationsName   (notifications/button-name unread)
      :unreadLabel     (notifications/unread-label unread)
      :onToday         #(pages/open-days!)
      :onSearch        #(rf/dispatch [:athena/toggle])
      :dictation       (some-> (dictation/button) name)
      :onDictate       dictation/press!
      :isNotificationsOpen (notifications/panel-open?)
      :onShowNotifications (when notifying notifications/set-panel-open!)}]))


(defn- other-field?
  "Is `element` somewhere to type that is not a block?"
  [element]
  (and (isTextField element)
       (not (editor-elements/block-editor? element))))


(defn- parts-bar
  [parts]
  (let [{:keys [middle end]} (parts)]
    [:> PartsBar {:end (some-> end r/as-element)}
     middle]))


(defn bottom-bar
  "Puts the bar that `bottom-bar/bar` names on screen. Takes a map:

  - `:parts`: returns what the theme has at the bottom of a wide screen as a map with
    `:middle` and `:end`. It is nil when that is nothing.
  - `:graph`: returns the name and color of the open graph, for the button of the menu.
  - `:menu`: returns the menu that this button opens on a narrow screen.
  - `:notifications`: returns what the button of the notifications opens there.

  'Being edited' is app
  state, not DOM focus, so that the editing bar stays put while an editor
  remounts; another field taking focus ends it."
  [_]
  (let [elsewhere? (r/atom false)
        on-focus   #(reset! elsewhere? (other-field? (.-target %)))]
    (r/create-class
      {:display-name           "bottom-bar"
       :component-did-mount    #(.addEventListener js/document "focusin" on-focus)
       :component-will-unmount #(.removeEventListener js/document "focusin" on-focus)
       :reagent-render
       (fn [{:keys [parts] :as shown}]
         (let [editing-uid @(rf/subscribe [:editing/uid])
               textarea    (when editing-uid
                             @(r/track editor-elements/editor editing-uid))]
           (case (bottom-bar/bar
                   {:coarse?        (screen/coarse-pointer?)
                    :narrow?        (screen/narrow?)
                    :parts?         (some? parts)
                    :editing-block? (boolean (and textarea
                                                  (not @elsewhere?)
                                                  (editor-elements/block-editor? textarea)))})
             :editing    [editing-bar editing-uid textarea]
             :navigation [navigation shown]
             :parts      [parts-bar parts]
             nil)))})))
