(ns athens.views.pages.auth
  "Standalone #/login and #/invite/:token pages. These are NOT part of the
  normal reitit router/boot flow (see athens.boot, athens.events.auth) -
  they're rendered by their own mount path in athens.core, before any
  attempt to check a session or connect to the graph, so a logged-out
  visitor never sees the main app shell (or its loading spinner) at all.
  Hash-fragment paths, like every other route in this app (router.cljs's
  `rfee/start!` uses `{:use-fragment true}`) - the backend only ever
  serves index.html at `/`, so anything else would 404 on a fresh load
  or a refresh, since the fragment portion of a URL is never sent to the
  server. A successful login/bootstrap/invite-completion does a plain
  full-page redirect to `/`, which re-enters athens.core's normal boot
  path with a now-valid session cookie."
  (:require
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [Box Button ChakraProvider Container FormControl
                                FormLabel Heading Input Stack Text]]
    [re-frame.core :as rf :refer [dispatch subscribe]]
    [reagent.core :as r]))


(defn login-path?
  []
  (= "#/login" (.. js/window -location -hash)))


(defn invite-path?
  []
  (re-find #"^#/invite/" (.. js/window -location -hash)))


(defn standalone-auth-path?
  []
  (or (login-path?) (invite-path?)))


(defn- invite-token
  []
  (second (re-find #"^#/invite/(.+)$" (.. js/window -location -hash))))


(defn- auth-shell
  [heading & children]
  [:> ChakraProvider {:theme theme}
   [:> Container {:maxW "sm" :py 24}
    [:> Stack {:spacing 6}
     [:> Heading {:size "lg"} heading]
     (into [:> Stack {:spacing 4}] children)]]])


(defn- error-message
  []
  (let [error (subscribe [:auth/error])]
    (fn []
      (when @error
        [:> Text {:color "text.error"} @error]))))


(defn- login-form
  []
  (let [email    (r/atom "")
        password (r/atom "")]
    (fn []
      [:> FormControl
       [:> FormLabel "Email"]
       [:> Input {:type      "email"
                  :value     @email
                  :on-change #(reset! email (.. % -target -value))}]
       [:> FormLabel {:mt 4} "Password"]
       [:> Input {:type      "password"
                  :value     @password
                  :on-change #(reset! password (.. % -target -value))}]
       [error-message]
       [:> Button {:mt 4 :colorScheme "blue"
                   :on-click #(dispatch [:auth/login! @email @password])}
        "Log in"]])))


(defn- bootstrap-form
  []
  (let [email        (r/atom "")
        password     (r/atom "")
        display-name (r/atom "")]
    (fn []
      [:<>
       [:> Text {:color "text.secondary"}
        "No account exists on this instance yet - the first account you create becomes an admin."]
       [:> FormControl
        [:> FormLabel "Name"]
        [:> Input {:value @display-name :on-change #(reset! display-name (.. % -target -value))}]
        [:> FormLabel {:mt 4} "Email"]
        [:> Input {:type "email" :value @email :on-change #(reset! email (.. % -target -value))}]
        [:> FormLabel {:mt 4} "Password"]
        [:> Input {:type "password" :value @password :on-change #(reset! password (.. % -target -value))}]
        [error-message]
        [:> Button {:mt 4 :colorScheme "blue"
                    :on-click #(dispatch [:auth/bootstrap! @email @password @display-name])}
         "Create admin account"]]])))


(defn login-page
  []
  (dispatch [:auth/check-session!])
  (fn []
    (let [bootstrap? (subscribe [:auth/bootstrap-available?])]
      [auth-shell "Log in to Athens"
       (if @bootstrap? [bootstrap-form] [login-form])])))


(defn invite-page
  []
  (let [token        (invite-token)
        password     (r/atom "")
        display-name (r/atom "")]
    (fn []
      [auth-shell "Accept your invite"
       [:> Box
        [:> FormControl
         [:> FormLabel "Name"]
         [:> Input {:value @display-name :on-change #(reset! display-name (.. % -target -value))}]
         [:> FormLabel {:mt 4} "Password"]
         [:> Input {:type "password" :value @password :on-change #(reset! password (.. % -target -value))}]
         [error-message]
         [:> Button {:mt 4 :colorScheme "blue"
                     :on-click #(dispatch [:auth/complete-invite! token @password @display-name])}
          "Set password and continue"]]]])))


(defn standalone-page
  []
  (cond
    (login-path?)  [login-page]
    (invite-path?) [invite-page]))
