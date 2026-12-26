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


(defn- keywordize-invite
  [invite]
  (cond-> invite
    (:invite/kind invite)                  (update :invite/kind keyword)
    (:invite/role invite)                  (update :invite/role keyword)
    (:invite/email-delivery-status invite) (update :invite/email-delivery-status keyword)))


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
  :auth/oidc-enabled?
  (fn [db _]
    (boolean (:auth/oidc-enabled? db))))


(rf/reg-sub
  :auth/smtp-enabled?
  (fn [db _]
    (boolean (:auth/smtp-enabled? db))))


(defn instance-features-value
  "Plain equivalent of the :auth/instance-features sub, for imperative
  callers (event handlers, DOM callbacks) that only need a one-off read
  of the current value, not a live subscription - see
  athens.subs/feature-flags-value's own docstring for why this matters."
  [db]
  (:auth/instance-features db))


(defn current-user-display-name
  "The *authenticated* account's display name, for imperative callers -
  same plain-accessor pattern as instance-features-value above.

  Deliberately not athens.subs/username-value: that reads
  [:athens/persist :settings :username], the legacy per-browser name from
  the old pre-auth localStorage system (randomly assigned from the greek
  pantheon in athens.db/default-settings), which is a different concept
  that merely happens to also be called \"username\". Anything comparing
  against the user directory - which is keyed by :user/display-name from
  the real accounts table - has to use this one, or the comparison
  silently fails whenever the two differ. Notification self-suppression
  is exactly such a comparison."
  [db]
  (:user/display-name (:auth/current-user db)))


;; The same, for a view.
(rf/reg-sub
  :auth/current-user-display-name
  current-user-display-name)


(rf/reg-sub
  :auth/instance-features
  (fn [db _]
    (instance-features-value db)))


(rf/reg-sub
  :auth/users
  (fn [db _]
    (:auth/users db)))


(rf/reg-sub
  :auth/invites
  (fn [db _]
    (:auth/invites db)))


(rf/reg-sub
  :auth/just-created-invite-url
  (fn [db _]
    (:auth/just-created-invite-url db)))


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
    {:http {:url        "/api/v1/auth/session"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:auth/session-checked selected-db]
            :on-failure [:auth/session-check-failed selected-db]}}))


(rf/reg-event-fx
  :auth/session-checked
  (fn [{:keys [db]} [_ selected-db user]]
    {:db         (-> db
                     (assoc :auth/current-user (keywordize-user user))
                     (assoc :auth/oidc-enabled? (:oidc-enabled? user))
                     (assoc :auth/smtp-enabled? (:smtp-enabled? user))
                     (assoc :auth/instance-features (:instance-features user))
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
                   (assoc :auth/bootstrap-available? (:bootstrap-available? body))
                   (assoc :auth/oidc-enabled? (:oidc-enabled? body))
                   (assoc :auth/smtp-enabled? (:smtp-enabled? body)))
     :dispatch [:loading/unset]}))


(rf/reg-event-fx
  :auth/session-invalid
  (fn [{:keys [db]} _]
    ;; Same clean redirect as a failed HTTP session check above - used
    ;; when the WS handshake itself gets rejected for the same underlying
    ;; reason (no resolvable account on the session; see
    ;; athens.self-hosted.client/finished-open-handler and
    ;; athens.self-hosted.web.presence/unauthenticated) instead of the
    ;; jarring js/alert this used to show. Most common real trigger: the
    ;; server restarted since this page loaded - sessions are in-memory
    ;; (see web.clj), so any restart invalidates every existing session.
    (log/info "Session no longer valid (e.g. after a server restart) - showing the login page")
    {:db       (assoc db :auth/status :unauthenticated)
     :dispatch [:loading/unset]}))


;; The one auth guard every "connection failed" path routes through,
;; rather than each caller independently guessing whether it's looking at
;; an auth problem or a real connectivity one and re-implementing its own
;; alert-or-redirect logic. Confirmed live this was a real gap: the WS
;; handshake's own explicit rejection redirected cleanly
;; (:auth/session-invalid above), but a *different* path - the reconnect
;; loop giving up after repeated failures, a separate symptom of the exact
;; same root cause (an in-memory session invalidated by a server restart,
;; see :auth/session-invalid's docstring) - still fell through to its own
;; unrelated "couldn't connect" alert, because nothing there ever asked
;; whether auth was still the issue.
(rf/reg-event-fx
  :auth/verify-session-or-redirect
  (fn [_ [_ on-still-valid-event]]
    {:http {:url        "/api/v1/auth/session"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:auth/session-still-valid on-still-valid-event]
            :on-failure [:auth/session-invalid]}}))


(rf/reg-event-fx
  :auth/session-still-valid
  (fn [_ [_ on-still-valid-event]]
    ;; Session re-checked out fine - whatever the caller was about to do
    ;; (e.g. show a real "can't reach the server" message) is legitimate,
    ;; not an auth problem in disguise. Run it now.
    (when on-still-valid-event
      {:dispatch on-still-valid-event})))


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
     :http {:url        "/api/v1/auth/login"
            :method     :post
            :opts       {:with-credentials? true :json-params {:email email :password password}}
            :on-success [:auth/authenticated!]
            :on-failure [:auth/request-failed]}}))


