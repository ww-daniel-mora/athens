(ns athens.views.pages.settings
  (:require
    ["/components/utils/SimpleSwitch" :refer [SimpleSwitch]]
    ["@chakra-ui/react" :refer [Text Heading Box Flex Field Grid Input NativeSelectRoot NativeSelectField Button CloseButton Dialog]]
    [athens.db :refer [default-athens-persist]]
    [athens.events.auth]
    [athens.util :as util]
    [re-frame.core :as rf :refer [subscribe dispatch reg-event-fx]]
    [reagent.core :as r]))


;; re-frame

(rf/reg-sub
  :feature-flags/enabled?
  :<- [:feature-flags]
  (fn [a [_ flag]]
    (get a flag)))


(reg-event-fx
  :settings/update
  (fn [{:keys [db]} [_ k v]]
    {:db (assoc-in db [:athens/persist :settings k] v)}))


(reg-event-fx
  :settings/update-in
  (fn [{:keys [db]} [_ ks v]]
    {:db (assoc-in db (into [:athens/persist :settings] ks) v)}))


(reg-event-fx
  :settings/reset
  (fn [{:keys [db]} _]
    {:db (assoc db :athens/persist default-athens-persist)
     :dispatch [:boot]}))


(rf/reg-event-db
  :settings/toggle-open
  (fn [db _]
    (update db :settings/open? not)))


(rf/reg-sub
  :settings/open?
  (fn [db _]
    (:settings/open? db)))


;; Components


(defn title
  [children]
  [:> Heading {:size "md"}
   children])


(defn header
  [children]
  [:> Box {:gridArea "header"} children])


(defn glance
  [children]
  [:> Box children])


(defn form
  [children]
  [:> Box {:gridArea "form"} children])


(defn help
  [children]
  ;; Help content may contain multiple paragraphs. Chakra Text renders a <p>, which made
  ;; those call sites invalid nested <p> markup (a hard React 19 console error).
  [:> Box {:color "foreground.secondary"
           :gridArea "help"} children])


(defn setting-wrapper
  ([children]
   [setting-wrapper {} children])
  ([config children]
   (let [{:keys [disabled] :as _props} config]
     [:> Grid {:as "section"
               :py 7
               :gap "1rem"
               :gridTemplateColumns "12rem 1fr"
               :gridTemplateAreas "'header form'
               'header help'"
               :_first {:borderTop "none"}
               :_notFirst {:borderTop "1px solid"
                           :borderColor "separator.divider"}
               :css {"*" {:opacity (if disabled 0.5 1)}}}
      children])))


