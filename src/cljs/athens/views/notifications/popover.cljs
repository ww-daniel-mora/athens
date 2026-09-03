(ns athens.views.notifications.popover
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyTitle EmptyIcon EmptyMessage]]
    ["/components/Icons/Icons" :refer [BellIcon ArrowRightIcon]]
    ["/components/Notifications/NotificationItem" :refer [NotificationItem]]
    ["/timeAgo.js" :refer [timeAgo]]
    ["@chakra-ui/react" :refer [Badge Text Box Heading VStack IconButton PopoverBody PopoverTrigger PopoverRoot PopoverPositioner PopoverContent PopoverCloseTrigger PopoverHeader CloseButton Button]]
    [athens.db :as db]
    [athens.notifications.registry :as registry]
    [athens.parse-renderer :as parse-renderer]
    [athens.reactive :as reactive]
    [athens.router :as router]
    [athens.views.notifications.actions :as actions]
    [athens.views.notifications.core :as notifications]
    [re-frame.core :as rf]))


(rf/reg-sub
  :notification/show-popover?
  (fn [db [_]]
    (= true (:notification/show-popover db))))


(rf/reg-event-fx
  :notification/toggle-popover
  (fn [{:keys [db]} [_]]
    (let [current-state (:notification/show-popover db)]
      {:db (assoc db :notification/show-popover (not current-state))})))


(defn inbox-notifications
  "Every renderable, non-archived notification in this user's inbox, as
  typed records. All the property/markup/boolean interpretation happens
  in notifications/notification->record - nothing here re-derives it."
  [db at-username]
  (let [inbox-uid      (notifications/get-inbox-uid-for-user db at-username)
        reactive-inbox (reactive/get-reactive-block-document [:block/uid inbox-uid])]
    (->> (:block/children reactive-inbox)
         (map :db/id)
         (map #(reactive/get-reactive-block-document %))
         (map #(notifications/notification->record db %))
         (filterv (every-pred actions/renderable? actions/inbox?)))))


(defn- ->js-notification
  "The props NotificationItem.tsx expects. Kept to this one function so
  the JS-shaped, string-keyed representation exists only at the component
  boundary rather than being the shape the whole namespace passes around."
  [{:keys [uid read? created-ts parent-uid parent-title]}]
  #js {:id               uid
       :isRead           read?
       :notificationTime (when created-ts (timeAgo created-ts))
       :object           #js {:name      parent-title
                              :parentUid parent-uid}})


(defn on-click-notification-item
  [parent-uid notification-uid]
  (router/navigate-uid parent-uid)
  (notifications/set-flag! notification-uid :read? true))


(defn- notification-row
  [{:keys [uid type author body deleted?] :as notification}]
  [:> NotificationItem
   {:notification   (->js-notification notification)
    :onOpenItem     on-click-notification-item
    :onMarkAsRead   #(notifications/set-flag! % :read? true)
    :onMarkAsUnread #(notifications/set-flag! % :read? false)
    :onArchive      #(notifications/set-flag! % :archived? true)}
   [:> Text {:fontWeight "bold" :noOfLines 2 :fontSize "sm"}
    (str author " " (registry/verb type))]
   [:> Text
    (if deleted?
      ;; The trigger block is gone. Previously this rendered as silently
      ;; blank text, because the body was looked up live and a missing
      ;; block just yielded nil.
      [:> Text {:as "span" :color "foreground.secondary" :fontStyle "italic"}
       (if (seq body) body "(deleted)")]
      [parse-renderer/parse-and-render body uid])]])


(defn notifications-popover
  []
  (let [username (rf/subscribe [:username])]
    (fn []
      (let [user-page-title    (str "@" @username)
            notification-list  (inbox-notifications @db/dsdb user-page-title)
            navigate-user-page #(router/navigate-page user-page-title)
            grouped            (group-by :parent-uid notification-list)
            num-notifications  (count notification-list)]

        [:> PopoverRoot {:closeOnInteractOutside false
                         :size "lg"}
         [:> PopoverTrigger {:asChild true}
          [:> Box {:position "relative"}
           [:> IconButton {"aria-label"   "Notifications"
                           :onDoubleClick navigate-user-page
                           :onClick       (fn [e]
                                            (when (.. e -shiftKey)
                                              (rf/dispatch [:right-sidebar/open-item [:node/title user-page-title]])))}
            [:> BellIcon]]
           (when (> num-notifications 0)
             [:> Badge {:position "absolute"
                        :bg "gold"
                        :pointerEvents "none"
                        :color "goldContrast"
                        :right "-3px"
                        :bottom "-1px"
                        :zIndex 1} num-notifications])]]

         [:> PopoverPositioner
          [:> PopoverContent {:maxHeight "calc(var(--app-height) - 4rem)"}
           [:> PopoverCloseTrigger {:asChild true}
            [:> CloseButton]]
           [:> PopoverHeader
            [:> Button {:onClick navigate-user-page}
             "Notifications"
             [:> ArrowRightIcon]]]
           [:> PopoverBody
            [:> VStack {:flexDirection "column"
                        :align "stretch"
                        :overflowY "auto"
                        :overscrollBehavior "contain"
                        :gap 6
                        :p 2}
             (doall
               (if (seq grouped)
                 (for [[parent-uid notifs] grouped]
                   ^{:key parent-uid}
                   [:> VStack {:align "stretch"}
                    [:> Heading {:size "xs"
                                 :fontWeight "normal"
                                 :noOfLines 1
                                 :color "foreground.secondary"
                                 :lineHeight "base"
                                 :px 2
                                 :pt 2}
                     [parse-renderer/parse-and-render (or (:parent-title (first notifs)) "") parent-uid]]
                    (for [notification notifs]
                      ^{:key (:uid notification)}
                      [notification-row notification])])

                 [:> Empty {:size "sm" :py 8}
                  [:> EmptyIcon]
                  [:> EmptyTitle "All clear"]
                  [:> EmptyMessage "Unread notifications will appear here."]]))]]]]]))))
