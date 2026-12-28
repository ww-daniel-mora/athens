(ns athens.events.auth
  "`re-frame` events and subs for `:auth/*` - login, invite completion,
  bootstrap, logout, and the admin user-management actions. See
  docs/AUTH_DESIGN.md and athens.boot for the pre-connect session check
  this namespace's :auth/check-session-then-boot backs."
  (:require
    [athens.lib.logging.core :as log]
    [athens.lib.wire.core   :as wire]
    [re-frame.core          :as rf]))


(defn- keywords
  "Text that says which of a few things something is, as keywords."
  [entity & names]
  (reduce (fn [entity name] (cond-> entity (get entity name) (update name keyword))) entity names))


(defn- read-user
  [json]
  (keywords (wire/internal "user" json) :user/role :user/status :user/auth-method))


(defn- read-session
  [json]
  (assoc (wire/internal json) :user (read-user (:user json))))


(defn- read-invite
  [json]
  (keywords (wire/internal "invite" json) :invite/kind :invite/role :invite/email-delivery-status))


(defn- read-token
  [json]
  (keywords (wire/internal "token" json) :token/access :token/status))


;; Every /api/v1 error body is an RFC 9457 Problem Details map ({:type :title :status
;; :detail ...}, see web/api_v1/problem.clj). :detail is the one for people.
(defn- failure-text
  [{:keys [body]}]
  (or (:detail body) "Something went wrong."))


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


;; Single sign-on. The server sends the browser back with what happened in the address
;; (athens.self-hosted.web.oidc).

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
  :auth/outcome
  (fn [cofx _]
    (assoc cofx :auth/outcome (get outcomes (.get (js/URLSearchParams. (.. js/window -location -search)) "oidc")))))


;; Said once: reloading the page does not say it again.
(rf/reg-fx
  :auth/forget-outcome!
  (fn [_]
    (let [url (js/URL. (.. js/window -location -href))]
      (.. url -searchParams (delete "oidc"))
      (.replaceState js/history (.-state js/history) "" url))))


(rf/reg-fx
  :auth/leave-for-provider!
  (fn [_]
    (.assign js/location "/oidc/login")))


(rf/reg-sub
  :auth/connect-error
  (fn [db _]
    (:auth/connect-error db)))


(rf/reg-event-fx
  :auth/connect!
  (fn [{:keys [db]} [_ password]]
    {:db  (dissoc db :auth/connect-error)
     :api {:method     :post
           :path       "/auth/connect"
           :body       {:password password}
           :on-success [:auth/connect-allowed]
           :on-failure [:auth/connect-refused]}}))


(rf/reg-event-fx
  :auth/connect-allowed
  (fn [_ _]
    {:auth/leave-for-provider! true}))


(rf/reg-event-db
  :auth/connect-refused
  (fn [db [_ response]]
    (assoc db :auth/connect-error (failure-text response))))


;; Pre-connect session check, wired into athens.boot's async-flow as the
;; :first-dispatch in place of a direct :remote/connect!.

(rf/reg-event-fx
  :auth/check-session-then-boot
  (fn [_ [_ selected-db]]
    {:api {:path       "/auth/session"
           :read       read-session
           :on-success [:auth/session-checked selected-db]
           :on-failure [:auth/session-check-failed selected-db]}}))


(rf/reg-event-fx
  :auth/session-checked
  [(rf/inject-cofx :auth/outcome)]
  (fn [{:keys [db] :auth/keys [outcome]} [_ selected-db {:keys [user oidc-enabled smtp-enabled transcription-enabled text-cleanup-enabled search-by-meaning-enabled instance-features]}]]
    {:fx         (when-let [{:keys [status title text] :or {status "error" title "Single sign-on"}} outcome]
                   [[:toast (clj->js {:status status :title title :description text :duration 10000})]
                    [:auth/forget-outcome! true]])
     :db         (-> db
                     (assoc :auth/current-user user)
                     (assoc :auth/oidc-enabled? oidc-enabled)
                     (assoc :auth/smtp-enabled? smtp-enabled)
                     (assoc :auth/transcription-enabled? transcription-enabled)
                     (assoc :auth/search-by-meaning-enabled? search-by-meaning-enabled)
                     (assoc :auth/text-cleanup-enabled? text-cleanup-enabled)
                     (assoc :auth/instance-features instance-features)
                     (assoc :auth/status :authenticated))
     :dispatch-n [[:remote/connect-with-kept-edits! selected-db]
                  [:users/fetch-directory!]]}))


