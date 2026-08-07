(ns athens.self-hosted.web.admin
  "Admin-only user-management routes - invite, list, update-role, revoke.
  See docs/AUTH_DESIGN.md. Every route requires the session's account to
  be a live, active :admin - re-checked against conn on every request
  (not just trusted from the session), so a revoked admin's session can't
  keep acting as one until it expires. Content access is unaffected by
  any of this - these routes only gate who can manage other accounts."
  (:require
    [athens.common-events              :as common-events]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.self-hosted.web.auth       :as web.auth]
    [athens.self-hosted.web.datascript :as web.datascript]
    [compojure.core                    :as c]
    [datascript.core                   :as d]))


(defn- current-admin
  [db session]
  (when-let [uid (:user/uid session)]
    (let [user (web.auth/user-by db :user/uid uid)]
      (when (and user (= :active (:user/status user)) (= :admin (:user/role user)))
        user))))


(defn- wrap-require-admin
  [handler conn]
  (fn [request]
    (if (current-admin @conn (:session request))
      (handler request)
      {:status 403 :body {:error "Admin access required."}})))


(defn- public-user
  "Includes :user/invite-token for :invited users - there's no email
  delivery, so this is how the admin UI gets a link to hand the invitee.
  It's a single-use, unguessable token, not a secret credential - fine to
  expose to the admin who just created it."
  [user]
  (select-keys user [:user/uid :user/email :user/display-name :user/role
                      :user/status :user/auth-method :user/invite-token]))


(defn- list-users-handler
  [conn _request]
  {:status 200
   :body   {:users (->> (d/q '[:find [(pull ?e [*]) ...] :where [?e :user/email]] @conn)
                        (map public-user))}})


(defn- invite-handler
  [datascript fluree config {:keys [session] {:keys [email role]} :body-params}]
  (let [op  (atomic-graph-ops/make-user-invite-op email (keyword role) (:user/uid session))
        evt (common-events/build-atomic-event op)]
    (if (web.datascript/process-event! datascript fluree config evt)
      {:status 200 :body {:ok true}}
      {:status 400 :body {:error "Could not create invite - email may already be in use."}})))


(defn- update-role-handler
  [datascript fluree config {{:keys [uid]} :params {:keys [role]} :body-params}]
  (let [op  (atomic-graph-ops/make-user-update-role-op uid (keyword role))
        evt (common-events/build-atomic-event op)]
    (if (web.datascript/process-event! datascript fluree config evt)
      {:status 200 :body {:ok true}}
      {:status 400 :body {:error "Could not update role - user not found."}})))


(defn- revoke-handler
  [datascript fluree config {{:keys [uid]} :params}]
  (let [op  (atomic-graph-ops/make-user-revoke-op uid)
        evt (common-events/build-atomic-event op)]
    (if (web.datascript/process-event! datascript fluree config evt)
      {:status 200 :body {:ok true}}
      {:status 400 :body {:error "Could not revoke - user not found."}})))


(defn make-routes
  "wrap-format (JSON/EDN :body-params decoding) is applied once, globally,
  in web.clj's make-handler - not here. Each route group used to wrap
  itself locally, but muuntaja's decoder reads the request :body stream
  eagerly, and compojure/routes tries every group in sequence regardless
  of match; a local wrap-format on an earlier, non-matching group
  silently exhausted the body before it ever reached this one. See
  make-handler's docstring.

  wrap-require-admin is applied INSIDE the context, not around it: context
  itself does the /api/admin prefix match and returns nil (falls through
  to the next route group) for anything outside it, before wrap-format-
  style middleware ever runs. Wrapping it around the context instead would
  make the admin check run - and produce a non-nil 403 - for every request
  compojure/routes hands this group, including ones meant for a route
  group mounted later, breaking them for any non-admin session."
  [datascript fluree config]
  (let [conn (:conn datascript)]
    (c/context "/api/admin" []
      (wrap-require-admin
        (c/routes
          (c/GET "/users" request (list-users-handler conn request))
          (c/POST "/invite" request (invite-handler datascript fluree config request))
          (c/POST "/users/:uid/role" request (update-role-handler datascript fluree config request))
          (c/POST "/users/:uid/revoke" request (revoke-handler datascript fluree config request)))
        conn))))
