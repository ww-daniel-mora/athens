(ns athens.self-hosted.web.api-v1.admin
  "Admin account listing/invitation management under /api/v1 - with the
  session cookie only, never a token (docs/adr/0017). Account mutation (role/revoke)
  lives in api-v1.users instead - the account resource has one canonical
  location, PATCH/DELETE /users/:uid (docs/adr/0005), used by both
  self-service and admin actions. No route-level admin check is
  duplicated here: every call below (accounts/all,
  membership/invite!, etc) already calls its own require-admin! against
  the LIVE actor-uid inside its own transaction, the same 'ownership
  scoped in the domain layer, not check-then-act' discipline api-v1.tokens
  already follows - a non-admin actor gets a real 403
  (a refusal :admin-required, mapped by web.errors) from
  the first domain call, not a route-level gate guessing at the same
  answer ahead of time."
  (:require
    [athens.features.accounts.core                   :as accounts]
    [athens.features.graph-access.core               :as graph-access]
    [athens.features.membership.core                 :as membership]
    [athens.features.server-setup.core               :as server-setup]
    [athens.lib.problem.core                         :as problem]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.health                       :as health]
    [athens.self-hosted.setup                        :as setup]
    [athens.self-hosted.version                      :as version]
    [athens.self-hosted.web.api-v1.actor             :as actor]
    [athens.self-hosted.web.api-v1.collection        :as collection]
    [athens.self-hosted.web.api-v1.schema            :as v1-schema]
    [athens.self-hosted.web.assets                   :as web.assets]
    [athens.self-hosted.web.errors                   :as errors])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- expected-error-response
  "The answer for a refusal, as `errors/from-refusal` gives it, and for
  an error of the InvitationMailer. Returns nil for any other exception."
  [^ExceptionInfo ex]
  (or (errors/from-refusal ex)
      (when-let [category (:invitation-mailer/error (ex-data ex))]
        (problem/problem 503 category (ex-message ex)))))


(def ^:private two-texts [:tuple :string :string])


