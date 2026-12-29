(ns athens.self-hosted.secure-store
  "Graphs and their members, invitations, instance features and sessions. Accounts are
  `athens.features.accounts.core`, and API tokens `athens.features.api-tokens.core`.

  Route handlers call these functions, never the datasource or the private HugSQL
  namespace."
  (:require
    [athens.features.accounts.core           :as accounts]
    [athens.features.api-tokens.core         :as api-tokens]
    [athens.lib.secrets.core                 :as secrets]
    [athens.lib.sqlite.core                  :as sqlite]
    [athens.self-hosted.secure-store.queries :as queries]
    [clojure.edn                            :as edn]
    [clojure.string                         :as str]
    [next.jdbc                              :as jdbc])
  (:import
    (java.security
      SecureRandom)
    (java.time
      Duration
      Instant)))


(def ^:private invite-token-prefix "athens_inv_")


(defn- fail!
  [type message & [data]]
  (throw (ex-info message (assoc (or data {}) :secure-store/error type))))


(defn- now
  []
  (str (Instant/now)))


(defn- uid
  []
  (str (random-uuid)))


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


(defn healthy?
  [store]
  (try
    (accounts/any? store)
    true
    (catch Exception _ false)))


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
                             (join-first-graph! tx (:user/uid account) "admin" (:user/created-at account))
                             account))))


