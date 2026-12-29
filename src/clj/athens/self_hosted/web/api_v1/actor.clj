(ns athens.self-hosted.web.api-v1.actor
  "The one shared actor-resolution middleware for /api/v1 - see
  docs/adr/0003-unified-api-v1-root-with-dual-authentication.md. Produces
  an identical actor map whether the request carries a live session
  cookie or a PAT Bearer token, re-checked live against SecureStore on
  every single request (no caching, matching auth/active-session-user's
  and auth/active-api-token-account's own 'never trust a cache'
  discipline). Every /api/v1 route authenticates through this one function,
  not a locally hand-copied wrap-require-user."
  (:require
    [athens.lib.problem.core               :as problem]
    [athens.self-hosted.auth               :as auth]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.secure-store       :as secure-store]
    [athens.self-hosted.web.api-v1.schema  :as v1-schema]))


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
  on an unrelated ambient cookie), otherwise the session cookie. A token is one of
  Athens, or one of the OIDC provider for the account that is connected to it: see
  `athens.lib.oidc.core/read-access-token` for `read-access-token`, which can be nil. Returns
  nil if neither resolves to a live, active account."
  [store read-access-token request]
  (if-let [token (bearer-token request)]
    (or (auth/active-api-token-account store token)
        (when-some [{:keys [issuer subject access]} (when read-access-token (read-access-token token))]
          (some-> (secure-store/active-account-by-oidc store issuer subject)
                  (assoc :token/access access))))
    (auth/active-session-user store (:session request))))


(defn wrap-actor
  "401s outright if no credential resolves - no anonymous fallthrough.
  Attaches the narrowed, safe account map under :actor, never the raw
  SecureStore row (see public-account). What a token may do is `:access`, for
  `wrap-access`. A session has none, as it may do all that the account may."
  [handler store read-access-token]
  (fn [request]
    (let [path (if (bearer-token request) "pat" "session")]
      (if-let [account (resolve-actor store read-access-token request)]
        (do (metrics/inc! :athens/auth-outcomes-total {:path path :outcome "success"})
            (handler (assoc request :actor (public-account account) :access (:token/access account))))
        (do (metrics/inc! :athens/auth-outcomes-total {:path path :outcome "failure"})
            (problem/unauthorized "A valid session or Bearer token is required."))))))


(def of-account
  "Route data for what is about an account or about all of Athens. Every other route is
  about a graph, and needs someone who is in it."
  {:of-account true})


(def wrap-graph
  "Refuses whoever is not in the graph, and any token for another graph than the first:
  nobody has said yet what an agent may do there. The answer is the one for a graph that
  is not there."
  {:name    ::wrap-graph
   :compile (fn [{:keys [of-account]} _]
              (when-not of-account
                (fn [handler store graph]
                  (fn [{:keys [actor] :as request}]
                    (if (and (or (= secure-store/first-graph graph) (nil? (bearer-token request)))
                             (secure-store/member? store graph (:user/uid actor)))
                      (handler request)
                      (problem/not-found "There is no such graph."))))))})


(def session-only
  "Route data for what no token may do."
  {:access    :session
   :openapi   {:security [{:session []}]}
   :responses (v1-schema/problems 403)})


(def wrap-access
  "Refuses a token that may not use a route. The `:access` of a route is `:read`,
  `:write`, or `:session` for no token at all, which is also what a route without
  `:access` has."
  {:name    ::wrap-access
   :compile (fn [{needed :access} _]
              (let [enough (case needed
                             :read  #{:read :write}
                             :write #{:write}
                             (nil :session) #{})]
                (fn [handler]
                  (fn [{:keys [access] :as request}]
                    (cond
                      (or (nil? access) (enough access)) (handler request)
                      (= :write needed) (problem/forbidden "This token can only read.")
                      :else             (problem/forbidden "A token cannot do this. Sign in to Athens instead."))))))})
