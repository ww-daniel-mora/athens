(ns athens.self-hosted.web.api-v1.actor
  "The one shared actor-resolution middleware for /api/v1 - see
  docs/adr/0003-unified-api-v1-root-with-dual-authentication.md. Produces
  an identical actor map whether the request carries a live session
  cookie or a PAT Bearer token, re-checked live against SecureStore on
  every single request (no caching, matching auth/active-session-user's
  and auth/active-api-token-account's own 'never trust a cache'
  discipline). Every /api/v1 route - graph and, from later tickets,
  every non-graph domain too - authenticates through this one function,
  not a locally hand-copied wrap-require-user."
  (:require
    [athens.self-hosted.auth               :as auth]
    [athens.self-hosted.components.metrics :as metrics]))


(def public-account-keys
  "The safe subset of a SecureStore account row ever attached to a
  request or returned in a response - excludes :user/password-hash,
  :user/oidc-issuer, :user/oidc-subject (see secure-store.clj's ->account,
  which returns the full row including credential material - callers must
  never pass that raw map further than this narrowing)."
  [:user/uid :user/email :user/display-name :user/role
   :user/status :user/auth-method :user/created-at
   :user/updated-at :user/revoked-at])


(defn public-account
  [account]
  (select-keys account public-account-keys))


(defn- bearer-token
  [request]
  (let [header (get-in request [:headers "authorization"])]
    (when (and header (.startsWith ^String header "Bearer "))
      (subs header 7))))


(defn resolve-actor
  "Bearer first (if the header is present at all, that's the credential -
  never falls back to a session just because the token turns out to be
  invalid, which would silently let a forged/expired bearer request ride
  on an unrelated ambient cookie), otherwise the session cookie. Returns
  nil if neither resolves to a live, active account."
  [secure-store request]
  (if-let [token (bearer-token request)]
    (auth/active-api-token-account secure-store token)
    (auth/active-session-user secure-store (:session request))))


(defn wrap-actor
  "401s outright if no credential resolves - no anonymous fallthrough.
  Attaches the narrowed, safe account map under :actor, never the raw
  SecureStore row (see public-account)."
  [handler secure-store]
  (fn [request]
    (let [path (if (bearer-token request) "pat" "session")]
      (if-let [account (resolve-actor secure-store request)]
        (do (metrics/inc! :athens/auth-outcomes-total {:path path :outcome "success"})
            (handler (assoc request :actor (public-account account))))
        (do (metrics/inc! :athens/auth-outcomes-total {:path path :outcome "failure"})
            {:status 401
             :body   {:error "A valid session or Bearer token is required."}})))))
