(ns athens.self-hosted.web.admin
  "Admin-only account and invitation management backed by SecureStore."
  (:require
    [athens.self-hosted.auth                          :as auth]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.secure-store                  :as secure-store]
    [compojure.core                                   :as c])
  (:import
    (clojure.lang ExceptionInfo)))


(defn- current-admin
  [store session]
  (when-let [user (auth/active-session-user store session)]
    (when (= :admin (:user/role user)) user)))


(defn- wrap-require-admin
  [handler store]
  (fn [request]
    (if-let [admin (current-admin store (:session request))]
      (handler (assoc request :active-admin admin))
      {:status 403 :body {:error "Admin access required."}})))


(defn- safe-account
  [account]
  (select-keys account [:user/uid :user/email :user/display-name :user/role
                        :user/status :user/auth-method :user/created-at
                        :user/updated-at :user/revoked-at]))


(defn- safe-invite
  [invite]
  (select-keys invite [:invite/uid :invite/reserved-user-uid :invite/kind
                       :invite/email :invite/role :invite/inviter-user-uid
                       :invite/created-at :invite/expires-at
                       :invite/consumed-at :invite/revoked-at
                       :invite/email-delivery-status
                       :invite/email-delivery-attempts
                       :invite/email-delivered-at :invite/email-failed-at
                       :invite/email-last-error-code]))


(defn- expected-error-response
  [^ExceptionInfo ex status]
  (when (or (:secure-store/error (ex-data ex))
            (:invitation-mailer/error (ex-data ex)))
    {:status status :body {:error (ex-message ex)}}))


(defn- list-handler
  [store {:keys [active-admin]}]
  (let [actor-uid (:user/uid active-admin)]
    {:status 200
     :body   {:users   (mapv safe-account (secure-store/list-accounts store actor-uid))
              :invites (mapv safe-invite (secure-store/list-invites store actor-uid))}}))


(defn- create-link-invite-handler
  [store invitation-mailer {:keys [active-admin body-params]}]
  (try
    (let [{:keys [role]} body-params
          {:keys [invite raw-token]}
          (secure-store/create-link-invite! store (:user/uid active-admin) role)]
      {:status 201
       :body   {:invite (safe-invite invite)
                ;; The sole response containing this one-time raw secret.
                :url    (mailer/invitation-url invitation-mailer raw-token)}})
    (catch ExceptionInfo ex
      (or (expected-error-response ex 400) (throw ex)))))


(defn- deliver-email-invite!
  [store invitation-mailer {:keys [invite raw-token]}]
  (try
    (let [{:keys [attempts]}
          (mailer/send-invitation-email! invitation-mailer invite raw-token)]
      (secure-store/mark-email-invite-sent! store (:invite/uid invite) attempts)
      {:status 201 :body {:invite (safe-invite
                                    (assoc invite
                                           :invite/email-delivery-status :sent
                                           :invite/email-delivery-attempts attempts))}})
    (catch ExceptionInfo ex
      (if (= :delivery-failed (:invitation-mailer/error (ex-data ex)))
        (let [{:keys [attempts error-code]} (ex-data ex)]
          (secure-store/fail-email-invite! store (:invite/uid invite) attempts error-code)
          {:status 503 :body {:error "Invitation email delivery failed; the invitation was revoked."}})
        ;; Configuration/domain exceptions are expected; programming
        ;; exceptions deliberately escape and leave a visible :pending row.
        (or (expected-error-response ex 503) (throw ex))))))


(defn- create-email-invite-handler
  [store invitation-mailer {:keys [active-admin body-params]}]
  (if-not (mailer/enabled? invitation-mailer)
    {:status 503 :body {:error "Email invitations are unavailable because SMTP is not configured."}}
    (try
      (->> (secure-store/create-email-invite!
             store (:user/uid active-admin) (:email body-params) (:role body-params))
           (deliver-email-invite! store invitation-mailer))
      (catch ExceptionInfo ex
        (or (expected-error-response ex 400) (throw ex))))))


(defn- invite-handler
  [store invitation-mailer {:keys [body-params] :as request}]
  (case (some-> (:kind body-params) keyword)
    :link  (create-link-invite-handler store invitation-mailer request)
    :email (create-email-invite-handler store invitation-mailer request)
    {:status 400 :body {:error "Invitation kind must be link or email."}}))


(defn- update-role-handler
  [store {:keys [active-admin body-params] {:keys [uid]} :params}]
  (try
    {:status 200
     :body   {:user (safe-account
                      (secure-store/update-role!
                        store (:user/uid active-admin) uid (:role body-params)))}}
    (catch ExceptionInfo ex
      (or (expected-error-response ex 400) (throw ex)))))


(defn- revoke-account-handler
  [store {:keys [active-admin] {:keys [uid]} :params}]
  (try
    {:status 200
     :body   {:user (safe-account
                      (secure-store/revoke-account!
                        store (:user/uid active-admin) uid))}}
    (catch ExceptionInfo ex
      (or (expected-error-response ex 400) (throw ex)))))


(defn- revoke-invite-handler
  [store {:keys [active-admin] {:keys [uid]} :params}]
  (try
    {:status 200
     :body   {:invite (safe-invite
                        (secure-store/revoke-invite!
                          store (:user/uid active-admin) uid))}}
    (catch ExceptionInfo ex
      (or (expected-error-response ex 400) (throw ex)))))


(defn- resend-invite-handler
  [store invitation-mailer {:keys [active-admin] {:keys [uid]} :params}]
  (if-not (mailer/enabled? invitation-mailer)
    {:status 503 :body {:error "Email invitations are unavailable because SMTP is not configured."}}
    (try
      (->> (secure-store/resend-email-invite! store (:user/uid active-admin) uid)
           (deliver-email-invite! store invitation-mailer))
      (catch ExceptionInfo ex
        (or (expected-error-response ex 400) (throw ex))))))


(defn make-routes
  [store invitation-mailer]
  (c/context "/api/admin" []
    (wrap-require-admin
      (c/routes
        (c/GET "/users" request (list-handler store request))
        (c/POST "/invite" request (invite-handler store invitation-mailer request))
        (c/POST "/invites/link" request (create-link-invite-handler store invitation-mailer request))
        (c/POST "/invites/email" request (create-email-invite-handler store invitation-mailer request))
        (c/POST "/invites/:uid/revoke" request (revoke-invite-handler store request))
        (c/POST "/invites/:uid/resend" request (resend-invite-handler store invitation-mailer request))
        (c/POST "/users/:uid/role" request (update-role-handler store request))
        (c/POST "/users/:uid/revoke" request (revoke-account-handler store request)))
      store)))
