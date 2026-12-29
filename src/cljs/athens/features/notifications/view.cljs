(ns ^:no-doc athens.features.notifications.view
  "Notifications on screen: the button with its popover, the full screen list, and,
  from the moment this is loaded, the toast, title badge and browser
  notification for new arrivals. Only the page frame uses this."
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyTitle EmptyIcon EmptyMessage]]
    ["/components/Icons/Icons" :refer [BellIcon ArrowRightIcon]]
    ["/components/Layout/BackCloses" :refer [BackCloses]]
    ["/components/MenuParts/PartButton" :refer [PartButton]]
    ["/components/Notifications/NotificationItem" :refer [NotificationItem]]
    ["/components/utils/fullScreenDialog" :refer [fullScreen]]
    ["/timeAgo.js" :refer [timeAgo]]
    ["@chakra-ui/react" :refer [Badge Text Heading VStack IconButton PopoverBody PopoverTrigger PopoverRoot PopoverPositioner PopoverContent PopoverCloseTrigger PopoverHeader CloseButton Button Dialog Portal]]
    [athens.features.graph.core :as graph]
    [athens.features.notifications.core :as notifications]
    [athens.features.notifications.impl.delivery]
    [athens.features.notifications.impl.inbox :as inbox]
    [athens.features.notifications.impl.registry :as registry]
    [athens.features.people.core :as people]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.parse-renderer :as parse-renderer]
    [athens.router :as router]
    [athens.screen :as screen]
    [athens.views.loading :as loading]))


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
      ;; The trigger block is gone.
      [:> Text {:as "span" :color "foreground.secondary" :fontStyle "italic"}
       (if (seq body) body "(deleted)")]
      [parse-renderer/parse-and-render body uid])]])


(defn- inbox
  "The notifications `listed` of a person, grouped by the block they open."
  [{:keys [user-page listed]} on-open]
  [:> VStack {:flexDirection "column"
              :align "stretch"
              :overflowY "auto"
              :overscrollBehavior "contain"
              :gap 6
              :p 2}
   (doall
     (cond
       (seq listed)
       (for [[parent-uid notifs] (group-by :parent-uid listed)]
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

       (not (graph/loading? :page user-page))
       [:> Empty {:size "sm" :py 8}
        [:> EmptyIcon]
        [:> EmptyTitle "No notifications"]
        [:> EmptyMessage "Mentions, comments and tasks for you show here."]]))
   [loading/lines :page user-page]])


(defn- my-inbox
  "The signed in person's page of notifications, and what is listed from it."
  []
  {:user-page (people/page (people/me))
   :listed    (filterv inbox/in-inbox? (notifications/my-notifications))})


(defn- title-button
  [user-page on-open]
  [:> Button {:variant "ghost"
              :px 2
              :onClick (fn []
                         (on-open)
                         (router/navigate-page user-page))}
   "Notifications"
   [:> ArrowRightIcon]])


(defn- open-beside
  "Opens the list in the right sidebar when `event` has Shift."
  [user-page event]
  (when (.-shiftKey event)
    (right-sidebar/open-item! [:page user-page])))


(defn- menu-row
  [unread props]
  [:> Button (merge {"aria-label"    (notifications/button-name unread)
                     :variant        "ghost"
                     :size           "sm"
                     :fontSize       "var(--athens-menu-size)"
                     :justifyContent "flex-start"}
                    props)
   [:span {:style {:display "inline-flex" :marginInlineEnd "0.5rem"}} [:> BellIcon]]
   "Notifications"
   (when-let [label (notifications/unread-label unread)]
     [:> Badge {:bg "badge" :color "badgeContrast" :marginStart "auto"} (str label " new")])])


(defn- bell
  [unread props]
  [:> IconButton (merge {"aria-label"  (notifications/button-name unread)
                         :variant      "ghost"
                         :colorPalette "subtle"
                         :size         "sm"
                         :position     "relative"}
                        props)
   [:> BellIcon]
   (when-let [label (notifications/unread-label unread)]
     [:> Badge {:position "absolute"
                :bg       "badge"
                :color    "badgeContrast"
                :right    "-3px"
                :bottom   "-1px"
                :zIndex   1} label])])


(defn- part-button
  [shape unread props]
  [:> PartButton (merge {:shape (name shape)
                         :word  "Notifications"
                         :name  (notifications/button-name unread)
                         :icon  BellIcon
                         :badge (notifications/unread-label unread)}
                        props)])


(defn button
  "What opens the notifications; nothing while the instance has them off. `place` is
  `:menu` for a row of the left menu, `:toolbar` for a bell, `:line` for a word at the
  top, or `:bar` for a button of the bar at the bottom. The list opens beside it,
  and on a narrow screen over the whole of it."
  [place]
  (when (notifications/enabled?)
    (let [unread  (notifications/unread-count)
          trigger (case place
                    :menu        menu-row
                    :toolbar     bell
                    (:line :bar) (partial part-button place))]
      (if (screen/narrow?)
        (trigger unread {:onClick #(notifications/set-panel-open! true)})
        (let [{:keys [user-page] :as mine} (my-inbox)]
          [:> PopoverRoot {:closeOnInteractOutside false
                           :positioning #js {:placement (case place :menu "right-start", :bar "top", "bottom-start")}
                           :size "lg"}
           ;; The button itself is the popover trigger: a wrapper Box as the
           ;; trigger would carry aria-expanded/aria-haspopup on a plain div.
           [:> PopoverTrigger {:asChild true}
            (trigger unread {:onDoubleClick #(router/navigate-page user-page)
                             :onClick       #(open-beside user-page %)})]
           [:> Portal
            [:> PopoverPositioner
             [:> PopoverContent {:maxHeight "calc(var(--app-height) - 4rem)"}
              [:> PopoverHeader {:display "flex" :alignItems "center" :justifyContent "space-between"}
               [title-button user-page (constantly nil)]
               [:> PopoverCloseTrigger {:asChild true :position "static"}
                [:> CloseButton {:size "sm" :aria-label "Close notifications"}]]]
              [:> PopoverBody
               [inbox mine on-click-notification-item]]]]]])))))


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
       [:> (.-Content Dialog) (assoc (js->clj fullScreen :keywordize-keys true)
                                     :as "section")
        (when open?
          (let [{:keys [user-page] :as mine} (my-inbox)]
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
              [inbox mine (fn [parent-uid notification-uid]
                            (close)
                            (on-click-notification-item parent-uid notification-uid))]]]))]]]]))