(defn feature-flags-comp
  "Comments/Time Controls stay a per-browser preference (docs/adr/0005-
  adjacent: Comments' removal is a separate, not-yet-made decision;
  Time Controls stays browser-local per USER_SETTINGS_PLAN_V3.md). The
  other 6 flags moved to instance-wide server storage, admin-editable
  only - see instance-features-comp below."
  [{:keys [comments time-controls]} update-fn]
  [setting-wrapper
   [:<>
    [header
     [title "Experimental Feature Flags"]]
    [form
     [:<>
      [:> (.-Root Field)
       [:> SimpleSwitch {:isChecked comments
                         :onChange #(update-fn :comments %)}
        "Comments"]]
      [:> (.-Root Field)
       [:> SimpleSwitch {:isChecked time-controls
                         :onChange #(update-fn :time-controls %)}
        "Time Controls"]]]]

    [help
     [:<>
      [:p "Optional experimental features that aren't ready for prime time, but that you can still enable to try out."]
      [:p "We can't guarantee these will continue working or be supported in the future."]]]]])


(defn instance-features-comp
  "Admin-only, instance-wide (docs/adr/0005-adjacent: a new resource, not
  a per-user preference like feature-flags-comp above) - every account
  on this instance sees the same value for these 6, set here."
  []
  (let [features (subscribe [:auth/instance-features])]
    (fn []
      [setting-wrapper
       [:<>
        [header
         [title "Instance Feature Flags"]]
        [form
         [:<>
          [:> (.-Root Field)
           [:> SimpleSwitch {:isChecked (:tasks @features)
                             :onChange #(dispatch [:auth/update-instance-feature! :tasks %])}
            "Tasks"]]
          [:> (.-Root Field)
           [:> SimpleSwitch {:isChecked (:queries @features)
                             :onChange #(dispatch [:auth/update-instance-feature! :queries %])}
            "Queries"]]
          [:> (.-Root Field)
           [:> SimpleSwitch {:isChecked (:reactions @features)
                             :onChange #(dispatch [:auth/update-instance-feature! :reactions %])}
            "Reactions"]]
          [:> (.-Root Field)
           [:> SimpleSwitch {:isChecked (:notifications @features)
                             :onChange #(dispatch [:auth/update-instance-feature! :notifications %])}
            "Notifications"]]
          [:> (.-Root Field)
           [:> SimpleSwitch {:isChecked (:properties @features)
                             :onChange #(dispatch [:auth/update-instance-feature! :properties %])}
            "Properties"]]
          [:> (.-Root Field)
           [:> SimpleSwitch {:isChecked (:cover-photo @features)
                             :onChange #(dispatch [:auth/update-instance-feature! :cover-photo %])}
            "Cover Photo"]]]]

        [help
         [:p "These apply to every account on this instance, not just yours."]]]])))


(defn account-comp
  []
  (let [user         (subscribe [:auth/current-user])
        display-name (r/atom nil)]
    (fn []
      (when (nil? @display-name)
        (reset! display-name (:user/display-name @user)))
      [setting-wrapper
       [:<>
        [header
         [title "Account"]
         [glance (:user/display-name @user)]]
        [form
         [:<>
          [:> Text (str "Role: " (name (or (:user/role @user) :member)))]
          [:> Input {:mt 3
                     :width "16rem"
                     :value (or @display-name "")
                     :onChange #(reset! display-name (.. % -target -value))}]
          [:> Button {:mt 2 :mr 2
                      :onClick #(dispatch [:auth/update-profile! @display-name])} "Save name"]
          [:> Button {:mt 2 :onClick #(dispatch [:auth/logout!])} "Log out"]]]]])))


(defn- invite-form
  []
  (let [kind  (r/atom "link")
        email (r/atom "")
        role  (r/atom "member")]
    (fn []
      (let [smtp-enabled? @(subscribe [:auth/smtp-enabled?])]
        [:> Flex {:gap 2 :align "center" :mb 4 :wrap "wrap"}
         [:> NativeSelectRoot {:width "8rem"}
          [:> NativeSelectField {:value @kind
                                 :onChange #(reset! kind (.. % -target -value))}
           [:option {:value "link"} "link"]
           (when smtp-enabled?
             [:option {:value "email"} "email"])]]
         (when (= @kind "email")
           [:> Input {:placeholder "Email to invite"
                      :type        "email"
                      :width       "16rem"
                      :value       @email
                      :onChange    #(reset! email (.. % -target -value))}])
         [:> NativeSelectRoot {:width "8rem"}
          [:> NativeSelectField {:value @role
                                 :onChange #(reset! role (.. % -target -value))}
           [:option {:value "member"} "member"]
           [:option {:value "admin"} "admin"]]]
         [:> Button {:onClick #(dispatch [:auth/invite! @kind @email @role])} "Invite"]]))))


(defn- user-row
  [{:user/keys [uid email display-name role status]}]
  [:> Box {:key uid}
   [:> Flex {:gap 2 :align "center" :py 1}
    [:> Text {:width "14rem" :truncate true} (or display-name email)]
    [:> Text {:width "6rem" :color "foreground.secondary"} (name status)]
    [:> NativeSelectRoot {:width "8rem"}
     [:> NativeSelectField {:value (name role)
                            :disabled (not= status :active)
                            :onChange #(dispatch [:auth/update-role! uid (.. % -target -value)])}
      [:option {:value "member"} "member"]
      [:option {:value "admin"} "admin"]]]
    (when-not (= status :revoked)
      [:> Button {:size "sm" :onClick #(dispatch [:auth/revoke! uid])} "Revoke"])]])


(defn- invite-state
  [{:invite/keys [consumed-at revoked-at]}]
  (cond consumed-at :consumed revoked-at :revoked :else :pending))


(defn- invite-row
  [{:invite/keys [uid kind email role email-delivery-status] :as invite}]
  (let [state (invite-state invite)]
    [:> Flex {:key uid :gap 2 :align "center" :py 1}
     [:> Text {:width "14rem" :truncate true} (or email "Unbound link")]
     [:> Text {:width "5rem" :color "foreground.secondary"} (name kind)]
     [:> Text {:width "6rem" :color "foreground.secondary"} (name role)]
     [:> Text {:width "6rem" :color "foreground.secondary"} (name state)]
     (when email-delivery-status
       [:> Text {:width "6rem" :color "foreground.secondary"} (name email-delivery-status)])
     (when (= state :pending)
       [:> Button {:size "sm" :onClick #(dispatch [:auth/revoke-invite! uid])} "Revoke"])
     (when (and (= kind :email) (not= state :consumed))
       [:> Button {:size "sm" :onClick #(dispatch [:auth/resend-invite! uid])} "Resend"])]))


(defn- just-created-invite
  [url]
  [:> Box {:mb 4 :p 3 :borderRadius "md" :border "1px solid" :borderColor "separator.divider"}
   [:> Text {:fontWeight "medium" :mb 1} "Copy this one-time invitation link now."]
   [:> Text {:fontFamily "mono" :fontSize "sm" :userSelect "all" :wordBreak "break-all" :mb 2} url]
   [:> Flex {:gap 2}
    [:> Button {:size "sm"
                :onClick #(do
                            (util/copy-to-clipboard! url)
                            (util/toast (clj->js {:status "info" :position "top-right"
                                                 :title "Invitation link copied"})))} "Copy"]
    [:> Button {:size "sm" :variant "ghost" :onClick #(dispatch [:auth/invite-url-dismissed])} "Dismiss"]]])


(defn admin-comp
  []
  (dispatch [:auth/fetch-users!])
  (fn []
    (let [users (subscribe [:auth/users])
          invites (subscribe [:auth/invites])
          invite-url (subscribe [:auth/just-created-invite-url])
          error (subscribe [:auth/error])]
      [setting-wrapper
       [:<>
        [header
         [title "Users"]
         [glance (str (count @users) " accounts")]]
        [form
         [:<>
          (when @invite-url [just-created-invite @invite-url])
          [invite-form]
          (when @error [:> Text {:color "text.error" :mb 2} @error])
          (into [:> Box] (map (fn [u] ^{:key (:user/uid u)} [user-row u]) @users))
          [:> Heading {:size "sm" :mt 5 :mb 2} "Invitations"]
          (into [:> Box] (map (fn [invite] ^{:key (:invite/uid invite)} [invite-row invite]) @invites))]]
        [help
         [:p "Invite-only: anyone you invite still needs to accept it before they can log in."]]]])))


(defn- token-row
  [{:api-token/keys [uid prefix display-name status]}]
  [:> Flex {:key uid :gap 2 :align "center" :py 1}
   [:> Text {:width "9rem" :truncate true} (or display-name prefix)]
   [:> Text {:width "11rem" :truncate true :color "foreground.secondary" :fontFamily "mono"} prefix]
   [:> Text {:width "5rem" :color "foreground.secondary"} (name (keyword status))]
   (when-not (= (keyword status) :revoked)
     [:> Button {:size "sm" :onClick #(dispatch [:auth/revoke-token! uid])} "Revoke"])])


(defn- create-token-form
  []
  (let [display-name (r/atom "")]
    (fn []
      [:> Flex {:gap 2 :align "center" :mb 4}
       [:> Input {:placeholder "Token name (optional)"
                  :width       "16rem"
                  :value       @display-name
                  :onChange    #(reset! display-name (.. % -target -value))}]
       [:> Button {:onClick #(dispatch [:auth/create-token! @display-name])} "Create Token"]])))


(defn- copy-token-to-clipboard
  [value]
  (util/copy-to-clipboard! value)
  (util/toast (clj->js {:status "info" :position "top-right" :title "Token copied to clipboard"})))


(defn- just-created-token-comp
  [{:token/keys [value]}]
  [:> Box {:mb 4 :p 3 :borderRadius "md" :border "1px solid" :borderColor "separator.divider"}
   [:> Text {:fontWeight "medium" :mb 1} "Copy this token now - it won't be shown again."]
   [:> Text {:fontFamily "mono" :fontSize "sm" :userSelect "all" :wordBreak "break-all" :mb 2} value]
   [:> Flex {:gap 2}
    [:> Button {:size "sm" :onClick #(copy-token-to-clipboard value)} "Copy"]
    [:> Button {:size "sm" :variant "ghost" :onClick #(dispatch [:auth/token-value-dismissed])} "Dismiss"]]])


(defn tokens-comp
  []
  (dispatch [:auth/fetch-tokens!])
  (fn []
    (let [tokens       (subscribe [:auth/tokens])
          error        (subscribe [:auth/error])
          just-created (subscribe [:auth/just-created-token])]
      [setting-wrapper
       [:<>
        [header
         [title "API Tokens"]
         [glance (str (count @tokens) " tokens")]]
        [form
         [:<>
          (when @just-created [just-created-token-comp @just-created])
          [create-token-form]
          (when @error [:> Text {:color "text.error" :mb 2} @error])
          (into [:> Box] (map (fn [t] ^{:key (:api-token/uid t)} [token-row t]) @tokens))]]
        [help
         [:<>
          [:p "Authenticate requests to the external API (/api/v1) with a token instead of your password."]
          [:p "Anyone with a token can act as you, within your role - treat it like a password."]]]]])))


(defn reset-settings-comp
  [reset-fn]
  [setting-wrapper
   [:<>
    [header
     [title "Reset browser preferences"]]
    [form
     [:> Button {:onClick reset-fn}
      "Reset browser preferences to defaults"]]
    [help
     [:<> [:> Text "Restores theme and other local display preferences on this browser to their defaults."]
      [:> Text "Your account, graph content, tokens, and membership are untouched - this never deletes or affects anything on the server."]]]]])


(defn page
  []
  (let [{:keys [feature-flags]} @(subscribe [:settings])
        admin? @(subscribe [:auth/admin?])]
    [:> (.-Root Dialog) {:open true
                         :scrollBehavior "inside"
                         :onOpenChange (fn [details] (when-not (.-open details) (dispatch [:settings/toggle-open])))
                         :size "xl"}
     [:> (.-Backdrop Dialog)]
     [:> (.-Positioner Dialog)
      [:> (.-Content Dialog) {:maxWidth "calc(100% - 8rem)"
                              :width "50rem"
                              :my "4rem"}
       [:> (.-Header Dialog)
        {:borderBottom "1px solid" :borderColor "separator.divider"}
        "Settings"
        [:> (.-CloseTrigger Dialog) {:asChild true}
         [:> CloseButton]]]
       [:> (.-Body Dialog) {:flexDirection "column"}
        [:<>
         [account-comp]
         [tokens-comp]
         (when admin? [admin-comp])
         (when admin? [instance-features-comp])
         [feature-flags-comp feature-flags (fn [k checked?] (dispatch [:settings/update-in [:feature-flags k] checked?]))]
         [reset-settings-comp #(dispatch [:settings/reset])]]]]]]))
