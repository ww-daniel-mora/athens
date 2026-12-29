(ns athens.views.app-toolbar
  (:require
    ["/components/AppToolbar/AppToolbar" :refer [AppToolbar]]
    [athens.features.comments.core       :as comments]
    [athens.features.dictation.core      :as dictation]
    [athens.features.graph.core          :as graph]
    [athens.features.pages.core          :as pages]
    [athens.features.right-sidebar.core  :as right-sidebar]
    [athens.self-hosted.presence.views   :as presence]
    [athens.subs]
    [athens.util                         :as util]
    [re-frame.core                       :as rf]
    [reagent.core                        :as r]))


(def ^:private place-name
  "The name of a place that is not one page."
  {:home  "Daily Notes"
   :pages "All Pages"
   :graph "Map"})


(defn app-toolbar
  "`notifications` is the bell, for while the left menu is hidden. `graph-switcher` shows
  which graph is open. The page frame hands both in."
  [{:keys [notifications graph-switcher]}]
  (let [;; An address names a page by its title, or by its uid.
        title (or @(rf/subscribe [:current-route/page-title])
                  (graph/page-title @(rf/subscribe [:current-route/uid])))]
    [:> AppToolbar
     (merge
       {:pageName                  (or title (place-name @(rf/subscribe [:current-route/name])))
        :pageMenu                  (when title (r/as-element [pages/page-menu title]))
        :isLeftSidebarOpen         @(rf/subscribe [:left-sidebar/open])
        :isRightSidebarOpen        (right-sidebar/open?)
        :onPressLeftSidebarToggle  #(rf/dispatch [:left-sidebar/toggle])
        :onPressRightSidebarToggle right-sidebar/toggle!
        :onPressSearch             #(rf/dispatch [:athena/toggle])
        :notifications             (r/as-element notifications)
        :graphSwitcher             (r/as-element graph-switcher)
        :people                    (r/as-element [presence/people-on-page])
        :dictation                 (some-> (dictation/button) name)
        :dictationKeys             (if (util/is-mac?) "⌥M" "Alt+M")
        :onDictate                 dictation/press!}
       (when (comments/enabled?)
         {:isShowComments  (comments/shown?)
          :onClickComments comments/toggle!}))]))