;; Bootstrap (first-run only, see backend's any-users? guard)

(rf/reg-event-fx
  :auth/bootstrap!
  (fn [{:keys [db]} [_ email password display-name bootstrap-token]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/api/v1/auth/bootstrap"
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
  (fn [{:keys [db]} [_ token email password display-name]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/api/v1/auth/complete-invite"
            :method     :post
            :opts       {:with-credentials? true
                         :json-params       {:invite-token token :email email
                                             :password password :display-name display-name}}
            :on-success [:auth/authenticated!]
            :on-failure [:auth/request-failed]}}))


;; Logout

(rf/reg-event-fx
  :auth/logout!
  (fn [_ _]
    {:http {:url        "/api/v1/auth/logout"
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


(rf/reg-event-fx
  :auth/update-profile!
  (fn [{:keys [db]} [_ display-name]]
    {:db   (dissoc db :auth/error)
     :http {:url        (str "/api/v1/users/" (:user/uid (:auth/current-user db)))
            :method     :patch
            :opts       {:with-credentials? true :json-params {:display-name display-name}}
            :on-success [:auth/profile-updated]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/profile-updated
  (fn [{:keys [db]} [_ {:keys [user]}]]
    {:db       (assoc db :auth/current-user (keywordize-user user))
     :dispatch [:users/fetch-directory!]}))


;; Shared failure handler for the forms above - every /api/v1 error body is
;; an RFC 9457 Problem Details map ({:type :title :status :detail ...}, see
;; web/api_v1/problem.clj) - :detail is the human-readable one to surface.

(rf/reg-event-db
  :auth/request-failed
  (fn [db [_ {:keys [body]}]]
    (assoc db :auth/error (or (:detail body) "Something went wrong."))))


;; Admin actions

(rf/reg-event-fx
  :auth/fetch-users!
  (fn [_ _]
    {:http {:url        "/api/v1/admin/users"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:auth/users-fetched]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/users-fetched
  (fn [db [_ {:keys [users invites]}]]
    (-> db
        (assoc :auth/users (mapv keywordize-user users))
        (assoc :auth/invites (mapv keywordize-invite invites)))))


(rf/reg-event-fx
  :auth/invite!
  (fn [{:keys [db]} [_ kind email role]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/api/v1/admin/invites"
            :method     :post
            :opts       {:with-credentials? true
                         :json-params       (cond-> {:kind kind :role role}
                                              (= kind "email") (assoc :email email))}
            :on-success [:auth/invite-created]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/invite-created
  (fn [{:keys [db]} [_ {:keys [url]}]]
    ;; A deployment without ATHENS_PUBLIC_URL returns a same-origin relative
    ;; link. Resolve it here so the admin always copies a shareable absolute
    ;; URL; email invitations still require ATHENS_PUBLIC_URL server-side.
    {:db       (cond-> db url (assoc :auth/just-created-invite-url
                                     (.-href (js/URL. url (.-origin js/location)))))
     :dispatch [:auth/fetch-users!]}))


(rf/reg-event-db
  :auth/invite-url-dismissed
  (fn [db _]
    (dissoc db :auth/just-created-invite-url)))


(rf/reg-event-fx
  :auth/revoke-invite!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :http {:url        (str "/api/v1/admin/invites/" uid)
            :method     :delete
            :opts       {:with-credentials? true}
            :on-success [:auth/fetch-users!]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/resend-invite!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :http {:url        (str "/api/v1/admin/invites/" uid "/resend")
            :method     :post
            :opts       {:with-credentials? true}
            :on-success [:auth/fetch-users!]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/update-role!
  (fn [{:keys [db]} [_ uid role]]
    {:db   (dissoc db :auth/error)
     :http {:url        (str "/api/v1/users/" uid)
            :method     :patch
            :opts       {:with-credentials? true :json-params {:role role}}
            :on-success [:auth/fetch-users!]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/revoke!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :http {:url        (str "/api/v1/users/" uid)
            :method     :delete
            :opts       {:with-credentials? true}
            :on-success [:auth/fetch-users!]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/update-instance-feature!
  (fn [{:keys [db]} [_ flag enabled?]]
    {:db   (dissoc db :auth/error)
     :http {:url        "/api/v1/admin/features"
            :method     :patch
            :opts       {:with-credentials? true :json-params {flag enabled?}}
            :on-success [:auth/instance-features-updated]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/instance-features-updated
  (fn [db [_ features]]
    (assoc db :auth/instance-features features)))


;; Instance status - version/OIDC/SMTP/assets/metrics/component-health facts
;; for the Administration tab's Instance card. Fetched on that card's own
;; mount (see settings.cljs's instance-comp), not on every session load -
;; nobody but an admin actually viewing that card needs it.

(rf/reg-sub
  :admin/instance-status
  (fn [db _]
    (:admin/instance-status db)))


(rf/reg-event-fx
  :admin/fetch-instance-status!
  (fn [_ _]
    {:http {:url        "/api/v1/admin/instance"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:admin/instance-status-fetched]
            :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :admin/instance-status-fetched
  (fn [db [_ status]]
    (assoc db :admin/instance-status status)))


;; Personal Access Tokens - self-service, session-cookie authenticated
;; (see web/tokens.clj) - every account manages its own, not an admin
;; action, unlike the user-management events above.

(rf/reg-event-fx
  :auth/fetch-tokens!
  (fn [_ _]
    {:http {:url        "/api/v1/tokens"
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
     :http {:url        "/api/v1/tokens"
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
     :http {:url        (str "/api/v1/tokens/" uid)
            :method     :delete
            :opts       {:with-credentials? true}
            :on-success [:auth/fetch-tokens!]
            :on-failure [:auth/request-failed]}}))
