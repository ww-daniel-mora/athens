(ns athens.features.membership.core
  "Changes who is here: the first account, invites, signing up, and taking an account or a
  graph away.

  A function takes the store first. The store has `:invite-ttl-days`, the days for which a
  new invite works. Each change happens completely or not at all. An email is sent after
  its invite is saved, as `invite!` says.

  An invite is a map with these keys:

  - `:invite/uid`
  - `:invite/reserved-user-uid`, the uid of the account that it makes
  - `:invite/kind`, `:link` or `:email`
  - `:invite/email`, or nil for a link
  - `:invite/role`, `:admin` or `:member`
  - `:invite/graph-uid`, the graph that the account is put in, and `:invite/graph-name`,
    the name that it has now
  - `:invite/inviter-user-uid`
  - `:invite/created-at`, `:invite/expires-at`, `:invite/consumed-at` and
    `:invite/revoked-at`, instants in UTC as ISO 8601 text. The last two are nil for an
    invite that is not used and not revoked.
  - `:invite/email-delivery-status`, `:pending`, `:sent`, `:failed`, or nil for a link
  - `:invite/email-delivery-attempts`
  - `:invite/email-delivered-at`, `:invite/email-failed-at` and
    `:invite/email-last-error-code`

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [athens.features.accounts.core           :as accounts]
    [athens.features.api-tokens.core         :as api-tokens]
    [athens.features.graph-access.core       :as graph-access]
    [athens.features.membership.impl.queries :as queries]
    [athens.lib.secrets.core                 :as secrets]
    [athens.lib.sqlite.core                  :as sqlite]
    [clojure.string                          :as str]
    [next.jdbc                               :as jdbc])
  (:import
    (java.time
      Instant)))


(def ^:private token-start "athens_inv_")


(defn- fail!
  [kind message]
  (throw (ex-info message {:refused kind})))


(defn- now
  []
  (str (Instant/now)))


(defn- ->invite
  [row]
  (when row
    {:invite/uid                    (:invite-uid row)
     :invite/reserved-user-uid      (:reserved-user-uid row)
     :invite/kind                   (keyword (:kind row))
     :invite/email                  (:email row)
     :invite/role                   (keyword (:role row))
     :invite/graph-uid              (:graph-uid row)
     :invite/graph-name             (:graph-name row)
     :invite/inviter-user-uid       (:inviter-user-uid row)
     :invite/created-at             (:created-at row)
     :invite/expires-at             (:expires-at row)
     :invite/consumed-at            (:consumed-at row)
     :invite/revoked-at             (:revoked-at row)
     :invite/email-delivery-status  (some-> (:email-delivery-status row) keyword)
     :invite/email-delivery-attempts (:email-delivery-attempts row)
     :invite/email-delivered-at     (:email-delivered-at row)
     :invite/email-failed-at        (:email-failed-at row)
     :invite/email-last-error-code  (:email-last-error-code row)}))


(defn first-admin!
  "Makes the first account, an admin, from `:email`, `:display-name` and `:password`, and
  returns it. It is in the first graph, as its owner.

  Refuses with `:bootstrap-closed` once there was any account, also one that was taken
  away. Refuses a bad address before all else that `accounts/add!` refuses."
  [store {:keys [email display-name password]}]
  (sqlite/refusing-conflicts
    (jdbc/with-transaction [tx (:datasource store)]
                           (when (accounts/any? tx)
                             (fail! :bootstrap-closed "Bootstrap is no longer available."))
                           ;; A bad address is refused before a bad password.
                           (accounts/normalize-email (str/trim email))
                           (let [account (accounts/add! tx {:email        email
                                                            :display-name display-name
                                                            :role         :admin
                                                            :password     password})]
                             (graph-access/join! tx graph-access/first-graph account)
                             account))))


(defn- insert-invite!
  "Saves a new invite and returns it with its token. An invite lets someone into a graph,
  so each one is made by an owner of its graph."
  [store tx actor-uid {:keys [kind email role graph]}]
  (graph-access/require-owner! tx graph actor-uid)
  (let [raw-token  (secrets/new-token token-start)
        created-at (Instant/now)
        expires-at (.plusSeconds created-at (* 86400 (long (:invite-ttl-days store))))
        invite-uid (str (random-uuid))]
    (queries/insert-invite!
      tx {:invite_uid            invite-uid
          :reserved_user_uid     (str (random-uuid))
          :token_hash            (secrets/hash-token raw-token)
          :kind                  (name kind)
          ;; The address stays as the admin wrote it, for showing and sending. The
          ;; normalized one is what is compared.
          :email                 (some-> email str/trim)
          :email_normalized      (when email (accounts/normalize-email email))
          :role                  (name (accounts/require-role role))
          :graph_uid             graph
          :inviter_user_uid      actor-uid
          :created_at            (str created-at)
          :expires_at            (str expires-at)
          :email_delivery_status (when (= :email kind) "pending")})
    (assoc (->invite (queries/invite-by-uid tx {:invite_uid invite-uid}))
           :invite/token raw-token)))


