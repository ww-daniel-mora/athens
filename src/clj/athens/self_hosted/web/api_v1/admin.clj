(ns athens.self-hosted.web.api-v1.admin
  "Admin account listing/invitation management under /api/v1 - with the
  session cookie only, never a token (docs/adr/0017). Account mutation (role/revoke)
  lives in api-v1.users instead - the account resource has one canonical
  location, PATCH/DELETE /users/:uid (docs/adr/0005), used by both
  self-service and admin actions. No route-level admin check is
  duplicated here: every SecureStore call below (list-accounts,
  create-link-invite!, etc) already calls its own require-admin! against
  the LIVE actor-uid inside its own transaction, the same 'ownership
  scoped in the domain layer, not check-then-act' discipline api-v1.tokens
  already follows - a non-admin actor gets a real 403
  (:secure-store/error :admin-required, mapped by web.errors) from
  the first domain call, not a route-level gate guessing at the same
  answer ahead of time."
  (:require
    [athens.lib.problem.core                         :as problem]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.health                       :as health]
    [athens.self-hosted.secure-store                 :as secure-store]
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
  "SecureStore and InvitationMailer are two independent exception
  taxonomies (:secure-store/error vs :invitation-mailer/error, see
  invitation_mailer.clj's own protocol) - both surface as a real RFC 9457
  problem here rather than only the former, or callers below would need
  their own duplicate catch for mailer-specific failures."
  [^ExceptionInfo ex]
  (or (errors/from-secure-store-exception ex)
      (when-let [category (:invitation-mailer/error (ex-data ex))]
        (problem/problem 503 category (ex-message ex)))))


(defn- list-handler
  "`find-all` gives everything that the admin with this uid may see."
  [list-name position compare-positions find-all]
  (fn [{:keys [actor parameters]}]
    (try
      (collection/answer (:query parameters)
                         {:list-name       list-name
                          :position        position
                          :position-schema [:tuple :string :string]
                          :fetch           (collection/sorted position (find-all (:user/uid actor)) compare-positions)})
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn- create-link-invite-handler
  [store invitation-mailer]
  (fn [{:keys [actor parameters]}]
    (try
      (let [{:keys [role]} (:body parameters)
            {:keys [invite raw-token]}
            (secure-store/create-link-invite! store (:user/uid actor) role)]
        {:status 201
         ;; The sole response containing this one-time raw secret.
         :body   (assoc invite :invite/url (mailer/invitation-url invitation-mailer raw-token))})
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn- deliver-email-invite!
  [store invitation-mailer {:keys [invite raw-token]}]
  (try
    (let [{:keys [attempts]}
          (mailer/send-invitation-email! invitation-mailer invite raw-token)]
      (secure-store/mark-email-invite-sent! store (:invite/uid invite) attempts)
      {:status 201
       :body   (assoc invite
                      :invite/email-delivery-status :sent
                      :invite/email-delivery-attempts attempts)})
    (catch ExceptionInfo ex
      (if (= :delivery-failed (:invitation-mailer/error (ex-data ex)))
        (let [{:keys [attempts error-code]} (ex-data ex)]
          (secure-store/fail-email-invite! store (:invite/uid invite) attempts error-code)
          (problem/problem 503 :delivery-failed "Invitation email delivery failed; the invitation was revoked."))
        ;; Configuration/domain exceptions are expected; programming
        ;; exceptions deliberately escape and leave a visible :pending row.
        (or (expected-error-response ex) (throw ex))))))


(defn- create-email-invite-handler
  [store invitation-mailer]
  (fn [{:keys [actor parameters]}]
    (if-not (mailer/enabled? invitation-mailer)
      (problem/problem 503 :not-configured "Email invitations are unavailable because SMTP is not configured.")
      (try
        (->> (secure-store/create-email-invite!
               store (:user/uid actor) (get-in parameters [:body :email]) (get-in parameters [:body :role]))
             (deliver-email-invite! store invitation-mailer))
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
      (secure-store/revoke-invite! store (:user/uid actor) (get-in parameters [:path :uid]))
      {:status 204}
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn- resend-invite-handler
  [store invitation-mailer]
  (fn [{:keys [actor parameters]}]
    (if-not (mailer/enabled? invitation-mailer)
      (problem/problem 503 :not-configured "Email invitations are unavailable because SMTP is not configured.")
      (try
        (->> (secure-store/resend-email-invite! store (:user/uid actor) (get-in parameters [:path :uid]))
             (deliver-email-invite! store invitation-mailer))
        (catch ExceptionInfo ex
          (or (expected-error-response ex) (throw ex)))))))


(defn- instance-status-handler
  [store invitation-mailer datascript op-log config]
  (fn [{:keys [actor]}]
    (try
      (secure-store/assert-admin! store (:user/uid actor))
      {:status 200
       :body   {:version            (version/current)
                :oidc-enabled?      (boolean (get-in config [:config :oidc]))
                :smtp-enabled?      (mailer/enabled? invitation-mailer)
                :assets-backend     (-> config :config :assets :backend)
                :upload-limit-bytes (or (-> config :config :assets :max-upload-bytes)
                                        web.assets/default-max-upload-bytes)
                :metrics-enabled?   (boolean (-> config :config :metrics :enabled?))
                :health             (health/check datascript op-log store)}}
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn routes
  [store invitation-mailer datascript op-log config]
  ["/admin"
   (merge actor/session-only actor/of-account)
   ["/users"
    {:get {:openapi    {:operationId "listAccounts"}
           :tags       ["People"]
           :summary    "Every account, by email address. For an admin"
           :parameters {:query collection/query}
           :responses  (merge {200 {:body (collection/of v1-schema/account)}} (v1-schema/problems 403))
           :handler    (list-handler "accounts" (juxt :user/email :user/uid) compare
                                     #(mapv actor/public-account (secure-store/list-accounts store %)))}}]

   ["/invites"
    {:tags ["People"]}
    [""
     {:get  {:openapi     {:operationId "listInvites"}
             :summary     "Every invite, newest first. For an admin"
             :description "Also those that are used or revoked."
             :parameters  {:query collection/query}
             :responses   (merge {200 {:body (collection/of v1-schema/invite)}} (v1-schema/problems 403))
             :handler     (list-handler "invites" (juxt :invite/created-at :invite/uid) collection/newest-first
                                        #(secure-store/list-invites store %))}
      :post {:openapi    {:operationId "createInvite"}
             :summary    "Invite someone. For an admin"
             :parameters {:body v1-schema/invite-create-body}
             :responses  (merge {201 {:body v1-schema/invite-created}} (v1-schema/problems 403 409))
             :handler    (invite-handler store invitation-mailer)}}]
    ["/:uid"
     {:delete {:openapi    {:operationId "revokeInvite"}
               :summary    "Revoke an invite. For an admin"
               :parameters {:path v1-schema/uid-path}
               :responses  (merge {204 {}} (v1-schema/problems 403 404 409))
               :handler    (revoke-invite-handler store)}}]
    ["/:uid/resend"
     {:post {:openapi     {:operationId "resendInvite"}
             :summary     "Send an invite by email again. For an admin"
             :description "Revokes it and makes a new one, which is the answer."
             :parameters  {:path v1-schema/uid-path}
             :responses   (merge {201 {:body v1-schema/invite-created}} (v1-schema/problems 403 404 409))
             :handler     (resend-invite-handler store invitation-mailer)}}]]

   ["/instance"
    {:get {:openapi   {:operationId "getInstance"}
           :tags      ["Server"]
           :summary   "How this Athens is set up, and whether it works. For an admin"
           :responses (merge {200 {:body v1-schema/instance}} (v1-schema/problems 403))
           :handler   (instance-status-handler store invitation-mailer datascript op-log config)}}]])
