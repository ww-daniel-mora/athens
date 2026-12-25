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


(defn- login-response
  [user]
  {:status  200
   :session (auth/session-for user)
   :body    {:user/uid          (:user/uid user)
             :user/display-name (:user/display-name user)
             :user/role         (:user/role user)}})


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
                (login-response user))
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
          (login-response user))
        (catch ExceptionInfo ex
          (or (problem/from-secure-store-exception ex) (throw ex)))))))


(defn- session-handler
  [store config invitation-mailer]
  (fn [{:keys [session]}]
    (if-let [user (auth/active-session-user store session)]
      {:status 200
       :body   {:user/uid          (:user/uid user)
                :user/display-name (:user/display-name user)
                :user/role         (:user/role user)
                :user/email        (:user/email user)
                :user/auth-method  (:user/auth-method user)
                :oidc-enabled?     (boolean (get-in config [:config :oidc]))
                :smtp-enabled?     (mailer/enabled? invitation-mailer)
                ;; Every logged-in user needs these to render UI
                ;; correctly (Tasks/Queries/etc. gate rendering for
                ;; everyone, not just admins) - not on the 401 body
                ;; below, unlike oidc/smtp: there's no pre-login UI that
                ;; needs them.
                :instance-features (secure-store/instance-features store)}}
      (-> (problem/unauthorized "Not logged in.")
          (update :body assoc
                  :bootstrap-available? (not (auth/any-users? store))
                  :oidc-enabled?        (boolean (get-in config [:config :oidc]))
                  :smtp-enabled?        (mailer/enabled? invitation-mailer))))))


(defn- logout-handler
  [_request]
  {:status 200 :session nil :body {:ok true}})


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
          (login-response
            (secure-store/bootstrap-admin!
              store {:email email :password password :display-name display-name}))
          (catch ExceptionInfo ex
            (or (problem/from-secure-store-exception ex) (throw ex))))))))


(defn routes
  [store config invitation-mailer]
  ["/auth"
   ["/session"
    {:get {:summary   "Who the current session belongs to, if any - and whether bootstrap/OIDC/SMTP are available."
           :responses {200 {:body v1-schema/session-response}
                       401 {:body v1-schema/session-unauthenticated-response}}
           :handler   (session-handler store config invitation-mailer)}}]

   ["/login"
    {:post {:summary    "Authenticate with email/password, establishing a session."
            :parameters {:body v1-schema/login-body}
            :responses  {200 {:body v1-schema/session-account}
                         401 {:body v1-schema/problem-response}
                         429 {:body v1-schema/problem-response}}
            :handler    (login-handler store)}}]

   ["/logout"
    {:post {:summary   "Clears the current session."
            :responses {200 {:body [:map [:ok :boolean]]}}
            :handler   logout-handler}}]

   ["/bootstrap"
    {:post {:summary    "One-time creation of the first (admin) account on a fresh instance - gated by a process-lifetime token surfaced only via server logs."
            :parameters {:body v1-schema/bootstrap-body}
            :responses  {200 {:body v1-schema/session-account}
                         403 {:body v1-schema/problem-response}}
            :handler    (bootstrap-handler store config)}}]

   ["/complete-invite"
    {:post {:summary    "Claims a pending invitation, setting a password and establishing a session."
            :parameters {:body v1-schema/complete-invite-body}
            :responses  {200 {:body v1-schema/session-account}
                         400 {:body v1-schema/problem-response}}
            :handler    (complete-invite-handler store)}}]])
