(ns athens.self-hosted.web.api-v1.tokens
  "Personal Access Token self-service under /api/v1 - list/create/revoke
  the caller's OWN tokens, with the session cookie only: a token cannot make
  another (docs/adr/0017). Calls straight into SecureStore's existing
  transactional domain functions (create-api-token!/own-api-tokens/
  revoke-api-token!) - no authorization logic is duplicated here, those
  functions already scope every mutation to the caller's own account in
  the SQL predicate itself, not a check-then-act pattern."
  (:require
    [athens.self-hosted.secure-store        :as secure-store]
    [athens.self-hosted.web.api-v1.actor    :as actor]
    [athens.self-hosted.web.api-v1.collection :as collection]
    [athens.self-hosted.web.api-v1.schema   :as v1-schema]
    [athens.self-hosted.web.errors          :as errors])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- create-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      {:status 201
       :body   (secure-store/create-api-token! store (:user/uid actor) (update (:body parameters) :access keyword))}
      (catch ExceptionInfo ex
        (or (errors/from-secure-store-exception ex) (throw ex))))))


(defn- list-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (let [position (juxt :token/created-at :token/uid)]
      (collection/answer (:query parameters)
                         {:list-name       ["tokens" (:user/uid actor)]
                          :position        position
                          :position-schema [:tuple :string :string]
                          :fetch           (collection/sorted position
                                                              (secure-store/own-api-tokens store (:user/uid actor))
                                                              collection/newest-first)}))))


(defn- revoke-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      (secure-store/revoke-api-token! store (:user/uid actor) (get-in parameters [:path :uid]))
      {:status 204}
      (catch ExceptionInfo ex
        (or (errors/from-secure-store-exception ex) (throw ex))))))


(defn routes
  [store]
  ["/tokens"
   (merge actor/session-only actor/of-account {:tags ["Signing in"]})
   [""
    {:get  {:openapi    {:operationId "listTokens"}
            :summary    "Your tokens, newest first"
            :parameters {:query collection/query}
            :responses  {200 {:body (collection/of v1-schema/token)}}
            :handler    (list-handler store)}
     :post {:openapi    {:operationId "createToken"}
            :summary    "Make a token"
            :parameters {:body v1-schema/token-create-body}
            :responses  {201 {:body v1-schema/token-created}}
            :handler    (create-handler store)}}]
   ["/:uid"
    {:delete {:openapi    {:operationId "revokeToken"}
              :summary    "Revoke one of your tokens"
              :parameters {:path v1-schema/uid-path}
              :responses  (merge {204 {}} (v1-schema/problems 404))
              :handler    (revoke-handler store)}}]])
