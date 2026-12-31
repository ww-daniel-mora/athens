(ns athens.self-hosted.web.api-v1.auth
  "Session/bootstrap/login/logout/invite-completion under /api/v1 - the one
  structural carve-out from dual-auth (docs/adr/0003): there's no
  credential yet to be a PAT request, so these routes are session-cookie
  only and never sit behind api-v1.actor/wrap-actor. CSRF still applies to
  the unsafe ones - they're session-sourced by definition, so
  components/web.clj's global wrap-anti-forgery-except-bearer gate covers
  them the same as every other cookie route, with no special-casing here.

  Who someone is comes from `athens.features.sign-in.core`: these routes only
  turn its answers into HTTP and metrics."
  (:require
    [athens.features.accounts.core                   :as accounts]
    [athens.features.instance-settings.core          :as instance-settings]
    [athens.features.membership.core                 :as membership]
    [athens.features.sign-in.core                    :as sign-in]
    [athens.features.single-sign-on.core             :as single-sign-on]
    [athens.lib.problem.core                         :as problem]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.components.metrics           :as metrics]
    [athens.self-hosted.components.oidc              :as oidc]
    [athens.self-hosted.directory                    :as directory]
    [athens.self-hosted.setup :as setup]
    [athens.self-hosted.web.api-v1.answers           :as v1-answers]
    [athens.self-hosted.web.api-v1.schema            :as v1-schema]
    [athens.self-hosted.web.errors                   :as errors]
    [clojure.string                                  :as str])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- signed-in
  [status account]
  {:status status :session (sign-in/start account) :body account})


(defn- with-password
  "The response of `on-right`, which gets the account, or of `on-wrong`. Everything that
  asks for a password shares one limit on guessing."
  [store limit email password on-right on-wrong]
  (let [{:keys [account refused]} (sign-in/try-password limit store email password)
        outcome                   #(metrics/inc! :athens/auth-outcomes-total {:path "password" :outcome %})]
    (case refused
      :limited        (do (outcome "limited")
                          (assoc-in (problem/problem 429 :too-many-requests "Too many attempts. Try again in a minute.")
                                    [:headers "Retry-After"] "60"))
      :wrong-password (do (outcome "failure")
                          (on-wrong))
      (do (outcome "success")
          (on-right account)))))


(defn- login-handler
  [store limit]
  (fn [{:keys [parameters]}]
    (let [{:keys [email password]} (:body parameters)]
      (with-password store limit email password
        #(signed-in 200 %)
        #(problem/unauthorized "Invalid email or password.")))))


(defn- connect-handler
  [store config limit]
  (fn [{:keys [parameters session]}]
    (let [user (sign-in/signed-in store session)]
      (cond
        (nil? user)
        (problem/unauthorized "Not logged in.")

        (nil? (get-in config [:config :oidc]))
        (problem/not-found "This Athens has no single sign-on.")

        :else
        (with-password store limit (:user/email user) (get-in parameters [:body :password])
          (fn [_] {:status 204 :session (single-sign-on/ask-to-connect session)})
          #(problem/forbidden "This is not your password."))))))


(defn- complete-invite-handler
  [store]
  (fn [{:keys [parameters]}]
    (let [{:keys [invite-token email display-name password]} (:body parameters)]
      (try
        (let [user (membership/accept!
                     store invite-token {:email email :display-name display-name :password password})]
          (directory/welcome! store (:user/uid user))
          (signed-in 201 user))
        (catch ExceptionInfo ex
          (or (errors/from-refusal ex) (throw ex)))))))


(defn- has?
  "Whether these settings have an AI service, and one that does `job`."
  ([settings service]
   (has? settings service (constantly true)))
  ([settings service job]
   (let [{:keys [url] :as service} (get settings service)]
     (boolean (and (not (str/blank? url)) (job service))))))


(defn- session-handler
  [store config invitation-mailer]
  (fn [{:keys [session]}]
    (if-let [user (sign-in/signed-in store session)]
      (let [settings (setup/in-force (:config config) store)]
        {:status 200
         :body   {:user              user
                  :instance-features (instance-settings/parts store)
                  :oidc-enabled?     (boolean (:oidc settings))
                  :groups-enabled?   (some? (oidc/group-source config))
                  :directory-enabled? (oidc/directory? config)
                  :sign-up-enabled?  (single-sign-on/sign-up? (:oidc settings))
                  :smtp-enabled?     (mailer/enabled? invitation-mailer)
                  :transcription-enabled? (has? settings :transcription)
                  :search-by-meaning-enabled? (has? settings :embeddings)
                  :text-cleanup-enabled? (has? settings :language-model :text-cleanup?)
                  :page-suggestions-enabled? (has? settings :language-model :page-suggestions?)
                  :ask                       (v1-answers/service (:language-model settings))}})
      (-> (problem/unauthorized "Not logged in.")
          (update :body assoc
                  :bootstrap-available? (not (accounts/any? store))
                  :oidc-enabled?        (boolean (get-in config [:config :oidc]))
                  :smtp-enabled?        (mailer/enabled? invitation-mailer))))))


(defn- logout-handler
  [_request]
  {:status 204 :session nil})


(defn- bootstrap-handler
  [store config]
  (fn [{:keys [parameters]}]
    (let [{:keys [email password display-name bootstrap-token]} (:body parameters)]
      (cond
        (accounts/any? store)
        (problem/forbidden "An account already exists - bootstrap is only available on a fresh instance.")

        (not (sign-in/setup-token? (-> config :config :bootstrap-token) bootstrap-token))
        (problem/forbidden "This is not the setup token. Copy it again, without the shell prompt that may follow it.")

        :else
        (try
          (signed-in
            201
            (membership/first-admin!
              store {:email email :password password :display-name display-name}))
          (catch ExceptionInfo ex
            (or (errors/from-refusal ex) (throw ex))))))))


(defn- route-data
  [store config invitation-mailer limit]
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
            :handler    (login-handler store limit)}}]

   ["/connect"
    {:post {:openapi    {:operationId "connectSingleSignOn"}
            :summary    "Ask to connect the account that is signed in to single sign-on"
            :description "Open `/oidc/login` in the same browser within ten minutes. The account is then connected to whoever signs in there, and its password stops working."
            :parameters {:body v1-schema/connect-body}
            :responses  (merge {204 {}} (v1-schema/problems 401 403 404 429))
            :handler    (connect-handler store config limit)}}]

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


(defn routes
  [store config invitation-mailer]
  (route-data store config invitation-mailer (sign-in/password-limit)))
