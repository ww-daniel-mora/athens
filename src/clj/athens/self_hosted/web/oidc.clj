(ns athens.self-hosted.web.oidc
  "Signing in with an OIDC provider. Someone who comes back from it signs in to the account
  of that identity, claims an invitation, or connects the account they are signed in to.

  The address they are sent to says what happened in `oidc`; athens.events.auth in the
  client reads it."
  (:require
    [athens.common-events             :as common-events]
    [athens.lib.logging.core          :as log]
    [athens.self-hosted.auth          :as auth]
    [athens.self-hosted.clients       :as clients]
    [athens.self-hosted.secure-store  :as secure-store]
    [athens.self-hosted.web.errors    :as errors]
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
  "Who the token is for, or nil when the provider does not say."
  [userinfo-endpoint access-token]
  (let [{:keys [status body]} @(http/get userinfo-endpoint
                                         {:headers {"Authorization" (str "Bearer " access-token)}
                                          :as      :text
                                          :timeout 5000})]
    (if (= 200 status)
      (json/read-str body :key-fn keyword)
      (log/warn "The OIDC provider did not say who signed in." {:status status}))))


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


(def ^:private connect-time-ms
  "How long someone has to sign in at the provider after asking to connect."
  (* 10 60 1000))


(defn ask-to-connect
  "The session of someone whose next return from the provider connects their account to
  the identity they come back with. The caller has checked their password: whoever finds
  a browser signed in must not be able to take the account over."
  [session]
  (assoc session :oidc/connect-until (+ (System/currentTimeMillis) connect-time-ms)))


(defn- go-to-app
  ([session]
   (assoc (resp/redirect "/") :session session))
  ([session outcome]
   (assoc (resp/redirect (str "/?oidc=" outcome)) :session session)))


(defn- connect!
  "Never signs in to another account, also when the identity has one."
  [store issuer {:keys [sub]} {:oidc/keys [connect-until] :as session}]
  (let [user (auth/active-session-user store session)]
    (if (and user (< (System/currentTimeMillis) connect-until))
      (go-to-app (auth/session-for user)
                 (try
                   (secure-store/connect-oidc! store (:user/uid user) {:issuer issuer :subject sub})
                   "connected"
                   (catch ExceptionInfo ex
                     (if (= :conflict (errors/refusal-kind ex))
                       "identity-taken"
                       (throw ex)))))
      (go-to-app (some-> user auth/session-for) "connect-expired"))))


(defn- sign-in!
  [store issuer identity invite-token]
  (try
    (if-let [user (complete-or-login! store issuer invite-token identity)]
      (go-to-app (auth/session-for user))
      (go-to-app nil "not-invited"))
    (catch ExceptionInfo ex
      (if (errors/refusal-kind ex)
        (go-to-app nil "not-invited")
        (throw ex)))))


(defn- make-invite-start-handler
  []
  (fn [{:keys [params session]}]
    (if-let [invite-token (or (get params "invite-token") (:invite-token params))]
      (assoc (resp/redirect "/oidc/login")
             :session (assoc session :oidc/invite-token invite-token))
      (resp/redirect "/?oidc=missing-invite"))))


(defn- give-up
  "Whoever was signed in still is, and nothing they asked for is left to happen later."
  [{:keys [session]} outcome]
  (go-to-app (dissoc session :oidc/connect-until ::oauth2/access-tokens ::oauth2/state ::oauth2/code-verifier)
             outcome))


(defn- make-complete-handler
  [store config {:keys [provider]}]
  (fn [{:keys [session] :as request}]
    (if provider
      (let [issuer (-> config :config :oidc :issuer)]
        (if-let [identity (some-> (provider)
                                  :userinfo-endpoint
                                  (fetch-userinfo (get-in request [:oauth2/access-tokens :oidc :token])))]
          (if (:oidc/connect-until session)
            (connect! store issuer identity session)
            (sign-in! store issuer identity (:oidc/invite-token session)))
          (give-up request "unavailable")))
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


(defn- wrap-failed-exchange
  "The library asks the provider for a token in the callback, and throws when it gets none."
  [handler {:keys [redirect-uri]}]
  (fn [{:keys [uri] :as request}]
    (if (= redirect-uri uri)
      (try
        (handler request)
        (catch Exception ex
          ;; Not its message or data, which can hold the code.
          (log/warn "The OIDC provider gave no token." {:error (.getName (class ex))})
          (give-up request "unavailable")))
      (handler request))))


(defn wrap-oidc
  [handler {:keys [provider]}]
  (if provider
    (fn [{:keys [uri] :as request}]
      (if (str/starts-with? uri "/oidc/")
        (if-let [{:keys [profile]} (provider)]
          ((-> handler
               (oauth2/wrap-oauth2 {:oidc (assoc profile :no-auth-code-handler #(give-up % "cancelled"))})
               (wrap-require-state profile)
               (wrap-failed-exchange profile)
               wrap-browser-scheme)
           request)
          (give-up request "unavailable"))
        (handler request)))
    handler))
