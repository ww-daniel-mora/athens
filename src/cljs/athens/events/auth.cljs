(ns athens.events.auth
  "`re-frame` events and subs for `:auth/*` - login, invite completion,
  bootstrap, logout, and the admin user-management actions. See
  docs/AUTH_DESIGN.md and athens.boot for the pre-connect session check
  this namespace's :auth/check-session-then-boot backs."
  (:require
    [athens.common.logging :as log]
    [re-frame.core          :as rf]))


;; A plain native browser navigation, not an SPA re-frame route change -
;; the target pages (#/login, #/invite/:token) are rendered by a completely
;; separate mount path in athens.core, before any graph/WS connection is
;; attempted, so a full reload is both simpler and correct here (see
;; athens.views.pages.auth). Deferred to the next tick via setTimeout:
;; setting window.location synchronously fires `beforeunload` synchronously
;; too, and athens.listeners' beforeunload handler calls dispatch-sync,
;; which re-frame disallows reentrantly from within the fx handling that
;; got us here - deferring gets us outside that call stack first.
;; A plain href assignment is NOT enough on its own when only the hash
;; differs (e.g. "/" -> "/#/login", or vice versa - every path in this
;; app has the same "/" pathname, only the hash after it varies):
;; browsers treat that as a same-document navigation (just a hashchange,
;; no reload), so athens.core's init - which only ever runs once, at
;; initial script load - would never re-run and pick the standalone auth
;; page mount path. reload() forces an actual full reload, but needs its
;; own tick after the href assignment - calling it in the same tick races
;; the same-document navigation, which hasn't necessarily committed yet,
;; and reload() ends up reloading the OLD address instead.
(rf/reg-fx
  :auth/redirect!
  (fn [path]
    (js/setTimeout
      (fn []
        (set! (.-href js/window.location) path)
        (js/setTimeout #(.reload js/window.location) 0))
      0)))


;; cljs-http decodes JSON bodies with keywordized keys, but the *values*
;; of enum-ish attributes like :user/role/:user/status still arrive as
;; plain strings (e.g. "admin", not :admin) - keywordized once here, at
;; the edge, so every downstream sub/component can compare against
;; keywords normally instead of every call site needing to know this.
(defn- keywordize-user
  [user]
  (cond-> user
    (:user/role user)        (update :user/role keyword)
    (:user/status user)      (update :user/status keyword)
    (:user/auth-method user) (update :user/auth-method keyword)))


;; Subs

(rf/reg-sub
  :auth/current-user
  (fn [db _]
    (:auth/current-user db)))


(rf/reg-sub
  :auth/admin?
  :<- [:auth/current-user]
  (fn [user _]
    (= :admin (:user/role user))))


(rf/reg-sub
  :auth/error
  (fn [db _]
    (:auth/error db)))


(rf/reg-sub
  :auth/bootstrap-available?
  (fn [db _]
    (:auth/bootstrap-available? db)))


(rf/reg-sub
  :auth/users
  (fn [db _]
    (:auth/users db)))


;; Pre-connect session check, wired into athens.boot's async-flow as the
;; :first-dispatch in place of a direct :remote/connect!.

(rf/reg-event-fx
  :auth/check-session-then-boot
  (fn [_ [_ selected-db]]
    {:http {:url        "/auth/session"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:auth/session-checked selected-db]
            :on-failure [:auth/session-check-failed selected-db]}}))


(rf/reg-event-fx
  :auth/session-checked
  (fn [{:keys [db]} [_ selected-db user]]
    {:db       (assoc db :auth/current-user (keywordize-user user))
     :dispatch [:remote/connect! selected-db]}))


(rf/reg-event-fx
  :auth/session-check-failed
  (fn [{:keys [db]} [_ _selected-db {:keys [body]}]]
    (log/info "No active session, redirecting to /login")
    {:db             (assoc db :auth/bootstrap-available? (:bootstrap-available? body))
     :auth/redirect! "/#/login"}))


;; Standalone check for the /login page itself (see athens.views.pages.auth)
;; - unlike the one above, a failed check here means "show the login form",
;; not "redirect to /login" (we're already there); a successful one means
;; the user is already logged in and landed on /login by hand, so bounce
;; them to the app instead of showing the form again.

(rf/reg-event-fx
  :auth/check-session!
  (fn [_ _]
    {:http {:url        "/auth/session"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:auth/already-logged-in]
            :on-failure [:auth/standalone-session-check-failed]}}))


(rf/reg-event-fx
  :auth/already-logged-in
  (fn [_ _]
    {:auth/redirect! "/"}))


(rf/reg-event-db
  :auth/standalone-session-check-failed
  (fn [db [_ {:keys [body]}]]
    (assoc db :auth/bootstrap-available? (:bootstrap-available? body))))


;; Login

(rf/reg-event-fx
  :auth/login!
  (fn [{:keys [db]} [_ email password]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/auth/login"
            :method     :post
            :opts       {:with-credentials? true :json-params {:email email :password password}}
            :on-success [:auth/login-success]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/login-success
  (fn [_ _]
    {:auth/redirect! "/"}))


;; Bootstrap (first-run only, see backend's any-users? guard)

(rf/reg-event-fx
  :auth/bootstrap!
  (fn [{:keys [db]} [_ email password display-name]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/auth/bootstrap"
            :method     :post
            :opts       {:with-credentials? true
                         :json-params       {:email email :password password :display-name display-name}}
            :on-success [:auth/login-success]
            :on-failure [:auth/request-failed]}}))


;; Invite completion

(rf/reg-event-fx
  :auth/complete-invite!
  (fn [{:keys [db]} [_ token password display-name]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/auth/complete-invite"
            :method     :post
            :opts       {:with-credentials? true
                         :json-params       {:invite-token token :password password :display-name display-name}}
            :on-success [:auth/login-success]
            :on-failure [:auth/request-failed]}}))


;; Logout

(rf/reg-event-fx
  :auth/logout!
  (fn [_ _]
    {:http {:url        "/auth/logout"
            :method     :post
            :opts       {:with-credentials? true}
            :on-success [:auth/logout-success]
            :on-failure [:auth/logout-success]}}))


(rf/reg-event-fx
  :auth/logout-success
  (fn [_ _]
    {:auth/redirect! "/#/login"}))


;; Shared failure handler for the forms above - the backend's error
;; bodies are all {:error "..."}.

(rf/reg-event-db
  :auth/request-failed
  (fn [db [_ {:keys [body]}]]
    (assoc db :auth/error (or (:error body) "Something went wrong."))))


;; Admin actions

(rf/reg-event-fx
  :auth/fetch-users!
  (fn [_ _]
    {:http {:url        "/api/admin/users"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:auth/users-fetched]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/users-fetched
  (fn [db [_ {:keys [users]}]]
    (assoc db :auth/users (mapv keywordize-user users))))


(rf/reg-event-fx
  :auth/invite!
  (fn [{:keys [db]} [_ email role]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/api/admin/invite"
            :method     :post
            :opts       {:with-credentials? true :json-params {:email email :role role}}
            :on-success [:auth/fetch-users!]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/update-role!
  (fn [{:keys [db]} [_ uid role]]
    {:db   (dissoc db :auth/error)
     :http {:url        (str "/api/admin/users/" uid "/role")
            :method     :post
            :opts       {:with-credentials? true :json-params {:role role}}
            :on-success [:auth/fetch-users!]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/revoke!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :http {:url        (str "/api/admin/users/" uid "/revoke")
            :method     :post
            :opts       {:with-credentials? true}
            :on-success [:auth/fetch-users!]
            :on-failure [:auth/request-failed]}}))
