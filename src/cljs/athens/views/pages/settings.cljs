(ns athens.views.pages.settings
  (:require
    ["/components/SettingsShell/SettingsShell" :refer [SettingsShell]]
    ["/components/ThemePicker/ThemePicker" :refer [ThemePicker]]
    ["/components/utils/ProfileColorPicker" :refer [ProfileColorPicker]]
    ["/components/utils/SimpleAvatar" :refer [SimpleAvatar]]
    ["/components/utils/SimpleSwitch" :refer [SimpleSwitch]]
    ["@chakra-ui/react" :refer [Text Heading Box Flex Field Grid Input
                                NativeSelectRoot NativeSelectField Button
                                PopoverRoot PopoverTrigger PopoverPositioner
                                PopoverContent PopoverBody]]
    [athens.db :refer [default-athens-persist]]
    [athens.events.auth]
    [athens.features.graphs.core :as graphs]
    [athens.features.install.core :as install]
    [athens.features.notifications.core :as notifications]
    [athens.features.themes.core :as themes]
    [athens.self-hosted.presence.events]
    [athens.subs]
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
     ::reset-theme nil
     :dispatch [:boot]}))


(rf/reg-fx
  ::reset-theme
  (fn [_]
    (themes/reset-choice!)))


(rf/reg-event-db
  :settings/toggle-open
  (fn [db _]
    (update db :settings/open? not)))


(rf/reg-sub
  :settings/open?
  (fn [db _]
    (:settings/open? db)))


;; Components

;; Every card in this file is a settings-card, so all have one shape: heading,
;; glance and body, with a line below all but the last.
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


(defn browser-preferences-comp
  "What this browser prefers. Features that people share are switched on for the
  whole instance: see instance-features-comp."
  []
  (let [dark? (subscribe [:theme/dark])]
    (fn []
      [settings-card {:title "Browser preferences"
                      :glance "This device only"}
       [:> (.-Root Field)
        [:> SimpleSwitch {:isChecked @dark?
                          :onChange #(dispatch [:theme/toggle])}
         "Dark mode"]]
       [:> ThemePicker
        {:themes   (for [{:keys [id name own?]} (themes/themes)]
                     {:id id :name name :isOwn own? :style (themes/style id (boolean @dark?))})
         :chosen   (themes/chosen)
         :onChoose themes/choose!
         :onAdd    themes/add!
         :onRemove themes/remove!
         :cssOf    themes/css}]])))


(defn- install-comp
  []
  (when (install/offered?)
    [settings-card {:title "Install Athens"
                    :glance "This device only"
                    :help "Athens gets an icon and a window of its own. Your notes stay on the server, so it needs a connection."}
     [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start" :onClick install/install!}
      "Install"]]))


(defn- graphs-comp
  []
  [settings-card {:title "Graphs"
                  :help  "A graph is a set of notes of its own, with its own people. A new one is yours alone."}
   [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start"
               :onClick (fn []
                          (dispatch [:settings/toggle-open])
                          (graphs/show-form! :new))}
    "New graph"]])


