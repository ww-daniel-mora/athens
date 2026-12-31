(ns ^:no-doc athens.features.login.impl.events
  "Asking who is signed in, the forms of the login page, the profile card of Settings,
  and logging out."
  (:require
    [athens.features.graphs.core        :as graphs]
    [athens.features.notifications.core :as notifications]
    [athens.features.people.core        :as people]
    [athens.features.session.core       :as session]
    [athens.features.sync.core          :as sync]
    [athens.lib.logging.core            :as log]
    [athens.lib.problem.core            :as problem]
    [athens.lib.saving.core :as saving]
    [athens.util                        :as util]
    [clojure.string                     :as str]
    [re-frame.core                      :as rf]))


;; Single sign-on. The server sends the browser back with what happened in the address
;; (athens.features.single-sign-on.core).

(def ^:private outcomes
  {"connected"       {:status "success"
                      :title  "Your account is connected"
                      :text   "From now on, log in with single sign-on. Your password no longer works."}
   "identity-taken"  {:text "Not connected: another account here already uses that sign-in."}
   "connect-expired" {:text "Not connected: it took too long. Try again in Settings."}
   "cancelled"       {:text "Single sign-on was cancelled."}
   "unavailable"     {:text "The single sign-on service does not answer. Try again later."}
   "missing-invite"  {:text "This invite link is not complete. Ask for a new one."}
   "unverified-address" {:text "The single sign-on service has not confirmed your email address, so you did not get an account. Confirm it there, then try again."}
   "address-taken"   {:text "An account here already has your email address. If it is yours and has a password, log in with it and connect single sign-on in Settings. If not, ask an admin."}
   "not-set-up"      {:text "This Athens has no admin yet. Create that account first."}
   "not-invited"     {:text "No account here uses that sign-in. If you have a password, log in with it and connect single sign-on in Settings. If not, ask an admin for an invite."}})


(rf/reg-cofx
  ::outcome
  (fn [cofx _]
    (assoc cofx ::outcome (get outcomes (.get (js/URLSearchParams. (.. js/window -location -search)) "oidc")))))


;; Said once: reloading the page does not say it again.
(rf/reg-fx
  ::forget-outcome!
  (fn [_]
    (let [url (js/URL. (.. js/window -location -href))]
      (.. url -searchParams (delete "oidc"))
      (.replaceState js/history (.-state js/history) "" url))))


;; A login with single sign-on ends after some days where the provider also says who is in
;; which group. The browser then goes there by itself, and whoever is still logged in there
;; comes back to the same place without being asked for anything.

(def ^:private provider-address "/oidc/login")
(def ^:private renew-key "athens/renew-login")
(def ^:private from-key "athens/renew-login-from")


(defn- here
  []
  (str (.. js/window -location -pathname) (.. js/window -location -search) (.. js/window -location -hash)))


(rf/reg-cofx
  ::renew?
  (fn [cofx _]
    (assoc cofx ::renew? (and (true? (util/local-storage-get renew-key))
                              (not (str/starts-with? (.. js/window -location -hash) "#/invite/"))))))


(rf/reg-fx
  ::renew-later!
  (fn [renew?]
    (util/local-storage-set! renew-key renew?)))


(rf/reg-fx
  ::come-back-here!
  (fn [_]
    (.setItem js/sessionStorage from-key (here))))


(rf/reg-cofx
  ::came-from
  (fn [cofx _]
    (let [from (.getItem js/sessionStorage from-key)]
      (.removeItem js/sessionStorage from-key)
      (assoc cofx ::came-from (when (not= from (here)) from)))))


(defn- renew
  "What to do in place of showing the login page. It is tried once for each login, so a
  browser that comes back and still is not logged in stays here."
  []
  {:fx [[::renew-later! false]
        [::come-back-here! true]
        [:leave-for! {:address provider-address :replace? true}]]})


;; The check at start, in place of connecting at once

(rf/reg-event-fx
  ::check
  (fn [_ [_ server]]
    {:api {:path       "/auth/session"
           :read       session/read-answer
           :on-success [::checked server]
           :on-failure [::check-failed]}}))


(rf/reg-event-fx
  ::checked
  [(rf/inject-cofx ::outcome) (rf/inject-cofx ::came-from)]
  (fn [{:keys [db] ::keys [outcome came-from]} [_ server answer]]
    (if (and came-from (not outcome))
      {:leave-for! {:address came-from :replace? true}}
      {:fx         (into [[::renew-later! (= :oidc (:user/auth-method (:user answer)))]]
                         (when-let [{:keys [status title text] :or {status "error" title "Single sign-on"}} outcome]
                           [[:toast (clj->js {:status status :title title :description text :duration 10000})]
                            [::forget-outcome! true]]))
       :db         (session/signed-in db answer)
       :dispatch-n [(sync/connect server)
                    (graphs/load)
                    (people/load)]})))


(rf/reg-event-fx
  ::check-failed
  [(rf/inject-cofx ::outcome) (rf/inject-cofx ::renew?)]
  (fn [{:keys [db] ::keys [outcome renew?]} [_ {:keys [body]}]]
    (if (and renew? (not outcome) (:oidc-enabled body))
      (renew)
      (do
        (log/info "No active session, showing the login page")
        ;; Boot set the spinner, and the rules of boot that take it away wait for a
        ;; connection, which there is none of.
        {:fx       (when outcome [[::forget-outcome! true]])
         :db       (-> db
                       (cond-> outcome (assoc ::error (:text outcome)))
                       (session/signed-out body)
                       (assoc ::first-account? (:bootstrap-available body)))
         :dispatch [:loading/unset]}))))


