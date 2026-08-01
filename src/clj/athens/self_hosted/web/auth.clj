(ns athens.self-hosted.web.auth
  "Password-based login and invite-completion routes. See docs/AUTH_DESIGN.md.
  Unlike web.api's /api/path/* routes, these are always on (not feature-
  flagged) and unauthenticated by design - they're how a session gets
  established in the first place."
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events              :as common-events]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common.logging             :as log]
    [athens.self-hosted.auth           :as auth]
    [athens.self-hosted.web.api        :as api]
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


(defn login-response
  [user]
  {:status  200
   :session (session-for user)
   :body    {:user/display-name (:user/display-name user)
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
        (if (api/process-event! datascript fluree config evt)
          (login-response (user-by @conn :user/uid uid))
          {:status 400
           :body   {:error "Could not complete invite."}})))))


(defn make-routes
  "wrap-format (JSON/EDN :body-params decoding) is applied once, globally,
  in web.clj's make-handler - see web.admin/make-routes's docstring for
  why a locally-wrapped route group here would break it for every other
  route group compojure/routes falls through to first."
  [datascript fluree config]
  (let [conn (:conn datascript)]
    (c/routes
      (c/POST "/auth/login" request (login-handler conn request))
      (c/POST "/auth/complete-invite" request
              (complete-invite-handler datascript fluree config request)))))
