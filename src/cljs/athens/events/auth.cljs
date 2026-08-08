(ns athens.events.auth
  "`re-frame` events and subs for `:auth/*` - login, invite completion,
  bootstrap, logout, and the admin user-management actions. See
  docs/AUTH_DESIGN.md and athens.boot for the pre-connect session check
  this namespace's :auth/check-session-then-boot backs."
  (:require
    [athens.common.logging :as log]
    [re-frame.core          :as rf]))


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

;; :auth/status drives which top-level UI athens.views/main renders -
;; :checking (the default, spinner still up) | :unauthenticated (show
;; athens.views.pages.auth/standalone-page) | :authenticated (proceed to
;; the normal app, same as :loading? already does for the boot spinner).
;; A real state machine, on purpose: the previous version of this feature
;; decided which page to mount exactly once, imperatively, at initial
;; script load in athens.core, and used a forced window.location.reload()
;; to "transition" by re-running that decision from scratch - reactive
;; state avoids needing that at all, the same way :loading? already lets
;; views/main switch between the spinner and the app without a reload.
(rf/reg-sub
  :auth/status
  (fn [db _]
    (:auth/status db :checking)))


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


(rf/reg-sub
  :auth/tokens
  (fn [db _]
    (:auth/tokens db)))


;; The raw token value is only ever present in this one response, right
;; after creation - never returned by GET /api/tokens or logged anywhere
;; server-side. Held here purely for the one-time "copy this now" UI;
;; :auth/token-value-dismissed clears it once the caller has seen it.
(rf/reg-sub
  :auth/just-created-token
  (fn [db _]
    (:auth/just-created-token db)))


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
    {:db         (-> db
                    (assoc :auth/current-user (keywordize-user user))
                    (assoc :auth/status :authenticated))
     :dispatch-n [[:remote/connect! selected-db]
                  [:users/fetch-directory!]]}))


(rf/reg-event-fx
  :auth/session-check-failed
  (fn [{:keys [db]} [_ _selected-db {:keys [body]}]]
    (log/info "No active session, showing the login page")
    ;; No redirect: athens.views/main reactively swaps to
    ;; athens.views.pages.auth/standalone-page as soon as :auth/status
    ;; is :unauthenticated. loading/unset is needed here specifically
    ;; because we're no longer navigating away - :boot already set
    ;; loading/set, and the only other place that ever unset it is the
    ;; boot async-flow's own success/fail rules, neither of which will
    ;; fire on this path (we never reach :remote/connect! at all).
    {:db       (-> db
                  (assoc :auth/status :unauthenticated)
                  (assoc :auth/bootstrap-available? (:bootstrap-available? body)))
     :dispatch [:loading/unset]}))


;; Shared success handler for login/bootstrap/complete-invite: all three
;; establish a session cookie and return the same {:user/display-name
;; :user/role} body (see web/auth.clj's login-response). Re-dispatching
;; :boot - rather than setting :auth/current-user + :auth/status here
;; and manually threading into :remote/connect! - reuses the exact same,
;; already-correct pipeline a normal successful boot goes through
;; (:loading/set, a fresh :db-picker/selected-db, the async-flow's
;; :init-routes!/:navigate :home rules, ...), instead of re-implementing
;; a second, parallel path for "authenticated but not yet connected."
;; This is an established pattern already, not a new one: settings.cljs's
;; :settings/reset does the same {:dispatch [:boot]} restart.
;; :db gets fully replaced by :boot's fresh init-app-db, which is fine -
;; there's nothing meaningful to preserve from the login/invite form's
;; app-db state once we're navigating away from it.
(rf/reg-event-fx
  :auth/authenticated!
  (fn [_ _]
    {:dispatch [:boot]}))


;; Login

(rf/reg-event-fx
  :auth/login!
  (fn [{:keys [db]} [_ email password]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/auth/login"
            :method     :post
            :opts       {:with-credentials? true :json-params {:email email :password password}}
            :on-success [:auth/authenticated!]
            :on-failure [:auth/request-failed]}}))


;; Bootstrap (first-run only, see backend's any-users? guard)

(rf/reg-event-fx
  :auth/bootstrap!
  (fn [{:keys [db]} [_ email password display-name bootstrap-token]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/auth/bootstrap"
            :method     :post
            :opts       {:with-credentials? true
                         :json-params       {:email            email
                                             :password         password
                                             :display-name     display-name
                                             :bootstrap-token  bootstrap-token}}
            :on-success [:auth/authenticated!]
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
            :on-success [:auth/authenticated!]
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


;; No redirect: tear down the connection and flip :auth/status back to
;; :unauthenticated, same reactive swap as the failed-session-check path.
(rf/reg-event-fx
  :auth/logout-success
  (fn [{:keys [db]} _]
    {:db       (-> db
                  (dissoc :auth/current-user)
                  (assoc :auth/status :unauthenticated))
     :dispatch [:remote/disconnect!]}))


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


;; Personal Access Tokens - self-service, session-cookie authenticated
;; (see web/tokens.clj) - every account manages its own, not an admin
;; action, unlike the user-management events above.

(rf/reg-event-fx
  :auth/fetch-tokens!
  (fn [_ _]
    {:http {:url        "/api/tokens"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:auth/tokens-fetched]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/tokens-fetched
  (fn [db [_ {:keys [tokens]}]]
    (assoc db :auth/tokens tokens)))


(rf/reg-event-fx
  :auth/create-token!
  (fn [{:keys [db]} [_ display-name]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/api/tokens"
            :method     :post
            :opts       {:with-credentials? true :json-params {:display-name display-name}}
            :on-success [:auth/token-created]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/token-created
  (fn [{:keys [db]} [_ token]]
    {:db       (assoc db :auth/just-created-token token)
     :dispatch [:auth/fetch-tokens!]}))


(rf/reg-event-db
  :auth/token-value-dismissed
  (fn [db _]
    (dissoc db :auth/just-created-token)))


(rf/reg-event-fx
  :auth/revoke-token!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :http {:url        (str "/api/tokens/" uid "/revoke")
            :method     :post
            :opts       {:with-credentials? true}
            :on-success [:auth/fetch-tokens!]
            :on-failure [:auth/request-failed]}}))
