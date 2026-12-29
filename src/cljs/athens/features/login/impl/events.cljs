(ns ^:no-doc athens.features.login.impl.events
  "Asking who is signed in, the forms of the login page, and logging out."
  (:require
    [athens.features.graphs.core        :as graphs]
    [athens.features.notifications.core :as notifications]
    [athens.features.session.core       :as session]
    [athens.features.sync.core          :as sync]
    [athens.lib.logging.core            :as log]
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
  [(rf/inject-cofx ::outcome)]
  (fn [{:keys [db] ::keys [outcome]} [_ server answer]]
    {:fx         (when-let [{:keys [status title text] :or {status "error" title "Single sign-on"}} outcome]
                   [[:toast (clj->js {:status status :title title :description text :duration 10000})]
                    [::forget-outcome! true]])
     :db         (session/signed-in db answer)
     :dispatch-n [(sync/connect server)
                  (graphs/load)
                  [:users/fetch-directory!]]}))


(rf/reg-event-fx
  ::check-failed
  [(rf/inject-cofx ::outcome)]
  (fn [{:keys [db] ::keys [outcome]} [_ {:keys [body]}]]
    (log/info "No active session, showing the login page")
    ;; Boot set the spinner, and the rules of boot that take it away wait for a
    ;; connection, which there is none of.
    {:fx       (when outcome [[::forget-outcome! true]])
     :db       (-> db
                   (cond-> outcome (assoc :auth/error (:text outcome)))
                   (session/signed-out body)
                   (assoc ::first-account? (:bootstrap-available body)))
     :dispatch [:loading/unset]}))


;; The session can end while the page is open. Sessions live in the memory of the
;; server, so a restart of it ends them all.

(rf/reg-event-fx
  ::ended
  (fn [{:keys [db]} _]
    (log/info "Session no longer valid (e.g. after a server restart) - showing the login page")
    {:db       (session/ended db)
     :dispatch [:loading/unset]}))


(sync/on-change! :login-invalid (constantly [[::ended]]))


(rf/reg-event-fx
  ::check-again
  (fn [_ [_ then]]
    {:api {:path       "/auth/session"
           :on-success [::still-signed-in then]
           :on-failure [::ended]}}))


(rf/reg-event-fx
  ::still-signed-in
  (fn [_ [_ then]]
    (when then
      {:dispatch then})))


;; The forms of the login page. A new session opens Athens as a start does.
;; `:auth/error` is also where the forms in Settings say what went wrong.

(rf/reg-event-fx
  ::signed-in
  (fn [_ _]
    {:dispatch [:boot]}))


(defn- send-form
  [db path body]
  {:db  (dissoc db :auth/error)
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
  (fn [db [_ {:keys [body]}]]
    (assoc db :auth/error (or (:detail body) "Something went wrong."))))


(rf/reg-sub ::error (fn [db _] (:auth/error db)))
(rf/reg-sub ::first-account? (fn [db _] (::first-account? db)))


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
      {:db         (session/logged-out db)
       :dispatch-n [(sync/logged-out user-uid)
                    (when user-uid
                      (notifications/forget-remembered user-uid))]})))
