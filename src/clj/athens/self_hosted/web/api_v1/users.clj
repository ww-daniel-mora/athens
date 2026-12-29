(ns athens.self-hosted.web.api-v1.users
  "People: who is in a graph, for everyone in it, and changing an account. The
  accounts library decides who may change what. An account holds an email address and a
  role, so it is shown only to its owner and to an admin."
  (:require
    [athens.features.accounts.core            :as accounts]
    [athens.features.graph-access.core        :as graph-access]
    [athens.features.membership.core          :as membership]
    [athens.self-hosted.clients               :as clients]
    [athens.self-hosted.web.api-v1.actor      :as actor]
    [athens.self-hosted.web.api-v1.collection :as collection]
    [athens.self-hosted.web.api-v1.schema     :as v1-schema]
    [athens.self-hosted.web.errors            :as errors])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- list-directory-handler
  [store graph]
  (fn [{:keys [actor parameters]}]
    (let [position (juxt :user/display-name :user/uid)]
      (collection/answer (:query parameters)
                         {:list-name       "users"
                          :position        position
                          :position-schema [:tuple :string :string]
                          :fetch           (collection/sorted position (graph-access/people store graph (:user/uid actor)))}))))


(defn- update-account-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      {:status 200
       :body   (accounts/change! store (:user/uid actor) (get-in parameters [:path :uid]) (:body parameters))}
      (catch ExceptionInfo ex
        (or (errors/from-secure-store-exception ex) (throw ex))))))


(defn- revoke-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      (let [account (membership/remove! store (:user/uid actor) (get-in parameters [:path :uid]))]
        ;; An open connection would go on receiving every edit.
        (clients/disconnect-user! (:user/uid account))
        {:status 204})
      (catch ExceptionInfo ex
        (or (errors/from-secure-store-exception ex) (throw ex))))))


(defn routes
  "`graph` is the uid of the graph whose people are listed."
  [store graph]
  ["/users"
   {:tags ["People"]}
   [""
    {:get {:access :read
           :openapi    {:operationId "listUsers"}
           :summary    "Everyone in the graph, by name"
           :parameters {:query collection/query}
           :responses  {200 {:body (collection/of v1-schema/directory-entry)}}
           :handler    (list-directory-handler store graph)}}]
   ["/:uid"
    (merge actor/session-only actor/of-account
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
                     :handler     (revoke-handler store)}})]])
