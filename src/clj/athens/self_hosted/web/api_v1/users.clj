(ns athens.self-hosted.web.api-v1.users
  "The authenticated, non-sensitive account directory (uid/display-name
  only - no email/status/auth-method, deliberately narrower than the
  admin listing), and the account resource itself - update/revoke - under
  /api/v1 (docs/adr/0005, one canonical location per resource). Session
  or PAT Bearer, either way (docs/adr/0003). Every mutation still calls
  straight into SecureStore's existing transactional domain functions -
  update-profile!/update-role!/revoke-account! - each already re-checking
  authorization live against the actor-uid inside its own transaction.
  The one check that's new here rather than inherited from those
  functions: PATCH /:uid takes an arbitrary target uid (unlike the old
  self-only POST /profile), so a non-admin naming someone else's uid for
  a display-name change is rejected before any domain call - see
  update-account-handler."
  (:require
    [athens.self-hosted.clients            :as clients]
    [athens.self-hosted.secure-store       :as secure-store]
    [athens.self-hosted.web.api-v1.actor   :as actor]
    [athens.self-hosted.web.api-v1.collection :as collection]
    [athens.self-hosted.web.api-v1.problem :as problem]
    [athens.self-hosted.web.api-v1.schema  :as v1-schema])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- list-directory-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (let [position (juxt :user/display-name :user/uid)]
      (collection/answer (:query parameters)
                         {:list-name       "users"
                          :position        position
                          :position-schema [:tuple :string :string]
                          :fetch           (collection/sorted position (secure-store/list-directory store (:user/uid actor)))}))))


(defn- update-account-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (let [target-uid   (get-in parameters [:path :uid])
          {:keys [display-name role]} (:body parameters)
          self?        (= target-uid (:user/uid actor))
          admin?       (= :admin (:user/role actor))]
      (cond
        (and (some? display-name) (not (or self? admin?)))
        (problem/forbidden "You can only update your own display name.")

        (and (some? role) (not admin?))
        (problem/forbidden "Only an administrator can change roles.")

        :else
        (try
          (when display-name
            (secure-store/update-profile! store target-uid {:display-name display-name}))
          (let [account (if role
                          (secure-store/update-role! store (:user/uid actor) target-uid role)
                          (secure-store/account-by-uid store target-uid))]
            {:status 200 :body (actor/public-account account)})
          (catch ExceptionInfo ex
            (or (problem/from-secure-store-exception ex) (throw ex))))))))


(defn- revoke-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      (let [account (secure-store/revoke-account! store (:user/uid actor) (get-in parameters [:path :uid]))]
        ;; An open connection would go on receiving every edit.
        (clients/disconnect-user! (:user/uid account))
        {:status 204})
      (catch ExceptionInfo ex
        (or (problem/from-secure-store-exception ex) (throw ex))))))


(defn routes
  [store]
  ["/users"
   {:tags ["People"]}
   [""
    {:get {:openapi    {:operationId "listUsers"}
           :summary    "Everyone with an account, by name"
           :parameters {:query collection/query}
           :responses  {200 {:body (collection/of v1-schema/directory-entry)}}
           :handler    (list-directory-handler store)}}]
   ["/:uid"
    {:patch  {:openapi     {:operationId "updateUser"}
              :summary     "Change an account"
              :description "Everyone can change their own name. The rest is for an admin."
              :parameters  {:path v1-schema/uid-path
                            :body v1-schema/account-update-body}
              :responses   (merge {200 {:body v1-schema/account}} (v1-schema/problems 403 404 409))
              :handler     (update-account-handler store)}
     :delete {:openapi     {:operationId "revokeUser"}
              :summary     "Take away an account"
              :description "Their tokens and sessions stop working at once. What they wrote stays. For an admin."
              :parameters  {:path v1-schema/uid-path}
              :responses   (merge {204 {}} (v1-schema/problems 403 404 409))
              :handler     (revoke-handler store)}}]])
