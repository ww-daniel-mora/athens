(ns ^:no-doc athens.features.members.view
  "The card of members and invites in Settings."
  (:require
    ["@chakra-ui/react" :refer [Box Button Flex Heading
                                NativeSelectField NativeSelectIndicator NativeSelectRoot Text]]
    [athens.features.members.core        :as members]
    [athens.features.members.impl.events :as events]
    [athens.features.session.core        :as session]
    [athens.lib.settings-card.core       :as settings-card]
    [re-frame.core                       :refer [dispatch subscribe]]))


(defn- way-to-invite
  "An invite is for one graph, so it is made where the people of that graph are."
  [{:keys [graph on-invite]}]
  (if (= :owner (:role graph))
    [:> Button {:size "sm" :alignSelf "flex-start" :maxWidth "100%" :onClick on-invite}
     [:> Text {:as "span" :truncate true} (str "Invite someone to " (:name graph))]]
    [:> Text {:color "foreground.secondary"} "To invite someone, open a graph that you own."]))


(defn- user-row
  "self? hides Revoke and disables the role select entirely for the
  current actor's own row - the backend (membership/remove!
  and accounts/change!) rejects self-targeting unconditionally too, this
  just keeps the UI from offering a button that always fails. The select is
  also disabled for an admin through a group, as the group decides."
  [{:user/keys [uid email display-name role status admin-by-group]} self?]
  [:> Box {:key uid}
   [:> Flex {:gap 2 :align "center" :py 1 :wrap "wrap"}
    [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true}
     (or display-name email) (when self? " (you)")]
    [:> Text {:flexShrink 0 :color "foreground.secondary"} (if admin-by-group "admin through a group" (name status))]
    [:> NativeSelectRoot {:width "8rem" :flexShrink 0}
     [:> NativeSelectField {:aria-label (str "Role for " (or display-name email))
                            :value (name role)
                            :disabled (or self? admin-by-group (not= status :active))
                            :onChange #(dispatch [::events/update-role uid (.. % -target -value)])}
      [:option {:value "member"} "member"]
      [:option {:value "admin"} "admin"]]
     [:> NativeSelectIndicator]]
    (when (and (not self?) (not= status :revoked))
      [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [::events/revoke uid])} "Revoke"])]])


(defn- invite-row
  [{:invite/keys [uid kind email role graph-name email-delivery-status] :as invite}]
  (let [state (members/invite-state invite)]
    [:> Flex {:key uid :gap 2 :align "center" :py 1 :wrap "wrap"}
     [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true} (or email "Unbound link")]
     [:> Text {:flex "0 1 auto" :minWidth 0 :truncate true :color "foreground.secondary"} (str "to " graph-name)]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name kind)]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name role)]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name state)]
     (when email-delivery-status
       [:> Text {:flexShrink 0 :color "foreground.secondary"} (name email-delivery-status)])
     (when (#{:pending :expired} state)
       [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [::events/revoke-invite uid])} "Revoke"])
     (when (and (= kind :email) (not= state :consumed))
       [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [::events/resend-invite uid])} "Resend"])]))


(defn card
  "Draws the accounts and invites in Settings, for an admin. `:graph` is the open graph, as
  `athens.features.graphs.core` describes it, or nil. `:on-invite` is called to go where
  people are invited to it."
  [_]
  (dispatch [::events/fetch-users])
  (dispatch [::events/fetch-invites])
  (fn [to-invite]
    (let [users (subscribe [::events/users])
          invites (subscribe [::events/invites])
          error (subscribe [::events/error])
          current-uid (:user/uid (session/me))]
      [settings-card/card {:glance (let [n (count @users)] (str n (if (= 1 n) " member" " members")))
                           :help "Only someone with an invite can make an account. An invite is for one graph, and whoever accepts it is in that graph only."}
       [way-to-invite to-invite]
       (when @error [:> Text {:color "error"} @error])
       (into [:> Box] (map (fn [u] ^{:key (:user/uid u)} [user-row u (= current-uid (:user/uid u))]) @users))
       [:> Heading {:size "sm" :mt 2} "Invitations"]
       (into [:> Box] (map (fn [invite] ^{:key (:invite/uid invite)} [invite-row invite]) @invites))])))
