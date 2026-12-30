(ns athens.features.single-sign-on.core
  "Signing in with an OIDC provider. Someone who comes back from it signs in to the account
  of that identity, accepts an invite, signs up when that is allowed, or connects the account
  they are signed in to.

  The functions take the `oidc` that `athens.self-hosted.components.oidc` makes: see there
  for its `:provider` and `:who-signed-in`.

  The address that someone is sent to says what happened, in its `oidc` parameter:

  - `connected`, `identity-taken` or `connect-expired` after `ask-to-connect`
  - `not-invited` when there is no account and no invite that works
  - `unverified-address` when an account was not made because the provider did not verify
    the email address
  - `address-taken` when it was not made because another account has the address or the
    identity, also one that was taken away
  - `not-set-up` when it was not made because there is no first account yet
  - `missing-invite` for an invite address without a token
  - `cancelled` when they gave up at the provider
  - `unavailable` when the provider does not answer"
  (:require
    [athens.features.accounts.core        :as accounts]
    [athens.features.membership.core      :as membership]
    [athens.features.provider-groups.core :as provider-groups]
    [athens.features.provisioning.core    :as provisioning]
    [athens.features.sign-in.core         :as sign-in]
    [athens.lib.logging.core              :as log]
    [clojure.string                       :as str]
    [compojure.core                       :as compojure]
    [ring.middleware.oauth2               :as oauth2]
    [ring.util.response                   :as resp])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.time
      Instant)))


(defn- now-ms
  []
  (.toEpochMilli (Instant/now)))


(defn sign-up?
  "Checks whether everyone whom the provider lets in gets an account, given the settings
  of single sign-on. Only `true` counts: a text such as \"false\" lets nobody in."
  [{:keys [allow-sign-up?]}]
  (true? allow-sign-up?))