(defn list-invites
  [store actor-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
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
                         (accounts/require-active! tx user-uid)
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
                         (accounts/require-active! tx user-uid)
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


(defn revoke-account!
  "Takes an account away and stops its tokens. See `accounts/remove!` for who can."
  [store actor-uid target-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (let [account (accounts/remove! tx actor-uid target-uid)]
                           (api-tokens/revoke-all! tx target-uid)
                           account)))


(defn- new-invite-values
  [store actor-uid kind email role raw-token]
  (let [created-at (Instant/now)
        expires-at (.plusSeconds created-at (* 86400 (long (:invite-ttl-days store))))]
    {:invite_uid           (uid)
     :reserved_user_uid    (uid)
     :token_hash           (secrets/hash-token raw-token)
     :kind                 (name kind)
     :email                (some-> email str/trim)
     :email_normalized     (when email (accounts/normalize-email email))
     :role                 (name (accounts/require-role role))
     :inviter_user_uid     actor-uid
     :created_at           (str created-at)
     :expires_at           (str expires-at)
     :email_delivery_status (when (= :email kind) "pending")}))


(defn- insert-new-invite!
  [store tx actor-uid kind email role]
  (let [raw-token (secrets/new-token invite-token-prefix)
        values    (new-invite-values store actor-uid kind email role raw-token)]
    (queries/insert-invite! tx values)
    {:invite    (->invite (queries/invite-by-uid tx {:invite_uid (:invite_uid values)}))
     :raw-token raw-token}))


(defn create-link-invite!
  [store actor-uid role]
  (sqlite/refusing-conflicts
    (jdbc/with-transaction [tx (:datasource store)]
                           (accounts/require-admin! tx actor-uid)
                           (insert-new-invite! store tx actor-uid :link nil role))))


(defn create-email-invite!
  [store actor-uid email role]
  (sqlite/refusing-conflicts
    (jdbc/with-transaction [tx (:datasource store)]
                           (accounts/require-admin! tx actor-uid)
                           (when (accounts/address-taken? tx email)
                             (fail! :conflict "An account already owns this email address."))
                           ;; Keep the mailbox as the administrator entered it for display and
                           ;; delivery, while the separately persisted normalized value owns
                           ;; equality and uniqueness checks.
                           (insert-new-invite! store tx actor-uid :email email role))))


(defn revoke-invite!
  [store actor-uid invite-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (when-not (queries/invite-by-uid tx {:invite_uid invite-uid})
                           (fail! :not-found "Invitation not found."))
                         (when-not (sqlite/changed? (queries/revoke-invite-row!
                                                      tx {:invite_uid invite-uid :now (now)}))
                           (fail! :invite-unavailable "Invitation is not pending."))
                         (->invite (queries/invite-by-uid tx {:invite_uid invite-uid}))))


(defn resend-email-invite!
  [store actor-uid invite-uid]
  (sqlite/refusing-conflicts
    (jdbc/with-transaction [tx (:datasource store)]
                           (accounts/require-admin! tx actor-uid)
                           (let [old (or (queries/invite-by-uid tx {:invite_uid invite-uid})
                                         (fail! :not-found "Invitation not found."))]
                             (when-not (= "email" (:kind old))
                               (fail! :wrong-invite-kind "Only email invitations can be resent."))
                             (when (:consumed-at old)
                               (fail! :invite-unavailable "A consumed invitation cannot be resent."))
                             (when-not (:revoked-at old)
                               (when-not (sqlite/changed? (queries/revoke-invite-row!
                                                            tx {:invite_uid invite-uid :now (now)}))
                                 (fail! :invite-unavailable "Invitation is no longer pending.")))
                             (insert-new-invite! store tx actor-uid :email (:email old) (keyword (:role old)))))))


(defn- insert-claimed-account!
  [tx invite {:keys [email] :as claim}]
  (let [email-invite? (= "email" (:kind invite))]
    (when (and email-invite?
               email
               (not= (accounts/normalize-email (:email invite)) (accounts/normalize-email email)))
      (fail! :invite-email-mismatch "The verified email does not match the invitation."))
    (let [account (accounts/add! tx (assoc claim
                                           :uid (:reserved-user-uid invite)
                                           :email (if email-invite? (:email invite) email)
                                           :role (:role invite)))]
      (join-first-graph! tx (:user/uid account) (:role invite) (:user/created-at account))
      account)))


(defn consume-password-invite!
  [store raw-token {:keys [email display-name password]}]
  (sqlite/refusing-conflicts
    (jdbc/with-transaction [tx (:datasource store)]
                           (let [timestamp (now)
                                 invite    (queries/claim-invite!
                                             tx {:token_hash (secrets/hash-token raw-token) :now timestamp})]
                             (when-not invite
                               (fail! :invite-unavailable "Invitation is invalid, expired, or already used."))
                             (insert-claimed-account!
                               tx invite {:email        email
                                          :display-name display-name
                                          :password     password})))))


(defn consume-oidc-invite!
  [store raw-token {:keys [email display-name issuer subject] :as identity}]
  (accounts/require-identity! identity)
  (sqlite/refusing-conflicts
    (jdbc/with-transaction [tx (:datasource store)]
                           (let [timestamp (now)
                                 invite    (queries/claim-invite!
                                             tx {:token_hash (secrets/hash-token raw-token) :now timestamp})]
                             (when-not invite
                               (fail! :invite-unavailable "Invitation is invalid, expired, or already used."))
                             (insert-claimed-account!
                               tx invite {:email        email
                                          :display-name display-name
                                          :issuer       issuer
                                          :subject      subject})))))


(defn mark-email-invite-sent!
  [store invite-uid attempts]
  (when-not (sqlite/changed? (queries/mark-invite-sent!
                               (:datasource store)
                               {:invite_uid invite-uid :attempts attempts :now (now)}))
    (fail! :invite-unavailable "Invitation delivery is no longer pending.")))


(defn fail-email-invite!
  [store invite-uid attempts error-code]
  (when-not (sqlite/changed? (queries/mark-invite-failed-and-revoke!
                               (:datasource store)
                               {:invite_uid invite-uid
                                :attempts attempts
                                :error_code (name error-code)
                                :now (now)}))
    (fail! :invite-unavailable "Invitation delivery is no longer pending.")))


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
                         (accounts/require-admin! tx actor-uid)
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
                                           {:token_hash (secrets/hash-token raw-token) :now (now)})
            :data
            edn/read-string)))


(defn create-session!
  "Returns the raw token, which is not stored."
  [store data]
  (let [raw-token (secrets/new-token "")]
    (jdbc/with-transaction [tx (:datasource store)]
                           (queries/delete-expired-sessions! tx {:now (now)})
                           (queries/insert-session! tx {:token_hash (secrets/hash-token raw-token)
                                                        :data       (pr-str data)
                                                        :expires_at (str (.plus (Instant/now) session-lifetime))}))
    raw-token))


(defn update-session!
  "Returns false when the session no longer exists."
  [store raw-token data]
  (sqlite/changed? (queries/update-session! (:datasource store)
                                            {:token_hash (secrets/hash-token raw-token)
                                             :data       (pr-str data)
                                             :now        (now)})))


(defn delete-session!
  [store raw-token]
  (when-not (str/blank? raw-token)
    (queries/delete-session! (:datasource store) {:token_hash (secrets/hash-token raw-token)})))