(defn- list-handler
  "`find-all` gives everything that the admin with this uid may see. A `position` fits
  `position-schema`."
  [list-name position position-schema compare-positions find-all]
  (fn [{:keys [actor parameters]}]
    (try
      (collection/answer (:query parameters)
                         {:list-name       list-name
                          :position        position
                          :position-schema position-schema
                          :fetch           (collection/sorted position (find-all (:user/uid actor)) compare-positions)})
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn- with-size
  [blocks-of graph]
  (assoc graph :blocks (blocks-of graph)))


(defn- graphs-handler
  "Counts only what it answers with."
  [store blocks-of]
  (let [handler (list-handler "all graphs" (juxt :graph/created-at :graph/uid) two-texts compare
                              #(graph-access/all store %))]
    (fn [request]
      (let [{:keys [status] :as response} (handler request)]
        (cond-> response
          (= 200 status) (update-in [:body :data] (partial mapv (partial with-size blocks-of))))))))


(defn- name-owner-handler
  [store blocks-of]
  (fn [{:keys [actor parameters]}]
    (try
      {:status 200
       :body   (with-size blocks-of
                 (graph-access/name-owner! store (:user/uid actor) (get-in parameters [:path :uid])
                                           (get-in parameters [:body :user])))}
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn- create-link-invite-handler
  [store invitation-mailer]
  (fn [{:keys [actor parameters]}]
    (try
      (let [{:keys [role graph]}  (:body parameters)
            {:invite/keys [token]
             :as          invite} (membership/invite! store (:user/uid actor) {:kind :link :role role :graph graph})]
        {:status 201
         ;; The sole response containing this one-time raw secret.
         :body   (-> invite
                     (dissoc :invite/token)
                     (assoc :invite/url (mailer/invitation-url invitation-mailer token)))})
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn- email-sender
  "The mailer in the shape that `membership/invite!` and `membership/resend!` take. An
  error that is not one of delivery goes through."
  [invitation-mailer]
  (fn [invite raw-token]
    (try
      {:sent?    true
       :attempts (:attempts (mailer/send-invitation-email! invitation-mailer invite raw-token))}
      (catch ExceptionInfo ex
        (if (= :delivery-failed (:invitation-mailer/error (ex-data ex)))
          (assoc (select-keys (ex-data ex) [:attempts :error-code]) :sent? false)
          (throw ex))))))


(defn- create-email-invite-handler
  [store invitation-mailer]
  (fn [{:keys [actor parameters]}]
    (if-not (mailer/enabled? invitation-mailer)
      (problem/problem 503 :not-configured "Email invitations are unavailable because SMTP is not configured.")
      (try
        (let [{:keys [email role graph]} (:body parameters)]
          {:status 201
           :body   (membership/invite! store (:user/uid actor) {:kind :email :email email :role role :graph graph}
                                       (email-sender invitation-mailer))})
        (catch ExceptionInfo ex
          (or (expected-error-response ex) (throw ex)))))))


(defn- invite-handler
  [store invitation-mailer]
  (let [link  (create-link-invite-handler store invitation-mailer)
        email (create-email-invite-handler store invitation-mailer)]
    (fn [{:keys [parameters] :as request}]
      (case (get-in parameters [:body :kind])
        "link"  (link request)
        "email" (email request)))))


(defn- revoke-invite-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      (membership/revoke-invite! store (:user/uid actor) (get-in parameters [:path :uid]))
      {:status 204}
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn- resend-invite-handler
  [store invitation-mailer]
  (fn [{:keys [actor parameters]}]
    (if-not (mailer/enabled? invitation-mailer)
      (problem/problem 503 :not-configured "Email invitations are unavailable because SMTP is not configured.")
      (try
        {:status 201
         :body   (membership/resend! store (:user/uid actor) (get-in parameters [:path :uid])
                                     (email-sender invitation-mailer))}
        (catch ExceptionInfo ex
          (or (expected-error-response ex) (throw ex)))))))


(def ^:private state-names
  "What the API calls the states of `ai-service/state`."
  {:answers "answers" :refuses-key "refusesKey" :no-answer "noAnswer" :off "off"})


(defn- instance-status-handler
  [store invitation-mailer datascript op-log config]
  (fn [{:keys [actor]}]
    (try
      (accounts/require-admin! store (:user/uid actor))
      {:status 200
       :body   {:version            (version/current)
                :oidc-enabled?      (boolean (get-in config [:config :oidc]))
                :smtp-enabled?      (mailer/enabled? invitation-mailer)
                :assets-backend     (-> config :config :assets :backend)
                :upload-limit-bytes (or (-> config :config :assets :max-upload-bytes)
                                        web.assets/default-max-upload-bytes)
                :metrics-enabled?   (boolean (-> config :config :metrics :enabled?))
                :health             (health/check datascript op-log store)
                :ai-services        (update-vals (health/ai-services-check (setup/in-force (:config config) store)) state-names)
                :setup              (setup/describe (:config config) (mailer/configured invitation-mailer)
                                                    (server-setup/changes store))}}
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(def ^:private services
  "The services that can have more providers, by their name in the API."
  {"languageModel" :language-model "transcription" :transcription})


(defn- setup-handler
  "Answers with the setup after a change. `(check body)` throws when it cannot be made, and
  `(change! uid parameters)` makes it and returns all changes."
  [store invitation-mailer config status check change!]
  (fn [{:keys [actor parameters]}]
    (try
      (accounts/require-admin! store (:user/uid actor))
      (check (:body parameters))
      {:status status
       :body   (setup/describe (:config config) (mailer/configured invitation-mailer) (change! (:user/uid actor) parameters))}
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn routes
  "`blocks-of` gives how many blocks a graph has, one of those that `graph-access/all`
  returns, or nil."
  [store invitation-mailer datascript op-log config blocks-of]
  ["/admin"
   (merge actor/session-only actor/of-account)
   ["/users"
    {:get {:openapi    {:operationId "listAccounts"}
           :tags       ["People"]
           :summary    "Every account, by email address. For an admin"
           :parameters {:query collection/query}
           :responses  (merge {200 {:body (collection/of v1-schema/account)}} (v1-schema/problems 403))
           :handler    (list-handler "accounts" (juxt :user/email :user/uid) two-texts compare
                                     #(accounts/all store %))}}]

   ["/invites"
    {:tags ["People"]}
    [""
     {:get  {:openapi     {:operationId "listInvites"}
             :summary     "Every invite, newest first. For an admin"
             :description "Also those that are used or revoked."
             :parameters  {:query collection/query}
             :responses   (merge {200 {:body (collection/of v1-schema/invite)}} (v1-schema/problems 403))
             :handler     (list-handler "invites" (juxt :invite/created-at :invite/uid) two-texts collection/newest-first
                                        #(membership/invites store %))}
      :post {:openapi    {:operationId "createInvite"}
             :summary    "Invite someone to a graph. For an admin who owns it"
             :parameters {:body v1-schema/invite-create-body}
             :responses  (merge {201 {:body v1-schema/invite-created}} (v1-schema/problems 403 404 409))
             :handler    (invite-handler store invitation-mailer)}}]
    ["/:uid"
     {:delete {:openapi    {:operationId "revokeInvite"}
               :summary    "Revoke an invite. For an admin"
               :parameters {:path v1-schema/uid-path}
               :responses  (merge {204 {}} (v1-schema/problems 403 404 409))
               :handler    (revoke-invite-handler store)}}]
    ["/:uid/resend"
     {:post {:openapi     {:operationId "resendInvite"}
             :summary     "Send an invite by email again. For an admin who owns its graph"
             :description "Revokes it and makes a new one, which is the answer."
             :parameters  {:path v1-schema/uid-path}
             :responses   (merge {201 {:body v1-schema/invite-created}} (v1-schema/problems 403 404 409))
             :handler     (resend-invite-handler store invitation-mailer)}}]]

   ["/graphs"
    {:tags ["Graphs"]}
    [""
     {:get {:openapi     {:operationId "listAllGraphs"}
            :summary     "Every graph on this server, the oldest first. For an admin"
            :description "Which there are, who owns them and how large they are. An admin who is not in a graph cannot open it."
            :parameters  {:query collection/query}
            :responses   (merge {200 {:body (collection/of v1-schema/graph-summary)}} (v1-schema/problems 403))
            :handler     (graphs-handler store blocks-of)}}]
    ["/:uid/owner"
     {:put {:openapi     {:operationId "nameGraphOwner"}
            :summary     "Name an owner for a graph that has none. For an admin"
            :description "Only someone who is in the graph already."
            :parameters  {:path v1-schema/uid-path :body v1-schema/graph-owner-body}
            :responses   (merge {200 {:body v1-schema/graph-summary}} (v1-schema/problems 403 404 409))
            :handler     (name-owner-handler store blocks-of)}}]]

   ["/groups"
    {:get {:openapi     {:operationId "listDirectoryGroups"}
           :tags        ["Graphs"]
           :summary     "The groups of the directory, by name. For an admin"
           :description "All that Athens knows from the directory, with SCIM or LDAP, also those that nobody here is in. None without a directory, as single sign-on only says what groups one person is in."
           :parameters  {:query collection/query}
           :responses   (merge {200 {:body (collection/of v1-schema/group)}} (v1-schema/problems 403))
           :handler     (list-handler "directory groups" :group/name :string compare
                                      #(mapv (partial hash-map :group/name) (graph-access/groups-to-choose store %)))}}]

   ["/instance"
    {:get {:openapi   {:operationId "getInstance"}
           :tags      ["Server"]
           :summary   "How this Athens is set up, and whether it works. For an admin"
           :responses (merge {200 {:body v1-schema/instance}} (v1-schema/problems 403))
           :handler   (instance-status-handler store invitation-mailer datascript op-log config)}}]

   ["/instance/setup"
    {:tags ["Server"]}
    [""
     {:patch {:openapi     {:operationId "changeSetup"}
              :summary     "Change how this Athens is set up. For an admin"
              :description "Counts at once, and wins over the configuration of the server. Null takes a change back. What you leave out stays as it is, but a key, a user name and a password go when the address changes, as they are for one address."
              :parameters  {:body v1-schema/setup-body}
              :responses   (merge {200 {:body v1-schema/setup}} (v1-schema/problems 403 404))
              :handler     (setup-handler store invitation-mailer config 200 setup/check!
                                          (fn [uid {wanted :body}]
                                            (server-setup/change! store uid (setup/configured (:config config) invitation-mailer) wanted)))}}]
    ["/providers"
     {:post {:openapi     {:operationId "addProvider"}
             :summary     "Add a provider of a language model or of dictation, and use it. For an admin"
             :description "Counts at once. The one that was in use stays, with its key, and `changeSetup` goes back to it."
             :parameters  {:body v1-schema/provider-body}
             :responses   (merge {201 {:body v1-schema/setup}} (v1-schema/problems 403))
             :handler     (setup-handler store invitation-mailer config 201 setup/check-provider!
                                         (fn [uid {{:keys [service] :as provider} :body}]
                                           (server-setup/add-provider! store uid (services service) provider)))}}]
    ["/providers/:uid"
     {:parameters {:path v1-schema/uid-path}}
     [""
      {:patch  {:openapi     {:operationId "changeProvider"}
                :summary     "Change a provider that an admin added. For an admin"
                :description "What you leave out stays as it is, but the key goes when the address changes."
                :parameters  {:body v1-schema/provider-change-body}
                :responses   (merge {200 {:body v1-schema/setup}} (v1-schema/problems 403 404))
                :handler     (setup-handler store invitation-mailer config 200 setup/check-provider!
                                            (fn [uid {:keys [body path]}]
                                              (server-setup/change-provider! store uid (:uid path) body)))}
       :delete {:openapi     {:operationId "removeProvider"}
                :summary     "Remove a provider that an admin added, with its key. For an admin"
                :description "When it is in use, the one of the configuration is from now on."
                :responses   (merge {200 {:body v1-schema/setup}} (v1-schema/problems 403 404))
                :handler     (setup-handler store invitation-mailer config 200 identity
                                            (fn [uid {:keys [path]}]
                                              (server-setup/remove-provider! store uid (:uid path))))}}]]]])
