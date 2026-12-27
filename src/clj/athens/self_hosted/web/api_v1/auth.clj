(ns athens.self-hosted.web.api-v1.auth
  "Session/bootstrap/login/logout/invite-completion under /api/v1 - the one
  structural carve-out from dual-auth (docs/adr/0003): there's no
  credential yet to be a PAT request, so these routes are session-cookie
  only and never sit behind api-v1.actor/wrap-actor. CSRF still applies to
  the unsafe ones - they're session-sourced by definition, so
  components/web.clj's global wrap-anti-forgery-except-bearer gate covers
  them the same as every other cookie route, with no special-casing here.

  Calls straight into SecureStore/athens.self-hosted.auth's existing
  domain functions - no authentication logic is duplicated, mirrors
  web/auth.clj's behavior under the new root."
  (:require
    [athens.common-events                            :as common-events]
    [athens.self-hosted.auth                         :as auth]
    [athens.self-hosted.clients                      :as clients]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.components.metrics           :as metrics]
    [athens.self-hosted.secure-store                 :as secure-store]
    [athens.self-hosted.web.api-v1.actor             :as actor]
    [athens.self-hosted.web.api-v1.problem           :as problem]
    [athens.self-hosted.web.api-v1.schema            :as v1-schema]
    [clojure.string                                  :as str])
  (:import
    (clojure.lang
      ExceptionInfo)
    (com.github.benmanes.caffeine.cache
      Cache
      Caffeine)
    (io.github.bucket4j
      Bandwidth
      Bucket)
    (java.time
      Duration)
    (java.util.function
      Function)))


(defn- signed-in
  [status account]
  {:status status :session (auth/session-for account) :body (actor/public-account account)})


(defn- new-login-limiter
  "Ten attempts per email, then one every 30 seconds. Counted by email and not
  by address: behind a proxy every address is the proxy's, or a header that the
  caller wrote. So someone guessing can delay the owner's login, but the owner's
  open sessions are not affected."
  []
  (let [new-bucket (reify Function
                     (apply
                       [_ _]
                       (-> (Bucket/builder)
                           (.addLimit (-> (Bandwidth/builder)
                                          (.capacity 10)
                                          (.refillGreedy 1 (Duration/ofSeconds 30))
                                          .build))
                           .build)))
        buckets    (-> (Caffeine/newBuilder)
                       (.maximumSize 10000)
                       (.expireAfterAccess (Duration/ofMinutes 10))
                       .build)]
    {:allow? (fn [email] (.tryConsume ^Bucket (.get ^Cache buckets email new-bucket) 1))
     :reset! (fn [email] (.invalidate ^Cache buckets email))}))


(defn- login-handler
  [store]
  (let [{:keys [allow? reset!]} (new-login-limiter)]
    (fn [{:keys [parameters]}]
      (let [{:keys [email password]} (:body parameters)
            limit-key (str/lower-case (str/trim email))
            outcome   #(metrics/inc! :athens/auth-outcomes-total {:path "password" :outcome %})]
        (if-not (allow? limit-key)
          (do (outcome "limited")
              (assoc-in (problem/problem 429 :too-many-requests "Too many attempts. Try again in a minute.")
                        [:headers "Retry-After"] "60"))
          (if-let [user (secure-store/authenticate-password store email password)]
            (do (reset! limit-key)
                (outcome "success")
                (signed-in 200 user))
            (do (outcome "failure")
                (problem/unauthorized "Invalid email or password."))))))))


(defn- broadcast-directory-update!
  "Every already-connected session's local :users/directory is otherwise
  only ever fetched at that session's own login/profile-update (see
  athens.events.auth on the client side) - without this, a user who
  joins mid-session is invisible to @mention/task-assignee autocomplete
  for everyone else until they happen to reload."
  [store new-user-uid]
  (clients/broadcast!
    (common-events/build-users-directory-updated-event
      (secure-store/list-directory store new-user-uid))))


