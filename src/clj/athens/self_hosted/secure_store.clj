(ns athens.self-hosted.secure-store
  "Transactional account, graph-membership, invitation, and API-token domain boundary.

  This namespace owns every authorization-sensitive SQL transaction. Route
  handlers may call these domain operations, but never the datasource or the
  private HugSQL namespace directly."
  (:require
    [athens.self-hosted.secure-store.queries :as queries]
    [buddy.hashers                          :as hashers]
    [clojure.edn                            :as edn]
    [clojure.string                         :as str]
    [next.jdbc                              :as jdbc])
  (:import
    (java.security
      MessageDigest
      SecureRandom)
    (java.time
      Duration
      Instant)
    (java.util
      Base64
      Locale)
    (org.sqlite
      SQLiteException)))


(def ^:private password-hash-opts {:alg :argon2id})
(def ^:private api-token-prefix "athens_pat_")
(def ^:private invite-token-prefix "athens_inv_")


(defn- fail!
  [type message & [data]]
  (throw (ex-info message (assoc (or data {}) :secure-store/error type))))


(defn- sqlite-constraint?
  [ex]
  (some (fn [cause]
          (and (instance? SQLiteException cause)
               (str/starts-with?
                 (some-> ^SQLiteException cause .getResultCode .name)
                 "SQLITE_CONSTRAINT")))
        (take-while some? (iterate ex-cause ex))))


