(ns athens.self-hosted.web.tokens
  "Session-authenticated self-service API-token management in SecureStore."
  (:require
    [athens.self-hosted.auth         :as auth]
    [athens.self-hosted.secure-store :as secure-store]
    [compojure.core                  :as c])
  (:import
    (clojure.lang ExceptionInfo)))


(defn- wrap-require-user
  [handler store]
  (fn [request]
    (if-let [user (auth/active-session-user store (:session request))]
      (handler (assoc request :active-user user))
      {:status 401 :body {:error "Login required."}})))


(defn- expected-error-response
  [^ExceptionInfo ex status]
  (when (:secure-store/error (ex-data ex))
    {:status status :body {:error (ex-message ex)}}))


(defn- create-handler
  [store {:keys [active-user body-params]}]
  (try
    {:status 200
     :body   (secure-store/create-api-token!
               store (:user/uid active-user) body-params)}
    (catch ExceptionInfo ex
      (or (expected-error-response ex 400) (throw ex)))))


(defn- public-token
  [token]
  {:api-token/uid          (:token/uid token)
   :api-token/prefix       (:token/prefix token)
   :api-token/display-name (:token/display-name token)
   :api-token/status       (:token/status token)
   :api-token/created-at   (:token/created-at token)
   :api-token/revoked-at   (:token/revoked-at token)})


(defn- list-handler
  [store {:keys [active-user]}]
  {:status 200
   :body   {:tokens (mapv public-token
                          (secure-store/own-api-tokens store (:user/uid active-user)))}})


(defn- revoke-handler
  [store {:keys [active-user] {:keys [uid]} :params}]
  (try
    (secure-store/revoke-api-token! store (:user/uid active-user) uid)
    {:status 200 :body {:ok true}}
    (catch ExceptionInfo ex
      (or (expected-error-response ex 404) (throw ex)))))


(defn make-routes
  [store]
  (c/context "/api/tokens" []
    (wrap-require-user
      (c/routes
        (c/POST "/" request (create-handler store request))
        (c/GET "/" request (list-handler store request))
        (c/POST "/:uid/revoke" request (revoke-handler store request)))
      store)))