(defn- follow-provider!
  "Signing in does not depend on it: what cannot be done now is done at the next sign-in.
  When a directory knows the person, what it says counts."
  [store {:keys [rename! directory?]} {:user/keys [uid display-name] :as account} {:keys [email email-verified?] :as identity}]
  (let [of-directory (when directory? (provisioning/name-of store uid))
        name         (or of-directory (:name identity))]
    (when (and email-verified? (not of-directory))
      (accounts/follow-address! store uid email))
    (when-not (or (str/blank? name) (= display-name (str/trim name)))
      (try
        (rename! account name #(accounts/follow-name! store uid name))
        (catch Exception ex
          ;; Not its message, which can hold the name.
          (log/warn "Someone keeps the old name for now." {:error (.getName (class ex))}))))))


(defn- complete-or-login!
  [store {:keys [issuer sign-up? first-graph? welcome! directory?] :as settings} invite-token {:keys [email email-verified? name subject] :as identity}]
  (if-some [account (or (accounts/of-identity store issuer subject)
                        (when directory?
                          (provisioning/of-identity! store (assoc identity :issuer issuer))))]
    (do (follow-provider! store settings account identity)
        (accounts/active store (:user/uid account)))
    (let [claim {:email           email
                 :email-verified? email-verified?
                 ;; A provider need not give a name.
                 :display-name    (if (str/blank? name) (first (str/split (str email) #"@")) name)
                 :issuer          issuer
                 :subject         subject}]
      (when-some [user (cond
                         invite-token (membership/accept! store invite-token claim)
                         sign-up?     (membership/sign-up! store claim first-graph?))]
        (welcome! store (:user/uid user))
        user))))


(def ^:private connect-time-ms
  "How long someone has to sign in at the provider after asking to connect."
  (* 10 60 1000))


(defn ask-to-connect
  "Returns the session with a mark: when this browser comes back from the provider within
  ten minutes, the account that is signed in is connected to the identity that it comes
  back with. The caller has checked the password of that account first. Whoever finds a
  browser signed in must not be able to take the account over."
  [session]
  (assoc session :oidc/connect-until (+ (now-ms) connect-time-ms)))


(defn- go-to-app
  ([session]
   (assoc (resp/redirect "/") :session session))
  ([session outcome]
   (assoc (resp/redirect (str "/?oidc=" outcome)) :session session)))


(defn- start-session
  "The session of someone who just signed in at the provider. When it says what groups they
  are in, that is remembered, and has to be said again as often as groups need it."
  [store {:keys [remember-groups!]} {:keys [groups]} {:user/keys [uid] :as user}]
  (if groups
    (do (remember-groups! store uid groups)
        (sign-in/start user provider-groups/days))
    (sign-in/start user)))


(defn- connect!
  "Never signs in to another account, also when the identity has one."
  [store {:keys [issuer] :as settings} {:keys [subject] :as identity} {:oidc/keys [connect-until] :as session}]
  (let [user (sign-in/signed-in store session)]
    (if (and user (< (now-ms) connect-until))
      (try
        (accounts/connect! store (:user/uid user) {:issuer issuer :subject subject})
        (go-to-app (start-session store settings identity user) "connected")
        (catch ExceptionInfo ex
          (if (= :conflict (:refused (ex-data ex)))
            (go-to-app (sign-in/start user) "identity-taken")
            (throw ex))))
      (go-to-app (some-> user sign-in/start) "connect-expired"))))


(defn- sign-in!
  [store settings identity invite-token]
  (try
    (if-let [user (complete-or-login! store settings invite-token identity)]
      (go-to-app (start-session store settings identity user))
      (go-to-app nil "not-invited"))
    (catch ExceptionInfo ex
      (if-let [refused (:refused (ex-data ex))]
        (go-to-app nil (case refused
                         (:unverified-oidc-email :invalid-email) "unverified-address"
                         :conflict                               "address-taken"
                         :no-first-account                       "not-set-up"
                         "not-invited"))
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
  [store {:keys [provider who-signed-in]} settings]
  (fn [{:keys [session] :as request}]
    (if provider
      (if-let [identity (let [{:keys [token id-token]} (get-in request [:oauth2/access-tokens :oidc])]
                          (who-signed-in token id-token))]
        (if (:oidc/connect-until session)
          (connect! store settings identity session)
          (sign-in! store settings identity (:oidc/invite-token session)))
        (give-up request "unavailable"))
      {:status 404 :headers {} :body "OIDC not configured"})))


(defn routes
  "Returns the Ring handler of the two addresses of single sign-on, or nil for any other:

  - `GET /oidc/invite?invite-token=...` starts to accept an invite.
  - `GET /oidc/complete` is where someone comes back to from the provider. It signs in the
    account of their identity, makes an account, or connects the account that is signed in,
    when `ask-to-connect` allowed it. `wrap` goes around it. It answers 404 when `oidc` has
    no provider.

  `settings` has these keys:

  - `:issuer`, the address that names the provider
  - `:sign-up?`, whether someone without an account and an invite gets an account, as
    `membership/sign-up!` makes it. An invite that does not work is still refused.
  - `:first-graph?`, whether such an account is in the first graph
  - `:directory?`, whether a directory says who has an account. Someone then signs in to the
    account that `provisioning/of-identity!` gives them, and keeps the name and the address
    that the directory has for them.
  - `:welcome!`, a function of the store and the uid of each new account
  - `:remember-groups!`, a function of the store, the uid of an account and the names of its
    groups, called at each sign-in where the provider says them. It has to do what
    `provider-groups/remember!` does. The session then lasts `provider-groups/days`.
  - `:rename!`, a function of an account, its new name, and a function without arguments that
    saves that name. It calls this function, or throws when the name must stay for now.

  Someone without a name at the provider gets the part of their email address before the `@`.
  At each later sign-in, the account gets the address that the provider has verified, as
  `accounts/follow-address!` does it. It also gets the name that the provider has, if any."
  [store oidc settings]
  (compojure/routes
    (compojure/GET "/oidc/invite" request ((make-invite-start-handler) request))
    (compojure/GET "/oidc/complete" request ((make-complete-handler store oidc settings) request))))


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
               (sign-in/https? request) (assoc :scheme :https)))))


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


(defn wrap
  "Ring middleware that sends people to the provider and back, at `/oidc/login` and
  `/oidc/callback`. It needs the session and the query parameters of a request. Does
  nothing when `oidc` has no provider.

  While the provider does not answer, or gives no token, whoever was signed in still is."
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
