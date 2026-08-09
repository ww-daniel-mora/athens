(ns athens.self-hosted.web.auth
  "Unauthenticated password login, invitation claim, and one-time bootstrap
  routes backed exclusively by SecureStore."
  (:require
    [athens.self-hosted.auth         :as auth]
    [athens.self-hosted.secure-store :as secure-store]
    [compojure.core                  :as c])
  (:import
    (clojure.lang ExceptionInfo)
    (java.security MessageDigest)))


(defn login-response
  [user]
  {:status  200
   :session (auth/session-for user)
   :body    {:user/uid          (:user/uid user)
             :user/display-name (:user/display-name user)
             :user/role         (:user/role user)}})


(defn- domain-error-response
  [^ExceptionInfo ex default-status]
  (when (:secure-store/error (ex-data ex))
    {:status default-status :body {:error (ex-message ex)}}))


(defn- login-handler
  [store {{:keys [email password]} :body-params}]
  (if-let [user (secure-store/authenticate-password store email password)]
    (login-response user)
    {:status 401 :body {:error "Invalid email or password."}}))


(defn- complete-invite-handler
  [store {{:keys [invite-token email display-name password]} :body-params}]
  (try
    (login-response
      (secure-store/consume-password-invite!
        store invite-token {:email email :display-name display-name :password password}))
    (catch ExceptionInfo ex
      (or (domain-error-response ex 400) (throw ex)))))


(defn- session-handler
  [store config {:keys [session]}]
  (if-let [user (auth/active-session-user store session)]
    {:status 200
     :body   {:user/uid          (:user/uid user)
              :user/display-name (:user/display-name user)
              :user/role         (:user/role user)
              :oidc-enabled?     (boolean (get-in config [:config :oidc]))}}
    {:status 401
     :body   {:error                 "Not logged in."
              :bootstrap-available? (not (auth/any-users? store))
              :oidc-enabled?        (boolean (get-in config [:config :oidc]))}}))


(defn- logout-handler
  [_request]
  {:status 200 :session nil :body {:ok true}})


(defn constant-time-eq?
  [a b]
  (and (string? a) (string? b)
       (MessageDigest/isEqual (.getBytes ^String a) (.getBytes ^String b))))


(defn- expected-bootstrap-token
  [config]
  (or (-> config :config :bootstrap-token) auth/bootstrap-token))


(defn- bootstrap-handler
  [store config {{:keys [email password display-name bootstrap-token]} :body-params}]
  (cond
    (auth/any-users? store)
    {:status 403
     :body   {:error "An account already exists - bootstrap is only available on a fresh instance."}}

    (not (constant-time-eq? bootstrap-token (expected-bootstrap-token config)))
    {:status 403
     :body   {:error "Invalid or missing bootstrap token - check the server logs (or CONFIG_EDN's :bootstrap-token, if set)."}}

    :else
    (try
      (login-response
        (secure-store/bootstrap-admin!
          store {:email email :password password :display-name display-name}))
      (catch ExceptionInfo ex
        (or (domain-error-response ex 400) (throw ex))))))


(defn make-routes
  [store config]
  (c/routes
    (c/GET  "/auth/session" request (session-handler store config request))
    (c/POST "/auth/login" request (login-handler store request))
    (c/POST "/auth/logout" request (logout-handler request))
    (c/POST "/auth/bootstrap" request (bootstrap-handler store config request))
    (c/POST "/auth/complete-invite" request (complete-invite-handler store request))))