(defn- require-pending!
  "Refuses when the mark of a delivery changed no invite."
  [result]
  (when-not (sqlite/changed? result)
    (fail! :invite-unavailable "Invitation delivery is no longer pending.")))


(defn- deliver!
  "Sends a saved invite by email, and saves how that went. Is not part of a transaction."
  [store send! {:invite/keys [token] :as made}]
  (let [invite (dissoc made :invite/token)
        {:keys [sent? attempts error-code]} (send! invite token)
        mark   {:invite_uid (:invite/uid invite) :attempts attempts :now (now)}]
    (if sent?
      (do (require-pending! (queries/mark-invite-sent! (:datasource store) mark))
          (assoc invite
                 :invite/email-delivery-status :sent
                 :invite/email-delivery-attempts attempts))
      (do (require-pending! (queries/mark-invite-failed-and-revoke!
                              (:datasource store) (assoc mark :error_code (name error-code))))
          (fail! :delivery-failed "Invitation email delivery failed; the invitation was revoked.")))))


(defn invite!
  "Makes an invite. `:kind` is `:link` or `:email`, and another one throws an
  IllegalArgumentException. `:role` is `:admin` or `:member`, as a keyword or as text.
  `:graph` is the uid of the graph that the new account is put in, as
  `graph-access/join!` does. It is in no other graph. There is no graph that is meant when
  `:graph` is missing: that is refused as a graph that there is not.

  A link returns the invite with its token at `:invite/token`. No other answer holds it.
  It begins with `athens_inv_`. Only its hash is saved. `:email` and `send!` are not used.

  An email invite needs `:email` and `send!`. `send!` gets the invite and its token after
  the invite is saved, outside any transaction. It returns `{:sent? true :attempts n}` or
  `{:sent? false :attempts n :error-code kind}`. The answer is the invite, marked as sent,
  without its token. When it was not sent, the invite is revoked and marked as failed, and
  the refusal is `:delivery-failed`. An exception of `send!` goes through, and the invite
  stays pending.

  Only an admin who owns the graph can. Refuses with:

  - `:not-active` or `:admin-required`, as `accounts/require-admin!` does
  - `:not-found` or `:owner-required`, as `graph-access/require-owner!` does
  - `:invalid-email`, or `:conflict` for an address that an account has
  - `:invalid-role`
  - `:invite-unavailable` when the invite was used or revoked while it was sent"
  ([store actor-uid invite]
   (invite! store actor-uid invite nil))
  ([store actor-uid {:keys [kind email] :as invite} send!]
   (let [made (sqlite/refusing-conflicts
                (jdbc/with-transaction [tx (:datasource store)]
                                       (accounts/require-admin! tx actor-uid)
                                       (case kind
                                         :link  (insert-invite! store tx actor-uid (dissoc invite :email))
                                         :email (do (when (accounts/address-taken? tx email)
                                                      (fail! :conflict "An account already owns this email address."))
                                                    (insert-invite! store tx actor-uid invite)))))]
     (if (= :email kind)
       (deliver! store send! made)
       made))))


(defn- revoke-row!
  [tx invite-uid]
  (queries/revoke-invite-row! tx {:invite_uid invite-uid :now (now)}))


(defn- require-invite
  [tx invite-uid]
  (or (queries/invite-by-uid tx {:invite_uid invite-uid})
      (fail! :not-found "Invitation not found.")))


(defn resend!
  "Replaces an invite by email with a new one for the same address, role and graph, and sends
  that with `send!`, as `invite!` does. The old one is revoked. One that is expired or
  revoked can be sent again. The new one stays made by `actor-uid`.

  Only an admin who owns the graph can. Refuses with `:not-active` or `:admin-required`,
  with `:not-found`, with `:wrong-invite-kind` for a link, and with `:invite-unavailable`
  for a used one. Refuses as `invite!` does for the graph, and when the new one is not sent."
  [store actor-uid invite-uid send!]
  (->> (sqlite/refusing-conflicts
         (jdbc/with-transaction [tx (:datasource store)]
                                (accounts/require-admin! tx actor-uid)
                                (let [old (require-invite tx invite-uid)]
                                  (when-not (= "email" (:kind old))
                                    (fail! :wrong-invite-kind "Only email invitations can be resent."))
                                  (when (:consumed-at old)
                                    (fail! :invite-unavailable "A consumed invitation cannot be resent."))
                                  (when-not (:revoked-at old)
                                    (when-not (sqlite/changed? (revoke-row! tx invite-uid))
                                      (fail! :invite-unavailable "Invitation is no longer pending.")))
                                  (insert-invite! store tx actor-uid {:kind  :email
                                                                      :email (:email old)
                                                                      :role  (keyword (:role old))
                                                                      :graph (:graph-uid old)}))))
       (deliver! store send!)))