(defn notifications-comp
  "How loudly this device tells you. Personal, like Dark mode above,
  unlike the notifications themselves."
  []
  (let [{:keys [types channels]} (notifications/preferences)
        switch-row (fn [{:keys [id label on? blocked?]}]
                     ^{:key id}
                     [:> (.-Root Field)
                      [:> SimpleSwitch {:isChecked on?
                                        :disabled  blocked?
                                        ;; Straight from the click, which the
                                        ;; browser permission prompt needs.
                                        :onChange  #(notifications/set-preference! id %)}
                       label]])]
    [settings-card {:title "Notifications"
                    :glance "This device only"
                    :help "Muting a type never stops it from landing in your notification center — only whether it also shows a toast, a browser notification, or counts toward the bell's badge."}
     [:> Text {:fontSize "sm" :fontWeight "medium" :color "foreground.secondary"} "Notify me about"]
     (map switch-row types)
     [:> Text {:fontSize "sm" :fontWeight "medium" :color "foreground.secondary" :mt 2} "How"]
     (map switch-row channels)]))


(defn instance-features-comp
  "Admin-only, instance-wide (docs/adr/0005-adjacent: a new resource, not
  a per-user preference like browser-preferences-comp above) - every account
  on this instance sees the same value for these, set here."
  []
  (let [features (subscribe [:auth/instance-features])]
    (fn []
      [settings-card {:title "Experimental features"
                      :glance "Instance-wide"
                      :help "These apply to every account on this instance, not just yours."}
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
  [:> Flex {:align "center" :gap "0.35rem" :fontSize "xs" :fontWeight "semibold"
            :color (if ok? "success" "foreground.tertiary")}
   [:> Box {:width "0.4rem" :height "0.4rem" :borderRadius "full"
            :bg (if ok? "success" "foreground.tertiary")}]
   label])


(defn instance-comp
  []
  (dispatch [:admin/fetch-instance-status!])
  (fn []
    (let [{:keys [version assets-backend upload-limit-bytes oidc-enabled
                  smtp-enabled metrics-enabled health]}
          @(subscribe [:admin/instance-status])]
      [settings-card {:title "Instance"
                      :glance "Status & environment"}
       [:> Grid {:gridTemplateColumns "1fr 1fr" :gap "0.75rem 1.5rem"}
        [:> Box
         [:> Text {:textStyle "overline" :color "foreground.secondary"} "Version"]
         [:> Text {:fontSize "sm" :fontFamily "mono"} version]]
        [:> Box
         [:> Text {:textStyle "overline" :color "foreground.secondary"} "Assets storage"]
         [:> Text {:fontSize "sm" :fontFamily "mono"}
          (str (name (or assets-backend "disk")) " · "
               (quot (or upload-limit-bytes 0) (* 1024 1024)) " MB limit")]]]
       [:> Flex {:wrap "wrap" :gap "0.5rem"}
        [status-pill {:ok? oidc-enabled :label (if oidc-enabled "OIDC on" "OIDC off")}]
        [status-pill {:ok? smtp-enabled :label (if smtp-enabled "SMTP configured" "SMTP not configured")}]
        [status-pill {:ok? metrics-enabled :label (if metrics-enabled "Metrics on" "Metrics off")}]
        [status-pill {:ok? (:datascript health) :label "DataScript"}]
        [status-pill {:ok? (:op-log health) :label "Change log"}]
        [status-pill {:ok? (:secure-store health) :label "SecureStore"}]]])))


(defn- color-picker-comp
  [color]
  [:> PopoverRoot {:positioning {:placement "bottom-start"}}
   [:> PopoverTrigger {:asChild true}
    ;; The swatch keeps its size; under a finger the button around it grows.
    [:> Box {:as "button" :type "button"
             :layerStyle "touchTarget" :justifyContent "center"
             :width "1.5rem" :height "1.5rem" :cursor "pointer" :flexShrink 0
             :aria-label "Presence color"}
     [:> Box {:as "span" :display "block" :width "1.5rem" :height "1.5rem"
              :borderRadius "md" :border "1px solid" :borderColor "separator.divider"
              :bg color}]]]
   [:> PopoverPositioner
    [:> PopoverContent {:width "auto"}
     [:> PopoverBody
      [:> ProfileColorPicker
       {:color color
        :onChange (fn [new-color]
                    (dispatch [:settings/update :color new-color])
                    (dispatch [:presence/send-update {:color new-color}]))}]]]]])


(defn- connect-form
  "It cannot be undone, so it says what changes, and asks for the password."
  [close]
  (let [password (r/atom "")
        error    (subscribe [:auth/connect-error])]
    (fn [_]
      [:> Box {:as "form"
               :p 3 :borderRadius "md" :border "1px solid" :borderColor "separator.divider"
               :onSubmit (fn [e]
                           (.preventDefault e)
                           (dispatch [:auth/connect! @password]))}
       [:> Text {:fontSize "sm" :mb 3}
        "You log in at your single sign-on service once, and from then on only there: your password here stops working. Your role, your writing and your API tokens stay."]
       [:> (.-Root Field) {:mb 3}
        [:> (.-Label Field) "Your password"]
        [:> Input {:type "password"
                   :name "password"
                   :autoComplete "current-password"
                   :autoFocus true
                   :required true
                   :enterKeyHint "go"
                   :maxWidth "16rem"
                   :value @password
                   :onChange #(reset! password (.. % -target -value))}]]
       (when @error [:> Text {:color "error" :role "alert" :mb 3} @error])
       [:> Flex {:gap 2}
        [:> Button {:size "sm" :type "submit"} "Continue"]
        [:> Button {:size "sm" :variant "ghost" :onClick close} "Cancel"]]])))


(defn- connect-comp
  "Only for an account with a password, where there is something to connect it to."
  []
  (let [open? (r/atom false)]
    (fn []
      (when (and @(subscribe [:auth/oidc-enabled?])
                 (= :password (:user/auth-method @(subscribe [:auth/current-user]))))
        (if @open?
          [connect-form #(reset! open? false)]
          [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start" :onClick #(reset! open? true)}
           "Connect single sign-on"])))))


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
                   :enterKeyHint "done"
                   :aria-label "Display name"
                   :value (or @display-name "")
                   :onChange #(reset! display-name (.. % -target -value))}]
        [color-picker-comp @color]]
       [:> Grid {:gridTemplateColumns "1fr 1fr" :gap "0.75rem 1.5rem"}
        [:> Box
         [:> Text {:textStyle "overline" :color "foreground.secondary"} "Email"]
         [:> Text {:fontSize "sm"} (:user/email @user)]]
        [:> Box
         [:> Text {:textStyle "overline" :color "foreground.secondary"} "Role"]
         [:> Text {:fontSize "sm"} (name (or (:user/role @user) :member))]]
        [:> Box
         [:> Text {:textStyle "overline" :color "foreground.secondary"} "Signed in with"]
         [:> Text {:fontSize "sm"} (case (:user/auth-method @user)
                                     :oidc "Single sign-on"
                                     "Password")]]]
       [connect-comp]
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
  [{:invite/keys [consumed-at revoked-at expires-at]}]
  (cond
    consumed-at :consumed
    revoked-at  :revoked
    (<= (js/Date.parse expires-at) (js/Date.now)) :expired
    :else       :pending))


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
     (when (#{:pending :expired} state)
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
  (dispatch [:auth/fetch-invites!])
  (fn []
    (let [users (subscribe [:auth/users])
          invites (subscribe [:auth/invites])
          invite-url (subscribe [:auth/just-created-invite-url])
          error (subscribe [:auth/error])
          current-uid (:user/uid @(subscribe [:auth/current-user]))]
      [settings-card {:title "Members & invitations"
                      :glance (let [n (count @users)] (str n (if (= 1 n) " member" " members")))
                      :help "Invite-only: anyone you invite still needs to accept it before they can log in."}
       (when @invite-url [just-created-invite @invite-url])
       [invite-form]
       (when @error [:> Text {:color "error"} @error])
       (into [:> Box] (map (fn [u] ^{:key (:user/uid u)} [user-row u (= current-uid (:user/uid u))]) @users))
       [:> Heading {:size "sm" :mt 2} "Invitations"]
       (into [:> Box] (map (fn [invite] ^{:key (:invite/uid invite)} [invite-row invite]) @invites))])))


(def ^:private token-access-names
  {:read "read" :write "read and write"})


(defn- token-row
  [{:token/keys [uid prefix display-name access status]}]
  [:> Flex {:key uid :gap 2 :align "center" :py 1 :wrap "wrap"}
   [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true} (or display-name prefix)]
   [:> Text {:flexShrink 0 :truncate true :color "foreground.secondary" :fontFamily "mono"} prefix]
   [:> Text {:flexShrink 0 :color "foreground.secondary"} (token-access-names access)]
   [:> Text {:flexShrink 0 :color "foreground.secondary"} (name status)]
   (when-not (= status :revoked)
     [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [:auth/revoke-token! uid])} "Revoke"])])


(defn- create-token-form
  []
  (let [display-name (r/atom "")
        access       (r/atom :read)]
    (fn []
      [:> Flex {:gap 2 :align "center" :wrap "wrap"}
       [:> Input {:placeholder "Token name (optional)"
                  :enterKeyHint "done"
                  :width       "16rem"
                  :value       @display-name
                  :onChange    #(reset! display-name (.. % -target -value))}]
       [:> NativeSelectRoot {:width "10rem"}
        (into [:> NativeSelectField {:aria-label "What the token may do"
                                     :value      (name @access)
                                     :onChange   #(reset! access (keyword (.. % -target -value)))}]
              (map (fn [[access title]] [:option {:value (name access)} title]))
              token-access-names)]
       [:> Button {:onClick #(dispatch [:auth/create-token! @display-name @access])} "Create Token"]])))


(defn- copy-token-to-clipboard
  [value]
  (util/copy-to-clipboard! value)
  (util/toast (clj->js {:status "info" :position "top-right" :title "Token copied to clipboard"})))


(defn- just-created-token-comp
  [{:token/keys [value]}]
  [:> Box {:p 3 :borderRadius "md" :border "1px solid" :borderColor "separator.divider"}
   [:> Text {:fontWeight "medium" :mb 1} "Copy this token now — it won't be shown again."]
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
                      :help "Authenticate requests to the external API (/api/v1) with a token instead of your password. Anyone with a token can read your graph, and change it if you allow that, so treat it like a password. No token can change accounts."}
       (when @just-created [just-created-token-comp @just-created])
       [create-token-form]
       (when @error [:> Text {:color "error"} @error])
       (into [:> Box] (map (fn [t] ^{:key (:token/uid t)} [token-row t]) @tokens))])))


(defn reset-settings-comp
  [reset-fn]
  [settings-card {:title "Reset browser preferences"
                  :help "Restores the theme and other local display preferences on this browser to their defaults. Your account, graph content, tokens, and membership are untouched — this never deletes or affects anything on the server."}
   [:> Button {:onClick reset-fn}
    "Reset to defaults"]])


(defn page
  []
  (let [admin? @(subscribe [:auth/admin?])
        open?  @(subscribe [:settings/open?])]
    [:> SettingsShell
     {:open           (boolean open?)
      :onOpenChange   (fn [open] (when-not open (dispatch [:settings/toggle-open])))
      :isAdmin        (boolean admin?)
      :userPanel      (r/as-element
                        [:<>
                         [account-comp]
                         [tokens-comp]
                         [graphs-comp]
                         [browser-preferences-comp]
                         [install-comp]
                         [notifications-comp]
                         [reset-settings-comp #(dispatch [:settings/reset])]])
      :adminPanel     (when admin?
                        (r/as-element
                          [:<>
                           [admin-comp]
                           [instance-features-comp]
                           [instance-comp]]))}]))
