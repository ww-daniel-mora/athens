(ns athens.self-hosted.web.tokens
  "Self-service Personal Access Token management - create/list/revoke your
  own tokens, authenticated by the same session cookie the rest of the
  logged-in web UI already uses (you manage your own API credentials by
  being logged in, not with one of the credentials being managed).
  Deliberately never reachable with a Bearer token itself - see
  athens.self-hosted.web.api-v1's Bearer-auth middleware, which resolves
  a live athens.self-hosted.auth/active-api-token-account and never a
  session, the reverse of every route here."
  (:require
    [athens.common-events               :as common-events]
    [athens.common-events.graph.atomic  :as atomic-graph-ops]
    [athens.common.utils                :as common.utils]
    [athens.self-hosted.auth            :as auth]
    [athens.self-hosted.web.datascript  :as web.datascript]
    [compojure.core                     :as c]
    [datascript.core                    :as d]))


(defn- wrap-require-user
  [handler conn]
  (fn [request]
    (if-let [user (auth/active-session-user @conn (:session request))]
      (handler (assoc request :active-user user))
      {:status 401 :body {:error "Login required."}})))


(defn- own-token-entities
  [conn user-uid]
  (d/q '[:find [(pull ?t [:api-token/uid :api-token/prefix :api-token/display-name
                          :api-token/status
                          {:api-token/created [{:event/time [:time/ts]}]}]) ...]
         :in $ ?user-uid
         :where
         [?u :user/uid ?user-uid]
         [?t :api-token/user ?u]]
       @conn user-uid))


(defn- create-handler
  [datascript fluree config {:keys [active-user body-params]}]
  (let [{:keys [display-name]} body-params
        token-uid  (common.utils/gen-block-uid)
        raw-token  (auth/generate-api-token)
        token-hash (auth/hash-api-token raw-token)
        prefix     (auth/api-token-display-prefix raw-token)
        op         (atomic-graph-ops/make-api-token-create-op
                     token-uid (:user/uid active-user) token-hash prefix display-name)
        evt        (common-events/build-atomic-event op)]
    (if (web.datascript/process-event! datascript fluree config evt)
      {:status 200
       :body   {:token/uid    token-uid
                :token/prefix prefix
                ;; Shown exactly once - never stored, never logged, never
                ;; returned again by any other endpoint.
                :token/value  raw-token}}
      {:status 400 :body {:error "Could not create token."}})))


(defn- list-handler
  [conn {:keys [active-user]}]
  {:status 200
   :body   {:tokens (own-token-entities conn (:user/uid active-user))}})


(defn- revoke-handler
  [datascript fluree config {:keys [active-user] {:keys [uid]} :params}]
  (let [conn   (:conn datascript)
        owned? (some #(= uid (:api-token/uid %)) (own-token-entities conn (:user/uid active-user)))]
    (if-not owned?
      {:status 404 :body {:error "Token not found."}}
      (let [evt (common-events/build-atomic-event (atomic-graph-ops/make-api-token-revoke-op uid))]
        (if (web.datascript/process-event! datascript fluree config evt)
          {:status 200 :body {:ok true}}
          {:status 400 :body {:error "Could not revoke token."}})))))


(defn make-routes
  "wrap-format is applied once, globally, in web.clj's make-handler - see
  web.admin/make-routes's docstring for why a locally-wrapped route
  group here would break it for every other route group compojure/routes
  falls through to first. Same reasoning applies to wrap-require-user
  being applied inside the context, not around it."
  [datascript fluree config]
  (let [conn (:conn datascript)]
    (c/context "/api/tokens" []
      (wrap-require-user
        (c/routes
          (c/POST "/" request (create-handler datascript fluree config request))
          (c/GET "/" request (list-handler conn request))
          (c/POST "/:uid/revoke" request (revoke-handler datascript fluree config request)))
        conn))))
