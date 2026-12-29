(ns ^:no-doc athens.features.members.view
  "The card of members and invites in Settings."
  (:require
    ["@chakra-ui/react" :refer [Box Button Flex Heading Input
                                NativeSelectField NativeSelectIndicator NativeSelectRoot Text]]
    [athens.features.members.core        :as members]
    [athens.features.members.impl.events :as events]
    [athens.features.session.core        :as session]
    [athens.lib.settings-card.core       :as settings-card]
    [athens.util                         :as util]
    [re-frame.core                       :refer [dispatch subscribe]]
    [reagent.core                        :as r]))


(defn- invite-form
  []
  (let [kind  (r/atom "link")
        email (r/atom "")
        role  (r/atom "member")]
    (fn []
      (let [smtp-enabled? (session/can? :email)]
        [:> Flex {:gap 2 :align "center" :wrap "wrap"}
         [:> NativeSelectRoot {:width "8rem"}
          [:> NativeSelectField {:aria-label "Invitation type"
                                 :value @kind
                                 :onChange #(reset! kind (.. % -target -value))}
           [:option {:value "link"} "link"]
           (when smtp-enabled?
             [:option {:value "email"} "email"])]
          [:> NativeSelectIndicator]]
         (when (= @kind "email")
           [:> Input {:placeholder "Email to invite"
                      :enterKeyHint "done"
                      :type        "email"
                      :width       "16rem"
                      :value       @email
                      :onChange    #(reset! email (.. % -target -value))}])
         [:> NativeSelectRoot {:width "8rem"}
          [:> NativeSelectField {:aria-label "Role for the invitation"
                                 :value @role
                                 :onChange #(reset! role (.. % -target -value))}
           [:option {:value "member"} "member"]
           [:option {:value "admin"} "admin"]]
          [:> NativeSelectIndicator]]
         [:> Button {:onClick #(dispatch [::events/invite @kind @email @role])} "Invite"]]))))


(defn- user-row
  "self? hides Revoke and disables the role select entirely for the
  current actor's own row - the backend (membership/remove!
  and accounts/change!) rejects self-targeting unconditionally too, this
  just keeps the UI from offering a button that always fails."
  [{:user/keys [uid email display-name role status]} self?]
  [:> Box {:key uid}
   [:> Flex {:gap 2 :align "center" :py 1 :wrap "wrap"}
    [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true}
     (or display-name email) (when self? " (you)")]
    [:> Text {:flexShrink 0 :color "foreground.secondary"} (name status)]
    [:> NativeSelectRoot {:width "8rem" :flexShrink 0}
     [:> NativeSelectField {:aria-label (str "Role for " (or display-name email))
                            :value (name role)
                            :disabled (or self? (not= status :active))
                            :onChange #(dispatch [::events/update-role uid (.. % -target -value)])}
      [:option {:value "member"} "member"]
      [:option {:value "admin"} "admin"]]
     [:> NativeSelectIndicator]]
    (when (and (not self?) (not= status :revoked))
      [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [::events/revoke uid])} "Revoke"])]])


(defn- invite-row
  [{:invite/keys [uid kind email role email-delivery-status] :as invite}]
  (let [state (members/invite-state invite)]
    [:> Flex {:key uid :gap 2 :align "center" :py 1 :wrap "wrap"}
     [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true} (or email "Unbound link")]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name kind)]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name role)]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name state)]
     (when email-delivery-status
       [:> Text {:flexShrink 0 :color "foreground.secondary"} (name email-delivery-status)])
     (when (#{:pending :expired} state)
       [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [::events/revoke-invite uid])} "Revoke"])
     (when (and (= kind :email) (not= state :consumed))
       [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [::events/resend-invite uid])} "Resend"])]))


(defn- just-created-invite
  [url]
  [:> Box {:p 3 :borderRadius "md" :border "1px solid" :borderColor "separator.divider"}
   [:> Text {:fontWeight "medium" :mb 1} "Copy this one-time invitation link now."]
   [:> Text {:fontFamily "mono" :fontSize "sm" :userSelect "all" :wordBreak "break-all" :mb 2} url]
   [:> Flex {:gap 2}
    [:> Button {:size "sm"
                :onClick #(do
                            (util/copy-to-clipboard! url)
                            (util/toast (clj->js {:status "info" :position "top-right"
                                                  :title "Invitation link copied"})))} "Copy"]
    [:> Button {:size "sm" :variant "ghost" :onClick #(dispatch [::events/dismiss-invite-url])} "Dismiss"]]])


(defn card
  "Draws the accounts and invites in Settings, for an admin. A new invite link is shown
  once: the server does not say it again, and the card shows it until it is dismissed."
  []
  (dispatch [::events/fetch-users])
  (dispatch [::events/fetch-invites])
  (fn []
    (let [users (subscribe [::events/users])
          invites (subscribe [::events/invites])
          invite-url (subscribe [::events/invite-url])
          error (subscribe [::events/error])
          current-uid (:user/uid (session/me))]
      [settings-card/card {:glance (let [n (count @users)] (str n (if (= 1 n) " member" " members")))
                           :help "Invite-only: anyone you invite still needs to accept it before they can log in."}
       (when @invite-url [just-created-invite @invite-url])
       [invite-form]
       (when @error [:> Text {:color "error"} @error])
       (into [:> Box] (map (fn [u] ^{:key (:user/uid u)} [user-row u (= current-uid (:user/uid u))]) @users))
       [:> Heading {:size "sm" :mt 2} "Invitations"]
       (into [:> Box] (map (fn [invite] ^{:key (:invite/uid invite)} [invite-row invite]) @invites))])))
