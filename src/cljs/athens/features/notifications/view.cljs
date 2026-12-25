(ns ^:no-doc athens.features.notifications.view
  "Notifications on screen: the bell with its popover, the full screen list, and,
  from the moment this is loaded, the toast, title badge and browser
  notification for new arrivals. Only the page frame uses this."
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyTitle EmptyIcon EmptyMessage]]
    ["/components/Icons/Icons" :refer [BellIcon ArrowRightIcon]]
    ["/components/Layout/BackCloses" :refer [BackCloses]]
    ["/components/Notifications/NotificationItem" :refer [NotificationItem]]
    ["/timeAgo.js" :refer [timeAgo]]
    ["@chakra-ui/react" :refer [Badge Text Box Heading VStack IconButton PopoverBody PopoverTrigger PopoverRoot PopoverPositioner PopoverContent PopoverCloseTrigger PopoverHeader CloseButton Button Dialog]]
    [athens.db :as db]
    [athens.features.notifications.core :as notifications]
    [athens.features.notifications.impl.delivery]
    [athens.features.notifications.impl.inbox :as inbox]
    [athens.features.notifications.impl.registry :as registry]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.parse-renderer :as parse-renderer]
    [athens.router :as router]
    [re-frame.core :as rf]))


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


(defn- on-click-notification-item
  [parent-uid notification-uid]
  (router/navigate-uid parent-uid)
  (inbox/set-flag! notification-uid :read? true))


(defn- notification-row
  [{:keys [uid type author body deleted?] :as notification} on-open]
  [:> NotificationItem
   {:notification   (->js-notification notification)
    :onOpenItem     on-open
    :onMarkAsRead   #(inbox/set-flag! % :read? true)
    :onMarkAsUnread #(inbox/set-flag! % :read? false)
    :onArchive      #(inbox/set-flag! % :archived? true)}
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


(defn- inbox
  "The notifications in the list, grouped by the block they open."
  [notification-list on-open]
  [:> VStack {:flexDirection "column"
              :align "stretch"
              :overflowY "auto"
              :overscrollBehavior "contain"
              :gap 6
              :p 2}
   (doall
     (if (seq notification-list)
       (for [[parent-uid notifs] (group-by :parent-uid notification-list)]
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
            [notification-row notification on-open])])

       [:> Empty {:size "sm" :py 8}
        [:> EmptyIcon]
        [:> EmptyTitle "All caught up"]
        [:> EmptyMessage "Unread notifications will appear here."]]))])


(defn- my-inbox
  "The signed in person's page of notifications, and what is listed from it."
  []
  ;; :auth/current-user, not :username - :username is the legacy per-
  ;; browser localStorage display name (randomly assigned from the greek
  ;; pantheon, athens.db/default-settings), never synced to the real
  ;; authenticated account. notification-ops writes every
  ;; notification's recipient inbox keyed by the REAL account's
  ;; :user/display-name (see athens.events.auth/current-user-display-name).
  (let [display-name (:user/display-name @(rf/subscribe [:auth/current-user]))]
    {:user-page (inbox/page-title display-name)
     :listed    (filterv inbox/in-inbox? (inbox/mine @db/dsdb display-name))}))


(defn- title-button
  [user-page on-open]
  [:> Button {:variant "ghost"
              :px 2
              :onClick (fn []
                         (on-open)
                         (router/navigate-page user-page))}
   "Notifications"
   [:> ArrowRightIcon]])


(defn popover
  "The bell and its popover; nothing while the instance has notifications off."
  []
  (let [settings (rf/subscribe [:settings])]
    (fn []
      (when (inbox/enabled?)
        (let [{:keys [user-page listed]} (my-inbox)
              ;; Unread, not the whole inbox - a badge that never clears
              ;; after you've actually read everything isn't telling you
              ;; anything. Read and muted rows still render below.
              num-notifications          (inbox/unread-count listed @settings)]

          [:> PopoverRoot {:closeOnInteractOutside false
                           :size "lg"}
           [:> Box {:position "relative"}
            ;; The button itself is the popover trigger: a wrapper Box as the
            ;; trigger would carry aria-expanded/aria-haspopup on a plain div.
            [:> PopoverTrigger {:asChild true}
             [:> IconButton {"aria-label"   (if (pos? num-notifications)
                                              (str "Notifications, " num-notifications " unread")
                                              "Notifications")
                             :onDoubleClick #(router/navigate-page user-page)
                             :onClick       (fn [e]
                                              (when (.. e -shiftKey)
                                                (right-sidebar/open-item! [:page user-page])))}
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
              [title-button user-page (constantly nil)]]
             [:> PopoverBody
              [inbox listed on-click-notification-item]]]]])))))


(defn panel
  "The notifications over the whole screen, while `notifications/panel-open?`."
  []
  (let [open? (notifications/panel-open?)
        close #(notifications/set-panel-open! false)]
    [:<>
     [:> BackCloses {:open open? :onClose close}]
     ;; Not modal: an item's context menu is rendered outside the dialog.
     [:> (.-Root Dialog) {:open           open?
                          :modal          false
                          :closeOnInteractOutside false
                          :size           "full"
                          :scrollBehavior "inside"
                          :onOpenChange   (fn [details]
                                            (when-not (.-open details)
                                              (close)))}
      [:> (.-Backdrop Dialog)]
      [:> (.-Positioner Dialog)
       [:> (.-Content Dialog) {:as "section"
                               :minHeight "var(--screen-height)"
                               :maxHeight "var(--screen-height)"
                               :pt "var(--safe-area-inset-top)"
                               :pr "var(--safe-area-inset-right)"
                               :pb "var(--safe-area-inset-bottom)"
                               :pl "var(--safe-area-inset-left)"}
        (when open?
          (let [{:keys [user-page listed]} (my-inbox)]
            [:<>
             [:> (.-Header Dialog) {:display "flex"
                                    :alignItems "center"
                                    :justifyContent "space-between"
                                    :px 2
                                    :py 2
                                    :borderBottom "1px solid"
                                    :borderColor "separator.divider"}
              [:> (.-Title Dialog)
               [title-button user-page close]]
              [:> CloseButton {:aria-label "Close notifications"
                               :onClick close}]]
             [:> (.-Body Dialog) {:px 2}
              [inbox listed (fn [parent-uid notification-uid]
                              (close)
                              (on-click-notification-item parent-uid notification-uid))]]]))]]]]))