(defn- complete-invite-handler
  [store]
  (fn [{:keys [parameters]}]
    (let [{:keys [invite-token email display-name password]} (:body parameters)]
      (try
        (let [user (secure-store/consume-password-invite!
                     store invite-token {:email email :display-name display-name :password password})]
          (broadcast-directory-update! store (:user/uid user))
          (signed-in 201 user))
        (catch ExceptionInfo ex
          (or (problem/from-secure-store-exception ex) (throw ex)))))))


(defn- session-handler
  [store config invitation-mailer]
  (fn [{:keys [session]}]
    (if-let [user (auth/active-session-user store session)]
      {:status 200
       :body   {:user              (actor/public-account user)
                :instance-features (secure-store/instance-features store)
                :oidc-enabled?     (boolean (get-in config [:config :oidc]))
                :smtp-enabled?     (mailer/enabled? invitation-mailer)}}
      (-> (problem/unauthorized "Not logged in.")
          (update :body assoc
                  :bootstrap-available? (not (auth/any-users? store))
                  :oidc-enabled?        (boolean (get-in config [:config :oidc]))
                  :smtp-enabled?        (mailer/enabled? invitation-mailer))))))


(defn- logout-handler
  [_request]
  {:status 204 :session nil})


(defn- expected-bootstrap-token
  [config]
  (or (-> config :config :bootstrap-token) auth/bootstrap-token))


(defn- bootstrap-handler
  [store config]
  (fn [{:keys [parameters]}]
    (let [{:keys [email password display-name bootstrap-token]} (:body parameters)]
      (cond
        (auth/any-users? store)
        (problem/forbidden "An account already exists - bootstrap is only available on a fresh instance.")

        (not (auth/constant-time-eq? (some-> bootstrap-token str/trim) (expected-bootstrap-token config)))
        (problem/forbidden "This is not the setup token. Copy it again, without the shell prompt that may follow it.")

        :else
        (try
          (signed-in
            201
            (secure-store/bootstrap-admin!
              store {:email email :password password :display-name display-name}))
          (catch ExceptionInfo ex
            (or (problem/from-secure-store-exception ex) (throw ex))))))))


(defn routes
  [store config invitation-mailer]
  ["/auth"
   ;; There is no account yet to ask for.
   {:tags    ["Signing in"]
    :openapi {:security    []
              :description "A session is for a browser. The requests that change something need the header `X-Requested-With: XMLHttpRequest`."}}
   ["/session"
    {:get {:openapi   {:operationId "getSession"}
           :summary   "Who is signed in, and what this Athens can do"
           :responses {200 {:body v1-schema/session}
                       401 {:body v1-schema/session-missing :description "No one is signed in."}}
           :handler   (session-handler store config invitation-mailer)}}]

   ["/login"
    {:post {:openapi    {:operationId "signIn"}
            :summary    "Sign in"
            :parameters {:body v1-schema/login-body}
            :responses  (merge {200 {:body v1-schema/account :description "Signed in. The session is in a cookie."}}
                               (v1-schema/problems 401 403 429))
            :handler    (login-handler store)}}]

   ["/logout"
    {:post {:openapi   {:operationId "signOut"}
            :summary   "Sign out"
            :responses (merge {204 {}} (v1-schema/problems 403))
            :handler   logout-handler}}]

   ["/bootstrap"
    {:post {:openapi    {:operationId "createFirstAccount"}
            :summary    "Make the first account of a new Athens, which is an admin, and sign in"
            :parameters {:body v1-schema/bootstrap-body}
            :responses  (merge {201 {:body v1-schema/account}} (v1-schema/problems 403))
            :handler    (bootstrap-handler store config)}}]

   ["/complete-invite"
    {:post {:openapi    {:operationId "acceptInvite"}
            :summary    "Make an account with an invite, and sign in"
            :parameters {:body v1-schema/complete-invite-body}
            :responses  (merge {201 {:body v1-schema/account}} (v1-schema/problems 403 409))
            :handler    (complete-invite-handler store)}}]])
