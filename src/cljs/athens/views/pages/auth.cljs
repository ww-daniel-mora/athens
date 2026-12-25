(ns athens.views.pages.auth
  "Standalone #/login and #/invite/:token pages. Not part of the reitit
  router (see athens.boot, athens.events.auth) - reachable only through
  athens.views/main reactively rendering standalone-page in place of the
  normal app shell whenever :auth/status is :unauthenticated, the same
  way that component already switches to a loading spinner on :loading?.
  A logged-out visitor never sees the main app shell underneath. Hash-
  fragment paths, like every other route in this app (router.cljs's
  `rfee/start!` uses `{:use-fragment true}`), purely for a legible/
  bookmarkable URL - nothing here actually depends on routing through
  them, unlike the reitit-driven pages. A successful login/bootstrap/
  invite-completion re-dispatches :boot (see :auth/authenticated!),
  which reactively swaps this back out for the normal app - no reload."
  (:require
    ["@chakra-ui/react" :refer [Button Container Field
                                Heading Input Stack Text]]
    [re-frame.core :as rf :refer [dispatch subscribe]]
    [reagent.core :as r]))


(defn login-path?
  []
  (= "#/login" (.. js/window -location -hash)))


(defn invite-path?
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
  (let [error (subscribe [:auth/error])]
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
  (when @(subscribe [:auth/oidc-enabled?])
    [:> Button {:as "a" :href href :variant "outline"}
     "Continue with OIDC"]))


(defn- login-form
  []
  (let [email    (r/atom "")
        password (r/atom "")]
    (fn []
      [:<>
       [form #(dispatch [:auth/login! @email @password]) "Log in"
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
       [form #(dispatch [:auth/bootstrap! @email @password @display-name @bootstrap-token]) "Create admin account"
        [field "Name" display-name {:name "name" :autoComplete "name"}]
        [field "Email" email email-props]
        [field "Password" password new-password-props]
        [field "Bootstrap token" bootstrap-token {:name "bootstrap-token" :autoComplete "off"}
         [:> Text {:fontSize "sm" :color "foreground.secondary"}
          "Find it in the server's startup log, or in the :bootstrap-token setting if you chose one. It proves you control the server itself."]]]])))


(defn login-page
  []
  (let [bootstrap? (subscribe [:auth/bootstrap-available?])]
    (fn []
      [auth-shell "Log in to Athens"
       (if @bootstrap? [bootstrap-form] [login-form])])))


(defn invite-page
  []
  (let [token        (invite-token)
        email        (r/atom "")
        password     (r/atom "")
        display-name (r/atom "")]
    (fn []
      [auth-shell "Accept your invite"
       [form #(dispatch [:auth/complete-invite! token @email @password @display-name]) "Set password and continue"
        [field "Name" display-name {:name "name" :autoComplete "name"}]
        [field "Email" email email-props]
        [field "Password" password new-password-props]]
       [oidc-link (str "/oidc/invite?invite-token=" (js/encodeURIComponent token))]])))


(defn standalone-page
  "Defaults to the login page for anything that isn't an invite link -
  including a bare `/` with no hash at all, e.g. a bookmark, since
  :auth/status only ever becomes :unauthenticated (the one thing that
  gets this rendered at all - see athens.views/main) after a real,
  failed session check, regardless of which URL triggered it."
  []
  (if (invite-path?)
    [invite-page]
    [login-page]))