;; The session can end while the page is open: after some days, or when an admin takes the
;; account away. The page stays then, as someone may be typing, and shows the login page.

(rf/reg-event-fx
  ::ended
  (fn [{:keys [db]} _]
    (log/info "Session no longer valid, showing the login page")
    {:db       (session/ended db)
     :dispatch [:loading/unset]}))


(rf/reg-event-fx
  ::check-again
  (fn [_ [_ then]]
    {:api {:path       "/auth/session"
           :on-success [::still-signed-in then]
           :on-failure [::ended]}}))


;; The server also refuses a connection to a graph that someone was taken out of. The list
;; of graphs says so then.
(sync/on-change! :login-invalid (fn [_] [[::check-again (graphs/load)]]))


;; The server can have other settings than when the page opened. Without an answer the
;; page keeps what it knows: whether the login is still good is not the question here.

(rf/reg-event-fx
  ::refresh
  (fn [_ _]
    {:api {:path       "/auth/session"
           :read       session/read-answer
           :on-success [::refreshed]
           :on-failure [::not-refreshed]}}))


(rf/reg-event-db
  ::refreshed
  (fn [db [_ answer]]
    (cond-> db
      ;; They may have logged out since.
      (= :signed-in (session/status db)) (session/signed-in answer))))


(rf/reg-event-fx ::not-refreshed (fn [_ _] (log/info "The server did not say what it offers")))


(rf/reg-event-fx
  ::still-signed-in
  (fn [_ [_ then]]
    (when then
      {:dispatch then})))


;; The forms of the login page. A new session opens Athens as a start does.

(rf/reg-event-fx
  ::signed-in
  (fn [_ _]
    {:dispatch [:boot]}))


(defn- send-form
  [db path body]
  {:db  (dissoc db ::error)
   :api {:method     :post
         :path       path
         :body       body
         :on-success [::signed-in]
         :on-failure [::refused]}})


(rf/reg-event-fx
  ::log-in
  (fn [{:keys [db]} [_ email password]]
    (send-form db "/auth/login" {:email email :password password})))


(rf/reg-event-fx
  ::create-first-account
  (fn [{:keys [db]} [_ email password display-name bootstrap-token]]
    (send-form db "/auth/bootstrap" {:email           email
                                     :password        password
                                     :display-name    display-name
                                     :bootstrap-token bootstrap-token})))


(rf/reg-event-fx
  ::accept-invite
  (fn [{:keys [db]} [_ token email password display-name]]
    (send-form db "/auth/complete-invite" {:invite-token token
                                           :email        email
                                           :password     password
                                           :display-name display-name})))


(rf/reg-event-db
  ::refused
  (fn [db [_ response]]
    (assoc db ::error (problem/detail response))))


(rf/reg-sub ::error (fn [db _] (::error db)))
(rf/reg-sub ::first-account? (fn [db _] (::first-account? db)))


;; The profile card of Settings

(rf/reg-sub ::profile-error (fn [db _] (::profile-error db)))


(rf/reg-event-fx
  ::save-name
  (fn [{:keys [db]} [_ display-name]]
    (saving/save (dissoc db ::profile-error)
                 {:method     :patch
                  :path       (str "/users/" (:user/uid (session/me db)))
                  :body       {:display-name display-name}
                  :read       session/read-account
                  :on-success [::name-saved]
                  :on-failure [::name-refused]})))


(rf/reg-event-fx
  ::name-saved
  (fn [{:keys [db]} [_ user]]
    {:db       (session/account-changed db user)
     :dispatch (people/load)}))


(rf/reg-event-db
  ::name-refused
  (fn [db [_ response]]
    (assoc db ::profile-error (problem/detail response))))


;; Connecting an account with a password to single sign-on

(rf/reg-sub ::connect-error (fn [db _] (::connect-error db)))


(rf/reg-event-fx
  ::connect
  (fn [{:keys [db]} [_ password]]
    {:db  (dissoc db ::connect-error)
     :api {:method     :post
           :path       "/auth/connect"
           :body       {:password password}
           :on-success [::connect-allowed]
           :on-failure [::connect-refused]}}))


(rf/reg-event-fx
  ::connect-allowed
  (fn [_ _]
    {:leave-for! {:address provider-address}}))


(rf/reg-event-db
  ::connect-refused
  (fn [db [_ response]]
    (assoc db ::connect-error (problem/detail response))))


;; Logging out

(rf/reg-event-fx
  ::log-out
  (fn [_ _]
    {:dispatch (sync/log-out [::log-out-now])}))


(rf/reg-event-fx
  ::log-out-now
  (fn [_ _]
    {:api {:method     :post
           :path       "/auth/logout"
           :on-success [::logged-out]
           :on-failure [::logged-out]}}))


(rf/reg-event-fx
  ::logged-out
  (fn [{:keys [db]} _]
    (let [user-uid (:user/uid (session/me db))]
      {:fx         [[::renew-later! false]]
       :db         (session/logged-out db)
       :dispatch-n [(sync/logged-out user-uid)
                    (when user-uid
                      (notifications/forget-remembered user-uid))]})))
