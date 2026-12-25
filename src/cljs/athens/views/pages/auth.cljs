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
    ["@chakra-ui/react" :refer [Box Button Container Field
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
        [:> Text {:color "text.error"} @error]))))


(defn- input
  "Enter does not submit these forms, so a phone keyboard's action key
  only says it is done."
  [props]
  [:> Input (assoc props :enterKeyHint "done")])


(defn- login-form
  []
  (let [email    (r/atom "")
        password (r/atom "")
        oidc?    (subscribe [:auth/oidc-enabled?])]
    (fn []
      [:> (.-Root Field)
       [:> (.-Label Field) "Email"]
       [input {:type      "email"
               :value     @email
               :on-change #(reset! email (.. % -target -value))}]
       [:> (.-Label Field) {:mt 4} "Password"]
       [input {:type      "password"
               :value     @password
               :on-change #(reset! password (.. % -target -value))}]
       [error-message]
       [:> Button {:mt 4 :colorPalette "blue"
                   :on-click #(dispatch [:auth/login! @email @password])}
        "Log in"]
       (when @oidc?
         [:> Button {:as "a" :href "/oidc/login" :mt 2 :variant "outline"}
          "Continue with OIDC"])])))


(defn- bootstrap-form
  []
  (let [email           (r/atom "")
        password        (r/atom "")
        display-name    (r/atom "")
        bootstrap-token (r/atom "")]
    (fn []
      [:<>
       [:> Text {:color "text.secondary"}
        "No account exists on this instance yet. The first account you create becomes an admin."]
       [:> (.-Root Field)
        [:> (.-Label Field) "Name"]
        [input {:value @display-name :on-change #(reset! display-name (.. % -target -value))}]
        [:> (.-Label Field) {:mt 4} "Email"]
        [input {:type "email" :value @email :on-change #(reset! email (.. % -target -value))}]
        [:> (.-Label Field) {:mt 4} "Password"]
        [input {:type "password" :value @password :on-change #(reset! password (.. % -target -value))}]
        [:> (.-Label Field) {:mt 4} "Bootstrap token"]
        [:> Text {:fontSize "sm" :color "text.secondary"}
         "Find it in the server's startup log, or in the :bootstrap-token setting if you chose one. It proves you control the server itself."]
        [input {:value @bootstrap-token :on-change #(reset! bootstrap-token (.. % -target -value))}]
        [error-message]
        [:> Button {:mt 4 :colorPalette "blue"
                    :on-click #(dispatch [:auth/bootstrap! @email @password @display-name @bootstrap-token])}
         "Create admin account"]]])))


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
        display-name (r/atom "")
        oidc?        (subscribe [:auth/oidc-enabled?])]
    (fn []
      [auth-shell "Accept your invite"
       [:> Box
        [:> (.-Root Field)
         [:> (.-Label Field) "Name"]
         [input {:value @display-name :on-change #(reset! display-name (.. % -target -value))}]
         [:> (.-Label Field) {:mt 4} "Email"]
         [input {:type "email" :value @email :on-change #(reset! email (.. % -target -value))}]
         [:> (.-Label Field) {:mt 4} "Password"]
         [input {:type "password" :value @password :on-change #(reset! password (.. % -target -value))}]
         [error-message]
         [:> Button {:mt 4 :colorPalette "blue"
                     :on-click #(dispatch [:auth/complete-invite! token @email @password @display-name])}
          "Set password and continue"]
         (when @oidc?
           [:> Button {:as "a"
                       :href (str "/oidc/invite?invite-token=" (js/encodeURIComponent token))
                       :mt 2
                       :variant "outline"}
            "Continue with OIDC"])]]])))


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
