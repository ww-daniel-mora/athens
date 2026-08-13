(ns athens.self-hosted.web.api-v1.tokens
  "Personal Access Token self-service under /api/v1 - list/create/revoke
  the caller's OWN tokens, session cookie or PAT Bearer, identical either
  way (docs/adr/0003). Calls straight into SecureStore's existing
  transactional domain functions (create-api-token!/own-api-tokens/
  revoke-api-token!) - no authorization logic is duplicated here, those
  functions already scope every mutation to the caller's own account in
  the SQL predicate itself, not a check-then-act pattern."
  (:require
    [athens.self-hosted.secure-store        :as secure-store]
    [athens.self-hosted.web.api-v1.problem  :as problem]
    [athens.self-hosted.web.api-v1.schema   :as v1-schema])
  (:import
    (clojure.lang ExceptionInfo)))


(defn- public-token
  [token]
  {:api-token/uid          (:token/uid token)
   :api-token/prefix       (:token/prefix token)
   :api-token/display-name (:token/display-name token)
   :api-token/status       (:token/status token)
   :api-token/created-at   (:token/created-at token)
   :api-token/revoked-at   (:token/revoked-at token)})


(defn- create-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      {:status 200
       :body   (secure-store/create-api-token! store (:user/uid actor) (:body parameters))}
      (catch ExceptionInfo ex
        (or (problem/from-secure-store-exception ex) (throw ex))))))


(defn- list-handler
  [store]
  (fn [{:keys [actor]}]
    {:status 200
     :body   {:tokens (mapv public-token (secure-store/own-api-tokens store (:user/uid actor)))}}))


(defn- revoke-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      (secure-store/revoke-api-token! store (:user/uid actor) (get-in parameters [:path :uid]))
      {:status 200 :body {:ok true}}
      (catch ExceptionInfo ex
        (or (problem/from-secure-store-exception ex) (throw ex))))))


(defn routes
  [store]
  ["/tokens"
   ["" {:post {:summary    "Create a new Personal Access Token for the caller's own account. The raw value is shown exactly once."
               :parameters {:body v1-schema/token-create-body}
               :responses  {200 {:body v1-schema/token-created}}
               :handler    (create-handler store)}
        :get  {:summary   "List the caller's own tokens - never the raw value, only prefix/status/display-name."
               :responses {200 {:body [:map [:tokens [:vector v1-schema/token]]]}}
               :handler   (list-handler store)}}]
   ["/:uid/revoke" {:post {:summary    "Revoke one of the caller's own tokens. Irreversible."
                           :parameters {:path v1-schema/uid-path}
                           :responses  {200 {:body [:map [:ok :boolean]]}
                                        404 {:body v1-schema/problem-response}}
                           :handler    (revoke-handler store)}}]])