(rf/reg-event-fx
  :auth/session-check-failed
  [(rf/inject-cofx :auth/outcome)]
  (fn [{:keys [db] :auth/keys [outcome]} [_ _selected-db {:keys [body]}]]
    (log/info "No active session, showing the login page")
    ;; No redirect: athens.views/main reactively swaps to
    ;; athens.views.pages.auth/standalone-page as soon as :auth/status
    ;; is :unauthenticated. loading/unset is needed here specifically
    ;; because we're no longer navigating away - :boot already set
    ;; loading/set, and the only other place that ever unset it is the
    ;; boot async-flow's own success/fail rules, neither of which will
    ;; fire on this path (we never reach :remote/connect! at all).
    {:fx       (when outcome [[:auth/forget-outcome! true]])
     :db       (-> db
                   (cond-> outcome (assoc :auth/error (:text outcome)))
                   (assoc :auth/status :unauthenticated)
                   (assoc :auth/bootstrap-available? (:bootstrap-available body))
                   (assoc :auth/oidc-enabled? (:oidc-enabled body))
                   (assoc :auth/smtp-enabled? (:smtp-enabled body)))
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
    {:api {:path       "/auth/session"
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
;; establish a session cookie and return the account. Re-dispatching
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
     :api {:method     :post
           :path       "/auth/login"
           :body       {:email email :password password}
           :on-success [:auth/authenticated!]
           :on-failure [:auth/request-failed]}}))


;; Bootstrap (first-run only, see backend's any-users? guard)

(rf/reg-event-fx
  :auth/bootstrap!
  (fn [{:keys [db]} [_ email password display-name bootstrap-token]]
    {:db   (dissoc db :auth/error)
     :api {:method     :post
           :path       "/auth/bootstrap"
           :body       {:email            email
                        :password         password
                        :display-name     display-name
                        :bootstrap-token  bootstrap-token}
           :on-success [:auth/authenticated!]
           :on-failure [:auth/request-failed]}}))


;; Invite completion

(rf/reg-event-fx
  :auth/complete-invite!
  (fn [{:keys [db]} [_ token email password display-name]]
    {:db   (dissoc db :auth/error)
     :api {:method     :post
           :path       "/auth/complete-invite"
           :body       {:invite-token token :email email
                        :password password :display-name display-name}
           :on-success [:auth/authenticated!]
           :on-failure [:auth/request-failed]}}))


;; Logout

(rf/reg-event-fx
  :auth/logout!
  (fn [_ _]
    {:dispatch [:remote/ask-to-lose-edits [:auth/logout-now!]]}))


(rf/reg-event-fx
  :auth/logout-now!
  (fn [_ _]
    {:api {:method     :post
           :path       "/auth/logout"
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
     :dispatch-n [[:remote/forget-kept-edits (:user/uid (:auth/current-user db))]
                  [:remote/disconnect!]]}))


(rf/reg-event-fx
  :auth/update-profile!
  (fn [{:keys [db]} [_ display-name]]
    {:db   (dissoc db :auth/error)
     :api {:method     :patch
           :path       (str "/users/" (:user/uid (:auth/current-user db)))
           :body       {:display-name display-name}
           :read       read-user
           :on-success [:auth/profile-updated]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/profile-updated
  (fn [{:keys [db]} [_ user]]
    {:db       (assoc db :auth/current-user user)
     :dispatch [:users/fetch-directory!]}))


;; Shared failure handler for the forms above.

(rf/reg-event-db
  :auth/request-failed
  (fn [db [_ response]]
    (assoc db :auth/error (failure-text response))))


;; Admin actions

(rf/reg-event-fx
  :auth/fetch-users!
  (fn [_ _]
    {:api {:path       "/admin/users"
           :all?       true
           :read       read-user
           :on-success [:auth/users-fetched]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/users-fetched
  (fn [db [_ users]]
    (assoc db :auth/users users)))


(rf/reg-event-fx
  :auth/fetch-invites!
  (fn [_ _]
    {:api {:path       "/admin/invites"
           :all?       true
           :read       read-invite
           :on-success [:auth/invites-fetched]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/invites-fetched
  (fn [db [_ invites]]
    (assoc db :auth/invites invites)))


(rf/reg-event-fx
  :auth/invite!
  (fn [{:keys [db]} [_ kind email role]]
    {:db   (dissoc db :auth/error)
     :api {:method     :post
           :path       "/admin/invites"
           :body       (cond-> {:kind kind :role role}
                         (= kind "email") (assoc :email email))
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
     :dispatch [:auth/fetch-invites!]}))


(rf/reg-event-db
  :auth/invite-url-dismissed
  (fn [db _]
    (dissoc db :auth/just-created-invite-url)))


(rf/reg-event-fx
  :auth/revoke-invite!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :api {:method     :delete
           :path       (str "/admin/invites/" uid)
           :on-success [:auth/fetch-invites!]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/resend-invite!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :api {:method     :post
           :path       (str "/admin/invites/" uid "/resend")
           :on-success [:auth/fetch-invites!]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/update-role!
  (fn [{:keys [db]} [_ uid role]]
    {:db   (dissoc db :auth/error)
     :api {:method     :patch
           :path       (str "/users/" uid)
           :body       {:role role}
           :on-success [:auth/fetch-users!]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/revoke!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :api {:method     :delete
           :path       (str "/users/" uid)
           :on-success [:auth/fetch-users!]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/update-instance-feature!
  (fn [{:keys [db]} [_ flag enabled?]]
    {:db   (dissoc db :auth/error)
     :api {:method     :patch
           :path       "/admin/features"
           :body       {flag enabled?}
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
    {:api {:path       "/admin/instance"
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
    {:api {:path       "/tokens"
           :all?       true
           :read       read-token
           :on-success [:auth/tokens-fetched]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/tokens-fetched
  (fn [db [_ tokens]]
    (assoc db :auth/tokens tokens)))


(rf/reg-event-fx
  :auth/create-token!
  (fn [{:keys [db]} [_ display-name access]]
    {:db   (dissoc db :auth/error)
     :api {:method     :post
           :path       "/tokens"
           :body       {:display-name display-name :access access}
           :read       read-token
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
     :api {:method     :delete
           :path       (str "/tokens/" uid)
           :on-success [:auth/fetch-tokens!]
           :on-failure [:auth/request-failed]}}))