(defn revoke-invite!
  "Stops an invite that nobody has used, and returns it.

  Only an admin can. Refuses with `:not-active` or `:admin-required`, with `:not-found`,
  and with `:invite-unavailable` for an invite that is used or revoked."
  [store actor-uid invite-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (require-invite tx invite-uid)
                         (when-not (sqlite/changed? (revoke-row! tx invite-uid))
                           (fail! :invite-unavailable "Invitation is not pending."))
                         (->invite (require-invite tx invite-uid))))


(defn invites
  "Returns every invite, the newest first, also the used and the revoked ones, without
  its token. Only an admin may ask, and others are refused with `:not-active` or
  `:admin-required`."
  [store actor-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (mapv ->invite (queries/list-invites tx {}))))


(defn accept!
  "Makes the account for the invite with this token, puts it in the graph of the invite, and
  returns it. `claim` has `:email`, `:display-name` and `:password`. For single sign-on it
  has `:issuer`, `:subject` and `:email-verified?` in place of `:password`, and counts as
  single sign-on when it has the key `:issuer`.

  The account gets the role of the invite. An invite works once, and not after it
  expires. An invite by email works only for that address. Case and spaces at the ends do
  not count. A claim with no `:email` gets the invited address.

  An invite does not depend on who made it. It still works when its maker is taken away
  or becomes a member.

  Refuses, in this order, with:

  - `:unverified-oidc-email` when single sign-on did not verify the address
  - `:invalid-oidc-identity` for a blank issuer or subject
  - `:invite-unavailable` for a token that is unknown, used, revoked or expired
  - `:invalid-email` or `:invite-email-mismatch` for an invite by email
  - what `accounts/add!` refuses. A refused claim leaves the invite as it was."
  [store raw-token {:keys [email email-verified?] :as claim}]
  (let [sso? (contains? claim :issuer)]
    (when sso?
      (when-not email-verified?
        (fail! :unverified-oidc-email "OIDC provider did not verify the invitation email"))
      (accounts/require-identity! claim))
    (sqlite/refusing-conflicts
      (jdbc/with-transaction [tx (:datasource store)]
                             (let [invite        (or (queries/claim-invite!
                                                       tx {:token_hash (secrets/hash-token raw-token) :now (now)})
                                                     (fail! :invite-unavailable
                                                            "Invitation is invalid, expired, or already used."))
                                   email-invite? (= "email" (:kind invite))]
                               (when (and email-invite?
                                          email
                                          (not= (accounts/normalize-email (:email invite))
                                                (accounts/normalize-email email)))
                                 (fail! :invite-email-mismatch "The verified email does not match the invitation."))
                               (let [account (accounts/add!
                                               tx (assoc (select-keys claim (if sso?
                                                                              [:display-name :issuer :subject]
                                                                              [:display-name :password]))
                                                         :uid (:reserved-user-uid invite)
                                                         :email (if email-invite? (:email invite) email)
                                                         :role (:role invite)))]
                                 (graph-access/join! tx (:graph-uid invite) account)
                                 account))))))


(defn sign-up!
  "Makes an account for someone that single sign-on let in, without an invite, and returns
  it. It is a member. With `first-graph?` it is in the first graph, where it can read and
  write. Otherwise nobody added it to a graph. `claim` has `:issuer`, `:subject`, `:email`,
  `:email-verified?` and `:display-name`.

  The caller decides whether people may sign up at all.

  Refuses, in this order, with:

  - `:unverified-oidc-email` when single sign-on did not verify the address
  - `:no-first-account` while there was never any account, as the first one is an admin
  - what `accounts/add!` refuses, such as `:conflict` for the address or the identity of an
    account that was taken away"
  [store {:keys [email-verified?] :as claim} first-graph?]
  (when-not email-verified?
    (fail! :unverified-oidc-email "OIDC provider did not verify the email address"))
  (sqlite/refusing-conflicts
    (jdbc/with-transaction [tx (:datasource store)]
                           (when-not (accounts/any? tx)
                             (fail! :no-first-account "The first account is made with the setup token."))
                           (let [account (accounts/add! tx (assoc (select-keys claim [:display-name :email :issuer :subject])
                                                                  :role :member))]
                             (when first-graph?
                               (graph-access/join! tx graph-access/first-graph account))
                             account))))


(defn remove!
  "Takes an account away, stops all its tokens at once, and returns it. See
  `accounts/remove!` for who can, and for what is refused. Only an admin can, never for
  their own account, and never for the last admin."
  [store actor-uid target-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (let [account (accounts/remove! tx actor-uid target-uid)]
                           (api-tokens/revoke-all! tx target-uid)
                           account)))


(defn delete-graph!
  "Deletes a graph and revokes every invite to it that nobody has used. See
  `graph-access/delete!` for who can, and for what is refused. Returns nil."
  [store actor-uid graph-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (graph-access/delete! tx graph-uid actor-uid)
                         (queries/revoke-invites-to-graph! tx {:graph_uid graph-uid :now (now)})
                         nil))
