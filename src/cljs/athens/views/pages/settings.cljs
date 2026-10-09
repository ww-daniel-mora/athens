(ns athens.views.pages.settings
  (:require
    ["/components/SettingsShell/SettingsShell" :refer [SettingsShell]]
    ["/components/utils/ProfileColorPicker" :refer [ProfileColorPicker]]
    ["/components/utils/SimpleAvatar" :refer [SimpleAvatar]]
    ["/components/utils/SimpleSwitch" :refer [SimpleSwitch]]
    ["@chakra-ui/react" :refer [Text Heading Box Flex Field Grid Input
                               NativeSelectRoot NativeSelectField Button
                               PopoverRoot PopoverTrigger PopoverPositioner
                               PopoverContent PopoverBody]]
    [athens.db :refer [default-athens-persist]]
    [athens.events.auth]
    [athens.notifications.registry :as notif-registry]
    [athens.self-hosted.presence.events]
    [athens.subs :as subs]
    [athens.util :as util]
    [athens.views.notifications.delivery :as notif-delivery]
    [re-frame.core :as rf :refer [subscribe dispatch reg-event-fx]]
    [reagent.core :as r]))


;; re-frame

(def feature-flag-enabled?
  "Plain equivalent of the :feature-flags/enabled? sub - see
  athens.subs/feature-flag-enabled?'s docstring for why it lives there
  (athens.db needs it too, and can't require this ns without a cycle)."
  subs/feature-flag-enabled?)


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

;; Design-consistency mechanism (see SETTINGS_SHELL_PLAN.md): every card in
;; this file is one settings-card, so the shape - heading + glance + body,
;; bottom-bordered, last card no border - stays identical everywhere instead
;; of each section re-deriving its own spacing/layout.
(defn settings-card
  [{:keys [title glance help]} & children]
  [:> Grid {:as "section"
            :py 6
            :gap "0.25rem 1.5rem"
            :gridTemplateColumns {:base "1fr" :md "11rem 1fr"}
            :minWidth 0
            :_notLast {:borderBottom "1px solid" :borderColor "separator.divider"}}
   [:> Box
    [:> Heading {:size "sm" :mb 1} title]
    (when glance [:> Text {:fontSize "sm" :color "foreground.secondary"} glance])]
   (into [:> Flex {:direction "column" :gap "0.9rem" :minWidth 0}]
         (concat children
                 (when help
                   [[:> Box {:fontSize "sm" :color "foreground.secondary"} help]])))])


(defn feature-flags-comp
  "Time Controls stays a per-browser preference, same category as Dark
  theme (USER_SETTINGS_PLAN_V3.md). Comments joined the other 6 flags
  as instance-wide server storage instead - a shared collaborative
  feature, not a personal display preference - see instance-features-
  comp below."
  [_ _]
  (let [dark? (subscribe [:theme/dark])]
    (fn [{:keys [time-controls]} update-fn]
      [settings-card {:title "Browser preferences"
                      :glance "This device only"
                      :help "Optional experimental features that aren't ready for prime time - we can't guarantee these will continue working or be supported in the future."}
       [:> (.-Root Field)
        [:> SimpleSwitch {:isChecked @dark?
                          :onChange #(dispatch [:theme/toggle])}
         "Dark theme"]]
       [:> (.-Root Field)
        [:> SimpleSwitch {:isChecked time-controls
                          :onChange #(update-fn :time-controls %)}
         "Time Controls"]]])))


(defn notifications-comp
  "Preferences control LOUDNESS, never existence - a muted type still
  lands in the notification center (build-notification-ops writes it
  unconditionally, once it decides to notify at all), it just doesn't
  toast, OS-notify, or count toward the title badge (see
  athens.views.notifications.delivery). Browser-local, same category as
  Dark theme/Time Controls above (USER_SETTINGS_PLAN_V3.md) - who gets
  loudly interrupted by a notification is a personal preference, not
  shared collaborative state the way the notification content itself is.

  Only lists registry types that are actually stored (mentions/comments/
  assignments) - due-date reminders are derived, never written as a
  notification block (see registry/TYPES' own :due entry), so they don't
  flow through delivery.cljs's arrival watcher yet; their own delivery
  path is separate, later work, and their toggle joins this list once it
  exists rather than being wired to a mechanism that can't act on it.

  update-fn receives a path vector under :notifications (e.g.
  [:types :mentions] or [:toast]) and the new checked? value, matching
  feature-flags-comp's own update-fn shape above."
  [notif-settings update-fn]
  [settings-card {:title "Notifications"
                  :glance "This device only"
                  :help "Muting a type never stops it from landing in your notification center - only whether it also shows a toast, a browser notification, or counts toward the bell's badge."}
   [:> Text {:fontSize "sm" :fontWeight "medium" :color "foreground.secondary"} "Notify me about"]
   (for [[type-key {:keys [label]}] notif-registry/TYPES
         :when (notif-registry/stored? type-key)]
     ^{:key type-key}
     [:> (.-Root Field)
      [:> SimpleSwitch {:isChecked (get-in notif-settings [:types (notif-registry/pref-key type-key)] true)
                        :onChange  #(update-fn [:types (notif-registry/pref-key type-key)] %)}
       label]])
   [:> Text {:fontSize "sm" :fontWeight "medium" :color "foreground.secondary" :mt 2} "How"]
   [:> (.-Root Field)
    [:> SimpleSwitch {:isChecked (get notif-settings :toast true)
                      :onChange  #(update-fn [:toast] %)}
     "Show a toast"]]
   [:> (.-Root Field)
    ;; requestPermission is only honored by most browsers when called
    ;; synchronously from a real user gesture - this onChange IS that
    ;; gesture, so the call happens directly here, not after any
    ;; intervening dispatch/async step (see request-os-permission!'s own
    ;; docstring). Disabled once the browser has already denied it:
    ;; toggling this preference back on wouldn't re-prompt (browsers
    ;; never re-ask after an explicit deny), so leaving the switch live
    ;; would silently promise something that can no longer happen.
    [:> SimpleSwitch {:isChecked (get notif-settings :os false)
                      :disabled  (= "denied" (notif-delivery/os-permission))
                      :onChange  (fn [checked?]
                                   (when checked? (notif-delivery/request-os-permission!))
                                   (update-fn [:os] checked?))}
     "Browser notifications when the tab is hidden"]]])


(defn instance-features-comp
  "Admin-only, instance-wide (docs/adr/0005-adjacent: a new resource, not
  a per-user preference like feature-flags-comp above) - every account
  on this instance sees the same value for these, set here."
  []
  (let [features (subscribe [:auth/instance-features])]
    (fn []
      [settings-card {:title "Experimental features"
                      :glance "Instance-wide"
                      :help "These apply to every account on this instance, not just yours."}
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
         "Cover Photo"]]
       [:> (.-Root Field)
        [:> SimpleSwitch {:isChecked (:comments @features)
                          :onChange #(dispatch [:auth/update-instance-feature! :comments %])}
         "Comments"]]])))


(defn- status-pill
  [{:keys [ok? label]}]
  [:> Flex {:align "center" :gap "0.35rem" :fontSize "xs" :fontWeight "600"
            :color (if ok? "success" "foreground.tertiary")}
   [:> Box {:width "0.4rem" :height "0.4rem" :borderRadius "full"
            :bg (if ok? "success" "foreground.tertiary")}]
   label])


(defn instance-comp
  []
  (dispatch [:admin/fetch-instance-status!])
  (fn []
    (let [{:keys [version assets-backend upload-limit-bytes oidc-enabled?
                  smtp-enabled? metrics-enabled? health]}
          @(subscribe [:admin/instance-status])]
      [settings-card {:title "Instance"
                      :glance "Status & environment"}
       [:> Grid {:gridTemplateColumns "1fr 1fr" :gap "0.75rem 1.5rem"}
        [:> Box
         [:> Text {:fontSize "0.6875rem" :textTransform "uppercase" :letterSpacing "0.05em"
                   :color "foreground.secondary" :fontWeight "600"} "Version"]
         [:> Text {:fontSize "sm" :fontFamily "mono"} version]]
        [:> Box
         [:> Text {:fontSize "0.6875rem" :textTransform "uppercase" :letterSpacing "0.05em"
                   :color "foreground.secondary" :fontWeight "600"} "Assets storage"]
         [:> Text {:fontSize "sm" :fontFamily "mono"}
          (str (name (or assets-backend "disk")) " · "
               (quot (or upload-limit-bytes 0) (* 1024 1024)) " MB limit")]]]
       [:> Flex {:wrap "wrap" :gap "0.5rem"}
        [status-pill {:ok? oidc-enabled? :label (if oidc-enabled? "OIDC on" "OIDC off")}]
        [status-pill {:ok? smtp-enabled? :label (if smtp-enabled? "SMTP configured" "SMTP not configured")}]
        [status-pill {:ok? metrics-enabled? :label (if metrics-enabled? "Metrics on" "Metrics off")}]
        [status-pill {:ok? (:datascript health) :label "DataScript"}]
        [status-pill {:ok? (:fluree health) :label "Fluree"}]
        [status-pill {:ok? (:secure-store health) :label "SecureStore"}]]])))


(defn- color-picker-comp
  [color]
  [:> PopoverRoot {:positioning {:placement "bottom-start"}}
   [:> PopoverTrigger {:asChild true}
    [:> Box {:as "button" :type "button"
             :width "1.5rem" :height "1.5rem" :borderRadius "0.4rem"
             :border "1px solid" :borderColor "separator.divider"
             :bg color :cursor "pointer" :flexShrink 0
             :aria-label "Presence color"}]]
   [:> PopoverPositioner
    [:> PopoverContent {:width "auto"}
     [:> PopoverBody
      [:> ProfileColorPicker
       {:color color
        :onChange (fn [new-color]
                    (dispatch [:settings/update :color new-color])
                    (dispatch [:presence/send-update {:color new-color}]))}]]]]])


(defn account-comp
  []
  (let [user         (subscribe [:auth/current-user])
        color        (subscribe [:color])
        display-name (r/atom nil)]
    (fn []
      (when (nil? @display-name)
        (reset! display-name (:user/display-name @user)))
      [settings-card {:title "Profile"
                      :glance (:user/display-name @user)}
       [:> Flex {:align "center" :gap "0.9rem"}
        [:> SimpleAvatar {:name (:user/display-name @user) :bg @color}]
        [:> Input {:width "12rem"
                   :aria-label "Display name"
                   :value (or @display-name "")
                   :onChange #(reset! display-name (.. % -target -value))}]
        [color-picker-comp @color]]
       [:> Grid {:gridTemplateColumns "1fr 1fr" :gap "0.75rem 1.5rem"}
        [:> Box
         [:> Text {:fontSize "0.6875rem" :textTransform "uppercase" :letterSpacing "0.05em"
                   :color "foreground.secondary" :fontWeight "600"} "Email"]
         [:> Text {:fontSize "sm"} (:user/email @user)]]
        [:> Box
         [:> Text {:fontSize "0.6875rem" :textTransform "uppercase" :letterSpacing "0.05em"
                   :color "foreground.secondary" :fontWeight "600"} "Role"]
         [:> Text {:fontSize "sm"} (name (or (:user/role @user) :member))]]
        [:> Box
         [:> Text {:fontSize "0.6875rem" :textTransform "uppercase" :letterSpacing "0.05em"
                   :color "foreground.secondary" :fontWeight "600"} "Signed in with"]
         [:> Text {:fontSize "sm"} (case (:user/auth-method @user)
                                     :oidc "Single sign-on"
                                     "Password")]]]
       [:> Flex {:gap 2}
        [:> Button {:size "sm" :onClick #(dispatch [:auth/update-profile! @display-name])} "Save name"]
        [:> Button {:size "sm" :variant "outline" :onClick #(dispatch [:auth/logout!])} "Log out"]]])))


(defn- invite-form
  []
  (let [kind  (r/atom "link")
        email (r/atom "")
        role  (r/atom "member")]
    (fn []
      (let [smtp-enabled? @(subscribe [:auth/smtp-enabled?])]
        [:> Flex {:gap 2 :align "center" :wrap "wrap"}
         [:> NativeSelectRoot {:width "8rem"}
          [:> NativeSelectField {:aria-label "Invitation type"
                                 :value @kind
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
          [:> NativeSelectField {:aria-label "Role for the invitation"
                                 :value @role
                                 :onChange #(reset! role (.. % -target -value))}
           [:option {:value "member"} "member"]
           [:option {:value "admin"} "admin"]]]
         [:> Button {:onClick #(dispatch [:auth/invite! @kind @email @role])} "Invite"]]))))


(defn- user-row
  "self? hides Revoke and disables the role select entirely for the
  current actor's own row - the backend (secure-store/revoke-account!
  and update-role!) rejects self-targeting unconditionally too, this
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
                            :onChange #(dispatch [:auth/update-role! uid (.. % -target -value)])}
      [:option {:value "member"} "member"]
      [:option {:value "admin"} "admin"]]]
    (when (and (not self?) (not= status :revoked))
      [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [:auth/revoke! uid])} "Revoke"])]])


(defn- invite-state
  [{:invite/keys [consumed-at revoked-at]}]
  (cond consumed-at :consumed revoked-at :revoked :else :pending))


(defn- invite-row
  [{:invite/keys [uid kind email role email-delivery-status] :as invite}]
  (let [state (invite-state invite)]
    [:> Flex {:key uid :gap 2 :align "center" :py 1 :wrap "wrap"}
     [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true} (or email "Unbound link")]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name kind)]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name role)]
     [:> Text {:flexShrink 0 :color "foreground.secondary"} (name state)]
     (when email-delivery-status
       [:> Text {:flexShrink 0 :color "foreground.secondary"} (name email-delivery-status)])
     (when (= state :pending)
       [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [:auth/revoke-invite! uid])} "Revoke"])
     (when (and (= kind :email) (not= state :consumed))
       [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [:auth/resend-invite! uid])} "Resend"])]))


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
    [:> Button {:size "sm" :variant "ghost" :onClick #(dispatch [:auth/invite-url-dismissed])} "Dismiss"]]])


(defn admin-comp
  []
  (dispatch [:auth/fetch-users!])
  (fn []
    (let [users (subscribe [:auth/users])
          invites (subscribe [:auth/invites])
          invite-url (subscribe [:auth/just-created-invite-url])
          error (subscribe [:auth/error])
          current-uid (:user/uid @(subscribe [:auth/current-user]))]
      [settings-card {:title "Members & invitations"
                      :glance (str (count @users) " members")
                      :help "Invite-only: anyone you invite still needs to accept it before they can log in."}
       (when @invite-url [just-created-invite @invite-url])
       [invite-form]
       (when @error [:> Text {:color "text.error"} @error])
       (into [:> Box] (map (fn [u] ^{:key (:user/uid u)} [user-row u (= current-uid (:user/uid u))]) @users))
       [:> Heading {:size "sm" :mt 2} "Invitations"]
       (into [:> Box] (map (fn [invite] ^{:key (:invite/uid invite)} [invite-row invite]) @invites))])))


(defn- token-row
  [{:api-token/keys [uid prefix display-name status]}]
  [:> Flex {:key uid :gap 2 :align "center" :py 1 :wrap "wrap"}
   [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true} (or display-name prefix)]
   [:> Text {:flexShrink 0 :truncate true :color "foreground.secondary" :fontFamily "mono"} prefix]
   [:> Text {:flexShrink 0 :color "foreground.secondary"} (name (keyword status))]
   (when-not (= (keyword status) :revoked)
     [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [:auth/revoke-token! uid])} "Revoke"])])


(defn- create-token-form
  []
  (let [display-name (r/atom "")]
    (fn []
      [:> Flex {:gap 2 :align "center"}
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
  [:> Box {:p 3 :borderRadius "md" :border "1px solid" :borderColor "separator.divider"}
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
      [settings-card {:title "API access"
                      :glance (str (count @tokens) " tokens")
                      :help "Authenticate requests to the external API (/api/v1) with a token instead of your password. Anyone with a token can act as you, within your role - treat it like a password."}
       (when @just-created [just-created-token-comp @just-created])
       [create-token-form]
       (when @error [:> Text {:color "text.error"} @error])
       (into [:> Box] (map (fn [t] ^{:key (:api-token/uid t)} [token-row t]) @tokens))])))


(defn reset-settings-comp
  [reset-fn]
  [settings-card {:title "Reset browser preferences"
                  :help "Restores theme and other local display preferences on this browser to their defaults. Your account, graph content, tokens, and membership are untouched - this never deletes or affects anything on the server."}
   [:> Button {:onClick reset-fn}
    "Reset to defaults"]])


(defn page
  []
  (let [{:keys [feature-flags notifications]} @(subscribe [:settings])
        admin? @(subscribe [:auth/admin?])
        open?  @(subscribe [:settings/open?])]
    [:> SettingsShell
     {:open           (boolean open?)
      :onOpenChange   (fn [open] (when-not open (dispatch [:settings/toggle-open])))
      :isAdmin        (boolean admin?)
      :userPanel      (r/as-element
                        [:<>
                         [account-comp]
                         [tokens-comp]
                         [feature-flags-comp feature-flags (fn [k checked?] (dispatch [:settings/update-in [:feature-flags k] checked?]))]
                         [notifications-comp notifications (fn [path checked?] (dispatch [:settings/update-in (into [:notifications] path) checked?]))]
                         [reset-settings-comp #(dispatch [:settings/reset])]])
      :adminPanel     (when admin?
                        (r/as-element
                          [:<>
                           [admin-comp]
                           [instance-features-comp]
                           [instance-comp]]))}]))
