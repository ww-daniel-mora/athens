(ns athens.self-hosted.web.users
  "Authenticated, non-sensitive account directory served from SecureStore."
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


(defn- list-directory-handler
  [store {:keys [active-user]}]
  {:status 200
   :body   {:users (secure-store/list-directory store (:user/uid active-user))}})


(defn- update-profile-handler
  [store {:keys [active-user body-params]}]
  (try
    (let [account (secure-store/update-profile!
                    store (:user/uid active-user) body-params)]
      {:status 200
       :body   {:user/uid          (:user/uid account)
                :user/display-name (:user/display-name account)
                :user/role         (:user/role account)}})
    (catch ExceptionInfo ex
      (if (:secure-store/error (ex-data ex))
        {:status 400 :body {:error (ex-message ex)}}
        (throw ex)))))


(defn make-routes
  [store]
  (c/context "/api/users" []
    (wrap-require-user
      (c/routes
        (c/GET "/" request (list-directory-handler store request))
        (c/POST "/profile" request (update-profile-handler store request)))
      store)))
