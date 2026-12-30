(ns ^:no-doc athens.features.login.view
  "What login draws: the login page, and your card in Settings. The page frame shows the
  login page in place of the app while nobody is signed in. Its addresses, `#/login` and
  `#/invite/TOKEN`, are not routes of the router."
  (:require
    ["/components/SettingsShell/SavedInput" :refer [SavedInput]]
    ["/components/utils/ProfileColorPicker" :refer [ProfileColorPicker]]
    ["/components/utils/SimpleAvatar" :refer [SimpleAvatar]]
    ["@chakra-ui/react" :refer [Box Button Container Field Flex Grid
                                Heading Input PopoverBody PopoverContent
                                PopoverPositioner PopoverRoot PopoverTrigger
                                Stack Text]]
    [athens.features.login.core        :as login]
    [athens.features.login.impl.events :as events]
    [athens.features.session.core      :as session]
    [athens.lib.settings-card.core     :as settings-card]
    [athens.self-hosted.presence.events]
    [athens.subs]
    [re-frame.core                     :refer [dispatch subscribe]]
    [reagent.core                      :as r]))


(defn- invite-path?
  []
  (re-find #"^#/invite/" (.. js/window -location -hash)))


(defn- invite-token
  []
  (second (re-find #"^#/invite/(.+)$" (.. js/window -location -hash))))


(defn- auth-shell
  [heading & children]
  [:> Container {:maxW "sm" :py 24}
   [:> Stack {:gap 6}
    [:> Heading {:size "lg"} heading]
    (into [:> Stack {:gap 4}] children)]])


(defn- error-message
  []
  (let [error (subscribe [::events/error])]
    (fn []
      (when @error
        [:> Text {:color "error"} @error]))))


(defn- form
  "Submits with Enter as well as with its button."
  [on-submit button-label & children]
  [:form {:on-submit (fn [e]
                       (.preventDefault e)
                       (on-submit))}
   (into [:> Stack {:gap 4}]
         (concat children
                 [[error-message]
                  [:> Button {:type "submit" :colorPalette "blue"} button-label]]))])


(defn- field
  "value is an atom. props go to the input."
  [label value props & help]
  [:> (.-Root Field)
   [:> (.-Label Field) label]
   (into [:<>] help)
   [:> Input (merge {:value        @value
                     :on-change    #(reset! value (.. % -target -value))
                     :enterKeyHint "go"}
                    props)]])


(def ^:private email-props
  {:type "email" :name "email" :autoComplete "username"})


(def ^:private new-password-props
  {:type "password" :name "password" :autoComplete "new-password"})


(defn- oidc-link
  [href]
  (when (session/can? :single-sign-on)
    [:> Button {:as "a" :href href :variant "outline"}
     "Continue with OIDC"]))


(defn- login-form
  []
  (let [email    (r/atom "")
        password (r/atom "")]
    (fn []
      [:<>
       [form #(dispatch [::events/log-in @email @password]) "Log in"
        [field "Email" email email-props]
        [field "Password" password {:type "password" :name "password" :autoComplete "current-password"}]]
       [oidc-link "/oidc/login"]])))


(defn- bootstrap-form
  []
  (let [email           (r/atom "")
        password        (r/atom "")
        display-name    (r/atom "")
        bootstrap-token (r/atom "")]
    (fn []
      [:<>
       [:> Text {:color "foreground.secondary"}
        "No account exists on this instance yet. The first account you create becomes an admin."]
       [form #(dispatch [::events/create-first-account @email @password @display-name @bootstrap-token]) "Create admin account"
        [field "Name" display-name {:name "name" :autoComplete "name"}]
        [field "Email" email email-props]
        [field "Password" password new-password-props]
        [field "Setup token" bootstrap-token {:name "bootstrap-token" :autoComplete "off"}
         [:> Text {:fontSize "sm" :color "foreground.secondary"}
          "It shows that you run this server. The notes of the Helm install print the command that shows it. Without Helm, it is in the server's startup log, unless you set one yourself."]]]])))


(defn- login-page
  []
  (let [bootstrap? (subscribe [::events/first-account?])]
    (fn []
      [auth-shell "Log in to Athens"
       (if @bootstrap? [bootstrap-form] [login-form])])))


(defn- invite-page
  []
  (let [token        (invite-token)
        email        (r/atom "")
        password     (r/atom "")
        display-name (r/atom "")]
    (fn []
      [auth-shell "Accept your invite"
       [form #(dispatch [::events/accept-invite token @email @password @display-name]) "Set password and continue"
        [field "Name" display-name {:name "name" :autoComplete "name"}]
        [field "Email" email email-props]
        [field "Password" password new-password-props]]
       [oidc-link (str "/oidc/invite?invite-token=" (js/encodeURIComponent token))]])))


(defn page
  "Draws the form that the address asks for. An address of an invite gives the form that
  accepts it. Any other address gives the login, or the first account while this Athens
  has none."
  []
  (if (invite-path?)
    [invite-page]
    [login-page]))


;; Your card in Settings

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
        error    (subscribe [::events/connect-error])]
    (fn [_]
      [:> Box {:as "form"
               :p 3 :borderRadius "md" :border "1px solid" :borderColor "separator.divider"
               :onSubmit (fn [e]
                           (.preventDefault e)
                           (dispatch [::events/connect @password]))}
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
      (when (and (session/can? :single-sign-on)
                 (= :password (:user/auth-method (session/me))))
        (if @open?
          [connect-form #(reset! open? false)]
          [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start" :onClick #(reset! open? true)}
           "Connect single sign-on"])))))


(defn profile
  "Draws your card in Settings: your name, single sign-on, and log out."
  []
  (let [color (subscribe [:color])
        error (subscribe [::events/profile-error])]
    (fn []
      (let [user (session/me)]
        [settings-card/card {}
         [:> Flex {:align "center" :gap "0.9rem"}
          [:> SimpleAvatar {:name (:user/display-name user) :bg @color}]
          (if (= :oidc (:user/auth-method user))
            [:> Box {:flex "1 1 0" :minWidth 0}
             [:> Text {:truncate true} (:user/display-name user)]
             [:> Text {:fontSize "sm" :color "foreground.secondary"} "Your name and email come from single sign-on."]]
            [:> SavedInput {:width "12rem"
                            :aria-label "Display name"
                            :value (or (:user/display-name user) "")
                            :onSave #(dispatch [::events/save-name %])}])
          [color-picker-comp @color]]
         [:> Grid {:gridTemplateColumns "1fr 1fr" :gap "0.75rem 1.5rem"}
          [:> Box
           [:> Text {:textStyle "overline" :color "foreground.secondary"} "Email"]
           [:> Text {:fontSize "sm"} (:user/email user)]]
          [:> Box
           [:> Text {:textStyle "overline" :color "foreground.secondary"} "Role"]
           [:> Text {:fontSize "sm"} (name (or (:user/role user) :member))]]
          [:> Box
           [:> Text {:textStyle "overline" :color "foreground.secondary"} "Signed in with"]
           [:> Text {:fontSize "sm"} (case (:user/auth-method user)
                                       :oidc "Single sign-on"
                                       "Password")]]]
         [connect-comp]
         [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start" :onClick #(dispatch (login/log-out))} "Log out"]
         (when @error [:> Text {:color "error"} @error])]))))
