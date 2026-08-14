(ns athens.self-hosted.web.api-v1.admin
  "Admin account listing/invitation management under /api/v1 - session or
  PAT Bearer, either way (docs/adr/0003). Account mutation (role/revoke)
  lives in api-v1.users instead - the account resource has one canonical
  location, PATCH/DELETE /users/:uid (docs/adr/0005), used by both
  self-service and admin actions. No route-level admin check is
  duplicated here: every SecureStore call below (list-accounts,
  create-link-invite!, etc) already calls its own require-admin! against
  the LIVE actor-uid inside its own transaction, the same 'ownership
  scoped in the domain layer, not check-then-act' discipline api-v1.tokens
  already follows - a non-admin actor gets a real 403
  (:secure-store/error :admin-required, mapped by api-v1.problem) from
  the first domain call, not a route-level gate guessing at the same
  answer ahead of time."
  (:require
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.health                       :as health]
    [athens.self-hosted.secure-store                 :as secure-store]
    [athens.self-hosted.version                      :as version]
    [athens.self-hosted.web.api-v1.actor             :as actor]
    [athens.self-hosted.web.api-v1.problem           :as problem]
    [athens.self-hosted.web.api-v1.schema            :as v1-schema]
    [athens.self-hosted.web.assets                   :as web.assets])
  (:import
    (clojure.lang ExceptionInfo)))


(defn- expected-error-response
  "SecureStore and InvitationMailer are two independent exception
  taxonomies (:secure-store/error vs :invitation-mailer/error, see
  invitation_mailer.clj's own protocol) - both surface as a real RFC 9457
  problem here rather than only the former, or callers below would need
  their own duplicate catch for mailer-specific failures."
  [^ExceptionInfo ex]
  (or (problem/from-secure-store-exception ex)
      (when-let [category (:invitation-mailer/error (ex-data ex))]
        (problem/problem 503 category (ex-message ex)))))


(defn- list-handler
  [store]
  (fn [{:keys [actor]}]
    (try
      (let [actor-uid (:user/uid actor)]
        {:status 200
         :body   {:users   (mapv actor/public-account (secure-store/list-accounts store actor-uid))
                  :invites (secure-store/list-invites store actor-uid)}})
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
         :body   {:invite invite
                  ;; The sole response containing this one-time raw secret.
                  :url    (mailer/invitation-url invitation-mailer raw-token)}})
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn- deliver-email-invite!
  [store invitation-mailer {:keys [invite raw-token]}]
  (try
    (let [{:keys [attempts]}
          (mailer/send-invitation-email! invitation-mailer invite raw-token)]
      (secure-store/mark-email-invite-sent! store (:invite/uid invite) attempts)
      {:status 201
       :body   {:invite (assoc invite
                                :invite/email-delivery-status :sent
                                :invite/email-delivery-attempts attempts)}})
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
      (case (some-> (get-in parameters [:body :kind]) keyword)
        :link  (link request)
        :email (email request)
        (problem/validation-failed "Invitation kind must be link or email.")))))


(defn- revoke-invite-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      {:status 200
       :body   {:invite (secure-store/revoke-invite! store (:user/uid actor) (get-in parameters [:path :uid]))}}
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
  [store invitation-mailer datascript fluree config]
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
                :health             (health/check datascript fluree config store)}}
      (catch ExceptionInfo ex
        (or (expected-error-response ex) (throw ex))))))


(defn routes
  [store invitation-mailer datascript fluree config]
  ["/admin"
   ["/users"
    {:get {:summary   "Every account and pending/past invitation - admin only."
           :responses {200 {:body [:map [:users [:vector v1-schema/account]]
                                   [:invites [:vector v1-schema/invite]]]}
                       403 {:body v1-schema/problem-response}}
           :handler   (list-handler store)}}]

   ["/invites"
    {:post {:summary    "Creates a link or email invitation, dispatching on :kind - the one canonical way to create an invite (docs/adr/0005)."
            :parameters {:body v1-schema/invite-create-body}
            :responses  {201 {:body v1-schema/invite-created}
                         400 {:body v1-schema/problem-response}
                         403 {:body v1-schema/problem-response}}
            :handler    (invite-handler store invitation-mailer)}}]

   ["/invites/:uid"
    {:delete {:summary    "Revokes a pending invitation."
              :parameters {:path v1-schema/uid-path}
              :responses  {200 {:body [:map [:invite v1-schema/invite]]}
                           400 {:body v1-schema/problem-response}
                           403 {:body v1-schema/problem-response}}
              :handler    (revoke-invite-handler store)}}]

   ["/invites/:uid/resend"
    {:post {:summary    "Revokes and recreates a pending email invitation, resending it - kept as an action route (docs/adr/0005): it's a compound revoke+recreate, not a single-resource update."
            :parameters {:path v1-schema/uid-path}
            :responses  {201 {:body v1-schema/invite-created}
                         400 {:body v1-schema/problem-response}
                         403 {:body v1-schema/problem-response}
                         503 {:body v1-schema/problem-response}}
            :handler    (resend-invite-handler store invitation-mailer)}}]

   ["/instance"
    {:get {:summary   "Admin-only instance facts: OIDC/SMTP configuration, assets backend, metrics enablement, DB/ledger health."
           :responses {200 {:body v1-schema/instance-status-response}
                       403 {:body v1-schema/problem-response}}
           :handler   (instance-status-handler store invitation-mailer datascript fluree config)}}]])
