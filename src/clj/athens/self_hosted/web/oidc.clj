(ns athens.self-hosted.web.oidc
  "OIDC login and raw-token invitation completion backed by SecureStore."
  (:require
    [athens.common-events             :as common-events]
    [athens.self-hosted.auth          :as auth]
    [athens.self-hosted.clients       :as clients]
    [athens.self-hosted.secure-store  :as secure-store]
    [athens.self-hosted.web.session   :as session]
    [clojure.data.json                :as json]
    [clojure.string                   :as str]
    [compojure.core                   :as compojure]
    [org.httpkit.client               :as http]
    [ring.middleware.oauth2           :as oauth2]
    [ring.util.response               :as resp])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- fetch-userinfo
  [userinfo-endpoint access-token]
  (let [response @(http/get userinfo-endpoint
                            {:headers {"Authorization" (str "Bearer " access-token)}
                             :as      :text})]
    (when (not= 200 (:status response))
      (throw (ex-info "Failed to fetch OIDC userinfo" {:status (:status response)})))
    (json/read-str (:body response) :key-fn keyword)))


(defn- complete-or-login!
  [store issuer invite-token {:keys [email email_verified name sub]}]
  (or (secure-store/active-account-by-oidc store issuer sub)
      (when invite-token
        (when-not (true? email_verified)
          (throw (ex-info "OIDC provider did not verify the invitation email"
                          {:secure-store/error :unverified-oidc-email})))
        (let [user (secure-store/consume-oidc-invite!
                     store invite-token {:email email
                                         :display-name name
                                         :issuer issuer
                                         :subject sub})]
          ;; A genuinely new account, unlike the active-account-by-oidc
          ;; branch above (an existing account just logging in again) -
          ;; see auth.clj's broadcast-directory-update! for why this
          ;; needs to fire here.
          (clients/broadcast!
            (common-events/build-users-directory-updated-event
              (secure-store/list-directory store (:user/uid user))))
          user))))


(defn- make-invite-start-handler
  []
  (fn [{:keys [params session]}]
    (if-let [invite-token (or (get params "invite-token") (:invite-token params))]
      (assoc (resp/redirect "/oidc/login")
             :session (assoc session :oidc/invite-token invite-token))
      (resp/redirect "/?oidc-error=missing-invite"))))


(defn- make-complete-handler
  [store config oidc]
  (fn [request]
    (if-let [userinfo-endpoint (:userinfo-endpoint oidc)]
      (let [token        (get-in request [:oauth2/access-tokens :oidc :token])
            issuer       (-> config :config :oidc :issuer)
            invite-token (get-in request [:session :oidc/invite-token])]
        (try
          (if-let [user (complete-or-login!
                          store issuer invite-token
                          (fetch-userinfo userinfo-endpoint token))]
            (assoc (resp/redirect "/")
                   :session (auth/session-for user))
            (assoc (resp/redirect "/?oidc-error=not-invited")
                   :session nil))
          (catch ExceptionInfo ex
            (if (:secure-store/error (ex-data ex))
              (assoc (resp/redirect "/?oidc-error=not-invited")
                     :session nil)
              (throw ex)))))
      {:status 404 :headers {} :body "OIDC not configured"})))


(defn make-routes
  [store config oidc]
  (compojure/routes
    (compojure/GET "/oidc/invite" request ((make-invite-start-handler) request))
    (compojure/GET "/oidc/complete" request ((make-complete-handler store config oidc) request))))


(defn- wrap-require-state
  "The library compares the state in the callback with the one in the session,
  and takes two missing ones for a match. Without this, a link to the callback
  could sign someone in to the account of whoever made the link."
  [handler {:keys [redirect-uri]}]
  (fn [{:keys [uri query-params] :as request}]
    (if (and (= redirect-uri uri)
             (str/blank? (get query-params "state")))
      (oauth2/state-mismatch-handler request)
      (handler request))))


(defn- wrap-browser-scheme
  "The library builds the address that the provider sends the browser back to from the
  scheme of the request. Behind a proxy that ends TLS that is http, and the provider
  refuses an address that is not registered."
  [handler]
  (fn [request]
    (handler (cond-> request
               (session/https? request) (assoc :scheme :https)))))


(defn wrap-oidc
  [handler oidc]
  (if-let [profile (:profile oidc)]
    (-> handler
        (oauth2/wrap-oauth2 {:oidc profile})
        (wrap-require-state profile)
        wrap-browser-scheme)
    handler))
