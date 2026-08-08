(ns athens.self-hosted.web.users
  "A minimal, non-admin user directory - any authenticated (active) account
  can list other active accounts' :user/uid + :user/display-name, needed to
  @mention or assign work to someone else. Deliberately narrower than
  web.admin's /api/admin/users (which also exposes email, status,
  auth-method, and invite tokens - fine for an admin managing accounts, not
  something every member should see about every other member).
  wrap-require-user only checks for a live, active account of any role -
  see athens.self-hosted.auth/active-session-user, shared with
  web.admin's wrap-require-admin (and web.datascript's atomic-op-handler)
  so this resolution logic exists in exactly one place."
  (:require
    [athens.self-hosted.auth :as auth]
    [compojure.core          :as c]
    [datascript.core         :as d]))


(defn- wrap-require-user
  [handler conn]
  (fn [request]
    (if (auth/active-session-user @conn (:session request))
      (handler request)
      {:status 401 :body {:error "Login required."}})))


(defn- directory-entry
  [user]
  (select-keys user [:user/uid :user/display-name]))


(defn- list-directory-handler
  [conn _request]
  {:status 200
   :body   {:users (->> (d/q '[:find [(pull ?e [:user/uid :user/display-name]) ...]
                               :where [?e :user/status :active]]
                             @conn)
                        (map directory-entry))}})


(defn make-routes
  "wrap-format is applied once, globally, in web.clj's make-handler - see
  web.admin/make-routes's docstring for why a locally-wrapped route group
  here would break it for every other route group compojure/routes falls
  through to first. Same reasoning applies to wrap-require-user being
  applied inside the context, not around it."
  [datascript]
  (let [conn (:conn datascript)]
    (c/context "/api/users" []
      (wrap-require-user
        (c/routes
          (c/GET "/" request (list-directory-handler conn request)))
        conn))))
