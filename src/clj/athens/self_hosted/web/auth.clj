(ns athens.self-hosted.web.auth
  "Password-based login and invite-completion routes. See docs/AUTH_DESIGN.md.
  Unlike web.api's /api/path/* routes, these are always on (not feature-
  flagged) and unauthenticated by design - they're how a session gets
  established in the first place. web.api itself depends on this
  namespace (for user-by, to authenticate its own requests against real
  accounts) - this namespace depends on web.datascript instead of
  web.api for process-event! to avoid a require cycle."
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events              :as common-events]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common.logging             :as log]
    [athens.self-hosted.auth           :as auth]
    [athens.self-hosted.web.datascript :as web.datascript]
    [compojure.core                    :as c]
    [datascript.core                   :as d]))


(defn user-by
  "Looks up a user entity by any unique :user/* attribute (:user/email,
  :user/uid, :user/invite-token, ...). Shared with web/oidc.clj, which
  resolves users the same way, just from userinfo claims instead of a
  login form."
  [db attr v]
  (when-let [eid (common-db/e-by-av db attr v)]
    (d/entity db eid)))


(defn session-for
  [user]
  {:user/uid  (:user/uid user)
   :user/role (:user/role user)})


(defn active-session-user
  "Resolves the request session's account, re-checked live against db (not
  just trusted from the session) so a revoked account loses access
  immediately rather than waiting for the session to expire. Shared by
  every route-level auth gate (web.admin's wrap-require-admin adds the
  :admin role check on top; web.users' wrap-require-user uses this
  directly) so that repeated 'resolve :user/uid from session -> look up ->
  check :active' logic lives in exactly one place."
  [db session]
  (when-let [uid (:user/uid session)]
    (let [user (user-by db :user/uid uid)]
      (when (= :active (:user/status user))
        user))))


(defn login-response
  [user]
  {:status  200
   :session (session-for user)
   ;; :user/uid is not a secret - the client needs its own, to attribute its
   ;; own writes to itself client-side (e.g. Reactions' toggle-reaction,
   ;; matching what the server already stamps server-side via
   ;; web.datascript/atomic-op-handler).
   :body    {:user/uid          (:user/uid user)
             :user/display-name (:user/display-name user)
             :user/role         (:user/role user)}})


(defn- login-handler
  [conn {{:keys [email password]} :body-params}]
  (let [user (user-by @conn :user/email email)]
    (if (and user
             (= :active (:user/status user))
             (= :password (:user/auth-method user))
             (auth/valid-password? password (:user/password-hash user)))
      (login-response user)
      (do
        (log/warn "auth/login failed for email:" (pr-str email))
        {:status 401
         :body   {:error "Invalid email or password."}}))))


(defn- complete-invite-handler
  [datascript fluree config {{:keys [invite-token password display-name]} :body-params}]
  (let [conn    (:conn datascript)
        invited (user-by @conn :user/invite-token invite-token)]
    (if-not (and invited (= :invited (:user/status invited)))
      {:status 400
       :body   {:error "Invalid or already-used invite token."}}
      (let [uid  (:user/uid invited)
            evt  (-> (atomic-graph-ops/make-user-complete-invite-password-op
                       invite-token display-name (auth/hash-password password))
                     common-events/build-atomic-event)]
        (if (web.datascript/process-event! datascript fluree config evt)
          (login-response (user-by @conn :user/uid uid))
          {:status 400
           :body   {:error "Could not complete invite."}})))))


(defn- any-users?
  [db]
  (boolean (seq (d/datoms db :aevt :user/email))))


(defn- session-handler
  "Used by the frontend before deciding whether to render the app or
  redirect to /login - see AUTH_DESIGN.md and athens.boot. The failure
  body also tells the login page whether to show a plain login form or
  the one-time bootstrap form (see bootstrap-handler)."
  [conn {:keys [session]}]
  (let [user (some->> (:user/uid session) (user-by @conn :user/uid))]
    (if (and user (= :active (:user/status user)))
      {:status 200
       :body   {:user/uid          (:user/uid user)
                :user/display-name (:user/display-name user)
                :user/role         (:user/role user)}}
      {:status 401
       :body   {:error                 "Not logged in."
                :bootstrap-available? (not (any-users? @conn))}})))


(defn- logout-handler
  [_request]
  {:status 200 :session nil :body {:ok true}})


(defn- bootstrap-handler
  "Creates the very first account on a fresh instance, as :admin, with no
  invite step - there's nobody yet to send one. Composes the existing
  :user/invite (invited-by nil, exactly the bootstrap-admin case it
  already supports) and :user/complete-invite ops rather than a new op
  type, since the data model already anticipated this. Rejects outright
  once any account exists. Not hardened against two concurrent bootstrap
  requests racing on an empty instance (both could win with different
  emails) - an accepted v1 tradeoff given how unlikely and low-stakes
  that is for a first-run setup step."
  [datascript fluree config {{:keys [email password display-name]} :body-params}]
  (let [conn (:conn datascript)]
    (if (any-users? @conn)
      {:status 403
       :body   {:error "An account already exists - bootstrap is only available on a fresh instance."}}
      (let [invite-evt (common-events/build-atomic-event
                          (atomic-graph-ops/make-user-invite-op email :admin nil))]
        (if-not (web.datascript/process-event! datascript fluree config invite-evt)
          {:status 400 :body {:error "Could not create the first account."}}
          (let [token        (:user/invite-token (user-by @conn :user/email email))
                complete-evt (common-events/build-atomic-event
                               (atomic-graph-ops/make-user-complete-invite-password-op
                                 token display-name (auth/hash-password password)))]
            (if (web.datascript/process-event! datascript fluree config complete-evt)
              (login-response (user-by @conn :user/email email))
              {:status 400 :body {:error "Could not complete the first account."}})))))))


(defn make-routes
  "wrap-format (JSON/EDN :body-params decoding) is applied once, globally,
  in web.clj's make-handler - see web.admin/make-routes's docstring for
  why a locally-wrapped route group here would break it for every other
  route group compojure/routes falls through to first."
  [datascript fluree config]
  (let [conn (:conn datascript)]
    (c/routes
      (c/GET  "/auth/session" request (session-handler conn request))
      (c/POST "/auth/login" request (login-handler conn request))
      (c/POST "/auth/logout" request (logout-handler request))
      (c/POST "/auth/bootstrap" request (bootstrap-handler datascript fluree config request))
      (c/POST "/auth/complete-invite" request
              (complete-invite-handler datascript fluree config request)))))