(defmacro ^:private with-constraint-translation
  "Translate only database-enforced domain conflicts. Programming and
  infrastructure exceptions retain their original type and stack."
  [& body]
  `(try
     ~@body
     (catch Exception ex#
       (if (sqlite-constraint? ex#)
         (throw (ex-info "The requested account, identity, or invitation conflicts with existing state."
                         {:secure-store/error :conflict}
                         ex#))
         (throw ex#)))))


(defn normalize-email
  [email]
  (let [normalized (some-> email str/trim (.toLowerCase Locale/ROOT))]
    (when-not (and (string? normalized)
                   (not (str/blank? normalized))
                   (str/includes? normalized "@"))
      (fail! :invalid-email "A valid email address is required."))
    normalized))


(defn- require-display-name
  [display-name]
  (let [display-name (some-> display-name str/trim)]
    (when (str/blank? display-name)
      (fail! :invalid-display-name "A display name is required."))
    display-name))


(defn- require-role
  [role]
  (let [role (if (keyword? role) role (some-> role keyword))]
    (when-not (#{:admin :member} role)
      (fail! :invalid-role "Role must be admin or member."))
    role))


(defn hash-password
  "Derive an Argon2id hash for a human-chosen password. Raw passwords are
  accepted only at this domain boundary and are never persisted."
  [raw-password]
  (when-not (<= 8 (count raw-password) 256)
    (fail! :invalid-password "A password needs 8 to 256 characters."))
  (hashers/derive raw-password password-hash-opts))


(defn valid-password?
  [raw-password stored-hash]
  (and (string? raw-password)
       (string? stored-hash)
       (:valid (hashers/verify raw-password stored-hash))))


(defn hash-token
  "Hash a high-entropy invitation or API token for indexed lookup. SHA-256 is
  appropriate here because tokens contain 256 random bits; unlike passwords,
  they have no small human-chosen input space that requires a slow KDF."
  [raw-token]
  (when (str/blank? raw-token)
    (fail! :invalid-token "An invitation or API token is required."))
  (->> (.getBytes ^String raw-token "UTF-8")
       (.digest (MessageDigest/getInstance "SHA-256"))
       (map #(format "%02x" (bit-and 0xff %)))
       (apply str)))


(defn- random-token
  [prefix]
  (let [bytes (byte-array 32)]
    (.nextBytes (SecureRandom.) bytes)
    (str prefix (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) bytes))))


(defn generate-api-token
  "Generate a recognizable 256-bit bearer token. The raw value is returned
  once at creation; only hash-token's result is stored."
  []
  (random-token api-token-prefix))


(defn generate-invite-token
  "Generate a 256-bit one-time invitation token. The raw value exists only in
  the create/delivery request; only hash-token's result is stored."
  []
  (random-token invite-token-prefix))


(defn api-token-display-prefix
  "Return a short non-secret prefix for token listings without revealing the
  bearer credential again."
  [raw-token]
  (subs raw-token 0 (min 20 (count raw-token))))


(defn- now
  []
  (str (Instant/now)))


(defn- uid
  []
  (str (random-uuid)))


(defn- ->account
  [row]
  (when row
    {:user/uid           (:user-uid row)
     :user/email         (:email row)
     :user/display-name  (:display-name row)
     :user/role          (keyword (:role row))
     :user/status        (keyword (:status row))
     :user/auth-method   (keyword (:auth-method row))
     :user/password-hash (:password-hash row)
     :user/oidc-issuer   (:oidc-issuer row)
     :user/oidc-subject  (:oidc-subject row)
     :user/created-at    (:created-at row)
     :user/updated-at    (:updated-at row)
     :user/revoked-at    (:revoked-at row)}))


(defn- ->invite
  [row]
  (when row
    {:invite/uid                    (:invite-uid row)
     :invite/reserved-user-uid      (:reserved-user-uid row)
     :invite/kind                   (keyword (:kind row))
     :invite/email                  (:email row)
     :invite/role                   (keyword (:role row))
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


(defn- affected?
  [result]
  (cond
    (number? result) (pos? result)
    (map? result)    (pos? (long (or (:next.jdbc/update-count result)
                                     (:update-count result)
                                     0)))
    (sequential? result) (some affected? result)
    :else false))


(defn- account-row-by-uid
  [db user-uid]
  (queries/account-by-uid db {:user_uid user-uid}))


(defn- require-active!
  [db user-uid]
  (or (queries/active-account-by-uid db {:user_uid user-uid})
      (fail! :not-active "An active account is required.")))


(defn- require-admin!
  [db user-uid]
  (let [account (require-active! db user-uid)]
    (when-not (= "admin" (:role account))
      (fail! :admin-required "Administrator access is required."))
    account))


(defn assert-admin!
  "The public gate for callers outside this namespace that need an admin
  check with no paired mutation to piggyback it on (e.g. read-only
  instance-status facts that don't live in SecureStore at all - see
  web/api_v1/admin.clj's instance-status-handler)."
  [store actor-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-admin! tx actor-uid))
  nil)


(defn any-accounts?
  [store]
  (pos? (long (:account-count (queries/account-count (:datasource store) {})))))


(defn healthy?
  [store]
  (try
    (number? (:account-count (queries/account-count (:datasource store) {})))
    (catch Exception _ false)))


(defn account-by-uid
  [store user-uid]
  (->account (queries/account-by-uid (:datasource store) {:user_uid user-uid})))


(defn account-by-email
  [store email]
  (->account (queries/account-by-email (:datasource store)
                                       {:email_normalized (normalize-email email)})))


(defn active-account-by-uid
  [store user-uid]
  (->account (queries/active-account-by-uid (:datasource store) {:user_uid user-uid})))


(defn active-account-by-oidc
  [store issuer subject]
  (->account (queries/active-account-by-oidc (:datasource store)
                                             {:oidc_issuer issuer
                                              :oidc_subject subject})))


(def first-graph
  "The uid of the graph that every installation has. Its ledger is the one in the
  configuration, and everyone with an account is in it."
  "first")


(defn- join-first-graph!
  [tx user-uid account-role timestamp]
  (queries/insert-graph-member! tx {:graph_uid first-graph
                                    :user_uid  user-uid
                                    :role      (if (= "admin" account-role) "owner" "member")
                                    :now       timestamp}))


(defn bootstrap-admin!
  [store {:keys [email display-name password]}]
  (with-constraint-translation
    (jdbc/with-transaction [tx (:datasource store)]
                           (when (pos? (long (:account-count (queries/account-count tx {}))))
                             (fail! :bootstrap-closed "Bootstrap is no longer available."))
                           (let [timestamp (now)
                                 user-uid  (uid)]
                             (queries/insert-account!
                               tx {:user_uid         user-uid
                                   :email            (str/trim email)
                                   :email_normalized (normalize-email email)
                                   :display_name     (require-display-name display-name)
                                   :role             "admin"
                                   :auth_method      "password"
                                   :password_hash    (hash-password password)
                                   :oidc_issuer      nil
                                   :oidc_subject     nil
                                   :now              timestamp})
                             (join-first-graph! tx user-uid "admin" timestamp)
                             (->account (account-row-by-uid tx user-uid))))))


(def ^:private absent-account-hash
  "Verified against when there is no such account, so that the time an answer
  takes does not tell which emails have one."
  (delay (hash-password (random-token ""))))


(defn authenticate-password
  [store email password]
  (let [account    (try
                     (account-by-email store email)
                     (catch clojure.lang.ExceptionInfo ex
                       (when-not (= :invalid-email (:secure-store/error (ex-data ex)))
                         (throw ex))))
        candidate? (and (= :active (:user/status account))
                        (= :password (:user/auth-method account)))
        ;; Hashing is slow on purpose; an endless password must not be slower.
        password   (when (<= (count password) 256) password)
        valid?     (valid-password? password (if candidate?
                                               (:user/password-hash account)
                                               @absent-account-hash))]
    (when (and candidate? valid?)
      account)))


(defn list-accounts
  [store actor-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-admin! tx actor-uid)
                         (mapv ->account (queries/list-accounts tx {}))))


(defn list-invites
  [store actor-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-admin! tx actor-uid)
                         (mapv ->invite (queries/list-invites tx {}))))


(defn- people-of
  [db graph-uid]
  (mapv (fn [row]
          {:user/uid          (:user-uid row)
           :user/display-name (:display-name row)})
        (queries/people-of-graph db {:graph_uid graph-uid})))


(defn- ->graph
  [db {:keys [graph-uid] :as row}]
  {:graph/uid        graph-uid
   :graph/name       (:name row)
   :graph/color      (keyword (:color row))
   :graph/role       (keyword (:role row))
   :graph/created-at (:created-at row)
   :graph/people     (people-of db graph-uid)})


(defn ledger-of
  "Where a graph is kept, as `{:ledger ledger}` with nil for the first graph. Nil for
  anyone who is not in it, and when there is no such graph: nobody can tell which."
  [store graph-uid user-uid]
  (some-> (queries/graph-of-member (:datasource store) {:graph_uid graph-uid :user_uid user-uid})
          (select-keys [:ledger])))


(defn member?
  "Whether this account is active and in the graph. Asked for every request and for
  every message of an open connection, and never remembered."
  [store graph-uid user-uid]
  (some? (ledger-of store graph-uid user-uid)))


(defn- require-graph!
  [db graph-uid user-uid]
  (or (queries/graph-of-member db {:graph_uid graph-uid :user_uid user-uid})
      (fail! :not-found "There is no such graph.")))


(defn list-directory
  "The people of a graph, for someone who is in it."
  [store graph-uid requesting-user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-graph! tx graph-uid requesting-user-uid)
                         (people-of tx graph-uid)))


(defn graphs-of
  "The graphs that this account is in, the oldest first."
  [store user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-active! tx user-uid)
                         (mapv #(->graph tx %) (queries/graphs-of-member tx {:user_uid user-uid}))))


(def graph-colors
  [:blue :purple :green :red :teal :brown])


(defn- require-graph-name
  [graph-name]
  (let [graph-name (some-> graph-name str/trim)]
    (when-not (<= 1 (count graph-name) 60)
      (fail! :invalid-graph-name "A graph needs a name of 1 to 60 characters."))
    graph-name))


(defn- require-graph-color
  [color]
  (or (some #{(keyword color)} graph-colors)
      (fail! :invalid-graph-color "A graph cannot have this color.")))


(def ^:private graph-uid-letters "abcdefghijkmnpqrstuvwxyz23456789")


(defn- new-graph-uid
  "Part of the address of a graph, so it says nothing about it and cannot be guessed."
  []
  (let [random (SecureRandom.)]
    (apply str (repeatedly 12 #(nth graph-uid-letters (.nextInt random (count graph-uid-letters)))))))


(defn create-graph!
  "Makes a graph that only this account is in, as its owner. Its ledger, named after the
  one of the first graph, is made when someone opens it. The name of the ledger is kept,
  as the one in the configuration can change."
  [store user-uid first-ledger {:keys [color] graph-name :name}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-active! tx user-uid)
                         (let [graph-uid (new-graph-uid)
                               timestamp (now)]
                           (queries/insert-graph! tx {:graph_uid graph-uid
                                                      :name      (require-graph-name graph-name)
                                                      :color     (name (require-graph-color color))
                                                      :ledger    (str first-ledger "-graph-" graph-uid)
                                                      :now       timestamp})
                           (queries/insert-graph-member! tx {:graph_uid graph-uid
                                                             :user_uid  user-uid
                                                             :role      "owner"
                                                             :now       timestamp})
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn update-graph!
  "Changes the name, the color, or both. Only an owner of the graph can."
  [store user-uid graph-uid {:keys [color] graph-name :name}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (let [graph (require-graph! tx graph-uid user-uid)]
                           (when-not (= "owner" (:role graph))
                             (fail! :owner-required "Only an owner of a graph can change it."))
                           (queries/update-graph!
                             tx {:graph_uid graph-uid
                                 :name      (if (some? graph-name) (require-graph-name graph-name) (:name graph))
                                 :color     (if (some? color) (name (require-graph-color color)) (:color graph))})
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn- last-active-admin?
  "Kept as defense-in-depth below, though the self-target guard in both
  callers now makes this practically unreachable: require-admin! already
  forces actor-uid to be an active admin, so a distinct actor/target
  pair touching a target where this returns true would mean at least 2
  active admins exist (the actor and the target) - contradicting the
  admin-count = 1 check below. In every currently reachable call,
  actor-uid = target-uid, which self-target already rejects first."
  [tx target]
  (and (= "admin" (:role target))
       (= "active" (:status target))
       (= 1 (long (:admin-count (queries/active-admin-count tx {}))))))


(defn- change-role!
  [tx actor-uid target role]
  (let [role (require-role role)]
    (require-admin! tx actor-uid)
    (when (= actor-uid (:user-uid target))
      (fail! :self-target "You cannot change your own role."))
    (when (and (= role :member) (last-active-admin? tx target))
      (fail! :last-admin "The last active administrator cannot be demoted."))
    (queries/update-account-role! tx {:user_uid (:user-uid target) :role (name role) :now (now)})))


(defn update-account!
  "Changes the name, the role, or both, of an active account: all that is asked for or
  nothing. Everyone can change their own name. The rest is for an admin."
  [store actor-uid target-uid {:keys [display-name role]}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-active! tx actor-uid)
                         (when-not (= actor-uid target-uid)
                           (require-admin! tx actor-uid))
                         (let [target (or (account-row-by-uid tx target-uid)
                                          (fail! :not-found "Account not found."))]
                           (when-not (= "active" (:status target))
                             (fail! :target-not-active "This account was taken away."))
                           (when (some? role)
                             (change-role! tx actor-uid target role))
                           (when (some? display-name)
                             (queries/update-account-profile! tx {:user_uid     target-uid
                                                                  :display_name (require-display-name display-name)
                                                                  :now          (now)}))
                           (->account (account-row-by-uid tx target-uid)))))


(defn revoke-account!
  "actor-uid == target-uid is rejected unconditionally, not just when
  they're the last admin (last-active-admin? below) - self-revoking is
  never a sensible admin action even with other admins still around,
  it's just an accidental self-lockout (tokens revoked, session dead on
  the next check) with no legitimate use this button is meant to serve."
  [store actor-uid target-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-admin! tx actor-uid)
                         (when (= actor-uid target-uid)
                           (fail! :self-target "You cannot revoke your own access."))
                         (let [target (or (account-row-by-uid tx target-uid)
                                          (fail! :not-found "Account not found."))]
                           (when (last-active-admin? tx target)
                             (fail! :last-admin "The last active administrator cannot be revoked."))
                           (when-not (affected? (queries/revoke-account-row!
                                                  tx {:user_uid target-uid :now (now)}))
                             (fail! :target-not-active "This account was taken away already."))
                           (queries/revoke-account-tokens! tx {:user_uid target-uid :now (now)})
                           (->account (account-row-by-uid tx target-uid)))))


(defn- new-invite-values
  [store actor-uid kind email role raw-token]
  (let [created-at (Instant/now)
        expires-at (.plusSeconds created-at (* 86400 (long (:invite-ttl-days store))))]
    {:invite_uid           (uid)
     :reserved_user_uid    (uid)
     :token_hash           (hash-token raw-token)
     :kind                 (name kind)
     :email                (some-> email str/trim)
     :email_normalized     (when email (normalize-email email))
     :role                 (name (require-role role))
     :inviter_user_uid     actor-uid
     :created_at           (str created-at)
     :expires_at           (str expires-at)
     :email_delivery_status (when (= :email kind) "pending")}))


(defn- insert-new-invite!
  [store tx actor-uid kind email role]
  (let [raw-token (generate-invite-token)
        values    (new-invite-values store actor-uid kind email role raw-token)]
    (queries/insert-invite! tx values)
    {:invite    (->invite (queries/invite-by-uid tx {:invite_uid (:invite_uid values)}))
     :raw-token raw-token}))


(defn create-link-invite!
  [store actor-uid role]
  (with-constraint-translation
    (jdbc/with-transaction [tx (:datasource store)]
                           (require-admin! tx actor-uid)
                           (insert-new-invite! store tx actor-uid :link nil role))))


(defn create-email-invite!
  [store actor-uid email role]
  (with-constraint-translation
    (jdbc/with-transaction [tx (:datasource store)]
                           (require-admin! tx actor-uid)
                           (let [normalized (normalize-email email)]
                             (when (queries/account-by-email tx {:email_normalized normalized})
                               (fail! :conflict "An account already owns this email address."))
                             ;; Keep the mailbox as the administrator entered it for display and
                             ;; delivery, while the separately persisted normalized value owns
                             ;; equality and uniqueness checks.
                             (insert-new-invite! store tx actor-uid :email email role)))))


(defn revoke-invite!
  [store actor-uid invite-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-admin! tx actor-uid)
                         (when-not (queries/invite-by-uid tx {:invite_uid invite-uid})
                           (fail! :not-found "Invitation not found."))
                         (when-not (affected? (queries/revoke-invite-row!
                                                tx {:invite_uid invite-uid :now (now)}))
                           (fail! :invite-unavailable "Invitation is not pending."))
                         (->invite (queries/invite-by-uid tx {:invite_uid invite-uid}))))


(defn resend-email-invite!
  [store actor-uid invite-uid]
  (with-constraint-translation
    (jdbc/with-transaction [tx (:datasource store)]
                           (require-admin! tx actor-uid)
                           (let [old (or (queries/invite-by-uid tx {:invite_uid invite-uid})
                                         (fail! :not-found "Invitation not found."))]
                             (when-not (= "email" (:kind old))
                               (fail! :wrong-invite-kind "Only email invitations can be resent."))
                             (when (:consumed-at old)
                               (fail! :invite-unavailable "A consumed invitation cannot be resent."))
                             (when-not (:revoked-at old)
                               (when-not (affected? (queries/revoke-invite-row!
                                                      tx {:invite_uid invite-uid :now (now)}))
                                 (fail! :invite-unavailable "Invitation is no longer pending.")))
                             (insert-new-invite! store tx actor-uid :email (:email old) (keyword (:role old)))))))


(defn- insert-claimed-account!
  [tx invite {:keys [email display-name auth-method password-hash oidc-issuer oidc-subject]} timestamp]
  (let [bound-email (:email invite)
        claim-email (if (= "email" (:kind invite)) bound-email email)]
    (when (and (= "email" (:kind invite))
               email
               (not= (normalize-email bound-email) (normalize-email email)))
      (fail! :invite-email-mismatch "The verified email does not match the invitation."))
    (queries/insert-account!
      tx {:user_uid         (:reserved-user-uid invite)
          :email            (str/trim claim-email)
          :email_normalized (normalize-email claim-email)
          :display_name     (require-display-name display-name)
          :role             (:role invite)
          :auth_method      auth-method
          :password_hash    password-hash
          :oidc_issuer      oidc-issuer
          :oidc_subject     oidc-subject
          :now              timestamp})
    (join-first-graph! tx (:reserved-user-uid invite) (:role invite) timestamp)
    (->account (account-row-by-uid tx (:reserved-user-uid invite)))))


(defn consume-password-invite!
  [store raw-token {:keys [email display-name password]}]
  (with-constraint-translation
    (jdbc/with-transaction [tx (:datasource store)]
                           (let [timestamp (now)
                                 invite    (queries/claim-invite!
                                             tx {:token_hash (hash-token raw-token) :now timestamp})]
                             (when-not invite
                               (fail! :invite-unavailable "Invitation is invalid, expired, or already used."))
                             (insert-claimed-account!
                               tx invite {:email email
                                          :display-name display-name
                                          :auth-method "password"
                                          :password-hash (hash-password password)
                                          :oidc-issuer nil
                                          :oidc-subject nil}
                               timestamp)))))


(defn- require-oidc-identity!
  [{:keys [issuer subject]}]
  (when (or (str/blank? issuer) (str/blank? subject))
    (fail! :invalid-oidc-identity "A verified OIDC issuer and subject are required.")))


(defn connect-oidc!
  "From now on this account signs in with this identity and no longer with its password.
  Everything else about it stays. An identity belongs to one account at most."
  [store user-uid {:keys [issuer subject] :as identity}]
  (require-oidc-identity! identity)
  (with-constraint-translation
    (when-not (affected? (queries/connect-account-to-oidc!
                           (:datasource store)
                           {:user_uid     user-uid
                            :oidc_issuer  issuer
                            :oidc_subject subject
                            :now          (now)}))
      (fail! :conflict "Only an active account with a password can be connected."))))


(defn consume-oidc-invite!
  [store raw-token {:keys [email display-name issuer subject] :as identity}]
  (require-oidc-identity! identity)
  (with-constraint-translation
    (jdbc/with-transaction [tx (:datasource store)]
                           (let [timestamp (now)
                                 invite    (queries/claim-invite!
                                             tx {:token_hash (hash-token raw-token) :now timestamp})]
                             (when-not invite
                               (fail! :invite-unavailable "Invitation is invalid, expired, or already used."))
                             (insert-claimed-account!
                               tx invite {:email email
                                          :display-name display-name
                                          :auth-method "oidc"
                                          :password-hash nil
                                          :oidc-issuer issuer
                                          :oidc-subject subject}
                               timestamp)))))


(defn mark-email-invite-sent!
  [store invite-uid attempts]
  (when-not (affected? (queries/mark-invite-sent!
                         (:datasource store)
                         {:invite_uid invite-uid :attempts attempts :now (now)}))
    (fail! :invite-unavailable "Invitation delivery is no longer pending.")))


(defn fail-email-invite!
  [store invite-uid attempts error-code]
  (when-not (affected? (queries/mark-invite-failed-and-revoke!
                         (:datasource store)
                         {:invite_uid invite-uid
                          :attempts attempts
                          :error_code (name error-code)
                          :now (now)}))
    (fail! :invite-unavailable "Invitation delivery is no longer pending.")))


(defn create-api-token!
  "Makes a token for this account. `access` is `:read`, or `:write`, which includes it."
  [store user-uid {:keys [display-name access]}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-active! tx user-uid)
                         (let [raw-token (generate-api-token)
                               token-uid (uid)
                               prefix    (api-token-display-prefix raw-token)
                               display-name (some-> display-name str/trim not-empty)
                               created-at (now)]
                           (queries/insert-api-token!
                             tx {:token_uid token-uid
                                 :token_hash (hash-token raw-token)
                                 :user_uid user-uid
                                 :display_prefix prefix
                                 :display_name display-name
                                 :access (name access)
                                 :now created-at})
                           {:token/uid token-uid
                            :token/prefix prefix
                            :token/display-name display-name
                            :token/access access
                            :token/status :active
                            :token/created-at created-at
                            :token/revoked-at nil
                            :token/value raw-token})))


(defn active-api-token-account
  "The account of a token, with what the token may do as `:token/access`, or nil."
  [store raw-token]
  (when (and (string? raw-token) (not (str/blank? raw-token)))
    (when-some [row (queries/active-api-token-account
                      (:datasource store) {:token_hash (hash-token raw-token)})]
      (assoc (->account row) :token/access (keyword (:access row))))))


(defn own-api-tokens
  [store user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-active! tx user-uid)
                         (mapv (fn [row]
                                 {:token/uid (:token-uid row)
                                  :token/prefix (:display-prefix row)
                                  :token/display-name (:display-name row)
                                  :token/access (keyword (:access row))
                                  :token/status (if (:revoked-at row) :revoked :active)
                                  :token/created-at (:created-at row)
                                  :token/revoked-at (:revoked-at row)})
                               (queries/own-api-tokens tx {:user_uid user-uid}))))


(defn revoke-api-token!
  [store user-uid token-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-active! tx user-uid)
                         (when-not (affected? (queries/revoke-own-api-token!
                                                tx {:user_uid user-uid
                                                    :token_uid token-uid
                                                    :now (now)}))
                           (fail! :not-found "Token not found."))
                         true))


(def ^:private instance-feature-keys [:queries :reactions :notifications :properties :cover-photo :comments])


(defn- ->instance-features
  [row]
  (into {} (map (fn [k] [k (= 1 (get row k))])) instance-feature-keys))


(defn instance-features
  "Every logged-in user needs this to render UI correctly (Queries etc.
  gate rendering for everyone, not just admins), so there's
  deliberately no admin check here - only update-instance-features!
  requires one."
  [store]
  (->instance-features (queries/instance-features (:datasource store) {})))


(defn update-instance-features!
  "Merges partial-flags onto the current row rather than overwriting every
  column with only what was sent, so a single-flag toggle from the UI
  doesn't clobber the others. Result-set rows come back kebab-cased
  by the HugSQL adapter (:cover-photo), but input params bind literally
  against the SQL's :cover_photo placeholder - the two sides don't share
  a key casing, so this is spelled out explicitly rather than derived."
  [store actor-uid partial-flags]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-admin! tx actor-uid)
                         (let [current (->instance-features (queries/instance-features tx {}))
                               merged  (merge current (select-keys partial-flags instance-feature-keys))]
                           (queries/update-instance-features!
                             tx {:queries       (if (:queries merged) 1 0)
                                 :reactions     (if (:reactions merged) 1 0)
                                 :notifications (if (:notifications merged) 1 0)
                                 :properties    (if (:properties merged) 1 0)
                                 :cover_photo   (if (:cover-photo merged) 1 0)
                                 :comments      (if (:comments merged) 1 0)})
                           merged)))


(def session-lifetime (Duration/ofDays 30))


(defn read-session
  [store raw-token]
  (when-not (str/blank? raw-token)
    (some-> (queries/session-by-token-hash (:datasource store)
                                           {:token_hash (hash-token raw-token) :now (now)})
            :data
            edn/read-string)))


(defn create-session!
  "Returns the raw token, which is not stored."
  [store data]
  (let [raw-token (random-token "")]
    (jdbc/with-transaction [tx (:datasource store)]
                           (queries/delete-expired-sessions! tx {:now (now)})
                           (queries/insert-session! tx {:token_hash (hash-token raw-token)
                                                        :data       (pr-str data)
                                                        :expires_at (str (.plus (Instant/now) session-lifetime))}))
    raw-token))


(defn update-session!
  "Returns false when the session no longer exists."
  [store raw-token data]
  (affected? (queries/update-session! (:datasource store)
                                      {:token_hash (hash-token raw-token)
                                       :data       (pr-str data)
                                       :now        (now)})))


(defn delete-session!
  [store raw-token]
  (when-not (str/blank? raw-token)
    (queries/delete-session! (:datasource store) {:token_hash (hash-token raw-token)})))
