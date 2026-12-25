(ns athens.views.notifications.popover
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyTitle EmptyIcon EmptyMessage]]
    ["/components/Icons/Icons" :refer [BellIcon ArrowRightIcon]]
    ["/components/Notifications/NotificationItem" :refer [NotificationItem]]
    ["/timeAgo.js" :refer [timeAgo]]
    ["@chakra-ui/react" :refer [Badge Text Box Heading VStack IconButton PopoverBody PopoverTrigger PopoverRoot PopoverPositioner PopoverContent PopoverCloseTrigger PopoverHeader CloseButton Button]]
    [athens.db :as db]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.notifications.registry :as registry]
    [athens.parse-renderer :as parse-renderer]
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
  "The inbox tab's own slice of notifications/my-notifications: every
  renderable, non-archived one."
  [db at-username]
  (->> (notifications/my-notifications db at-username)
       (filterv (every-pred actions/renderable? actions/inbox?))))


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
   [:> Text {:fontWeight "semibold" :noOfLines 2 :fontSize "sm"}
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
  ;; :auth/current-user, not :username - :username is the legacy per-
  ;; browser localStorage display name (randomly assigned from the greek
  ;; pantheon, athens.db/default-settings), never synced to the real
  ;; authenticated account. build-notification-ops writes every
  ;; notification's recipient inbox keyed by the REAL account's
  ;; :user/display-name (see athens.events.auth/current-user-display-name,
  ;; the same fix applied there) - reading :username here instead meant
  ;; this popover was looking at a *different*, almost always empty,
  ;; inbox than the one notifications actually land in.
  (let [current-user (rf/subscribe [:auth/current-user])]
    (fn []
      (let [user-page-title    (str "@" (:user/display-name @current-user))
            notification-list  (inbox-notifications @db/dsdb user-page-title)
            navigate-user-page #(router/navigate-page user-page-title)
            grouped            (group-by :parent-uid notification-list)
            ;; Unread, not the whole inbox - a badge that never clears
            ;; after you've actually read everything isn't telling you
            ;; anything anymore. Rows for read-but-unarchived items still
            ;; render below; only the count on the bell is unread-only.
            num-notifications  (count (filter actions/unread? notification-list))]

        [:> PopoverRoot {:closeOnInteractOutside false
                         :size "lg"}
         [:> Box {:position "relative"}
          ;; The button itself is the popover trigger: a wrapper Box as the
          ;; trigger would carry aria-expanded/aria-haspopup on a plain div.
          [:> PopoverTrigger {:asChild true}
           [:> IconButton {"aria-label"   (if (pos? num-notifications)
                                            (str "Notifications, " num-notifications " unread")
                                            "Notifications")
                           :onDoubleClick navigate-user-page
                           :onClick       (fn [e]
                                            (when (.. e -shiftKey)
                                              (right-sidebar/open-item! [:page user-page-title])))}
            [:> BellIcon]]]
          (when (> num-notifications 0)
            [:> Badge {:position "absolute"
                       :bg "gold"
                       :pointerEvents "none"
                       :color "goldContrast"
                       :right "-3px"
                       :bottom "-1px"
                       :zIndex 1} num-notifications])]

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
                  [:> EmptyTitle "All caught up"]
                  [:> EmptyMessage "Unread notifications will appear here."]]))]]]]]))))
