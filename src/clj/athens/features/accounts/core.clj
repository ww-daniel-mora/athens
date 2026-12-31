(ns athens.features.accounts.core
  "The accounts of the people who can sign in.

  A function that reads or changes accounts takes the store first. One that says it needs a transaction takes an open
  next.jdbc transaction of the store, so that it is part of a larger change. `require-admin!`
  and `any?` take either, and so does `require-active!`.

  An account is a map with these keys:

  - `:user/uid`
  - `:user/email`, as it was given
  - `:user/display-name`
  - `:user/role`, `:admin` or `:member`
  - `:user/admin-by-group?`, whether a group of the provider of single sign-on makes them an
    admin, as `athens.features.provider-groups.core/configure!` says. They are one for as
    long as they are in it, whatever else they were made here.
  - `:user/status`, `:active`, or `:revoked` when it was taken away
  - `:user/auth-method`, `:password` or `:oidc` for single sign-on
  - `:user/created-at`, `:user/updated-at` and `:user/revoked-at`, instants in UTC as
    ISO 8601 text. The last one is nil for an active account.

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:refer-clojure :exclude [any?])
  (:require
    [athens.features.accounts.impl.queries :as queries]
    [athens.lib.secrets.core               :as secrets]
    [athens.lib.sqlite.core                :as sqlite]
    [clojure.string                        :as str]
    [next.jdbc                             :as jdbc])
  (:import
    (java.time
      Instant)
    (java.util
      Locale)))


(defn- fail!
  [kind message]
  (throw (ex-info message {:refused kind})))


(defn- address?
  [email]
  (and (string? email) (str/includes? email "@")))


(defn normalize-email
  "Returns the form in which two email addresses are compared: without spaces at the ends
  and in lower case. Refuses with `:invalid-email` nil and a text without `@`."
  [email]
  (when-not (address? email)
    (fail! :invalid-email "A valid email address is required."))
  (-> ^String email str/trim (.toLowerCase Locale/ROOT)))


(defn require-role
  "Returns the role `:admin` or `:member`, which `role` names as a keyword or as text.
  Refuses every other value with `:invalid-role`."
  [role]
  (let [role (if (keyword? role) role (some-> role keyword))]
    (when-not (#{:admin :member} role)
      (fail! :invalid-role "Role must be admin or member."))
    role))


(defn require-identity!
  "Refuses with `:invalid-oidc-identity` an identity whose `:issuer` or `:subject` is
  blank."
  [{:keys [issuer subject]}]
  (when (or (str/blank? issuer) (str/blank? subject))
    (fail! :invalid-oidc-identity "A verified OIDC issuer and subject are required.")))


(defn- require-display-name
  [display-name]
  (let [display-name (some-> display-name str/trim)]
    (when (str/blank? display-name)
      (fail! :invalid-display-name "A display name is required."))
    display-name))


(defn- now
  []
  (str (Instant/now)))


(defn- by-group?
  [row]
  (= 1 (:admin-by-group row)))


(defn- ->account
  "The columns of a row that may leave this library: no password hash and no identity."
  [row]
  (when row
    {:user/uid          (:user-uid row)
     :user/email        (:email row)
     :user/display-name (:display-name row)
     :user/role         (if (by-group? row) :admin (keyword (:role row)))
     :user/admin-by-group? (by-group? row)
     :user/status       (keyword (:status row))
     :user/auth-method  (keyword (:auth-method row))
     :user/created-at   (:created-at row)
     :user/updated-at   (:updated-at row)
     :user/revoked-at   (:revoked-at row)}))


(defn- row-by-uid
  [source user-uid]
  (queries/account-by-uid (sqlite/connectable source) {:user_uid user-uid}))


(defn active
  "Returns the account with this uid, as it is now. Returns nil when there is none or it
  was taken away."
  [store user-uid]
  (->account (queries/active-account-by-uid (sqlite/connectable store) {:user_uid user-uid})))


(defn of-identity
  "Returns the account that signs in with this identity of single sign-on. Returns nil
  when there is none or it was taken away."
  [store issuer subject]
  (->account (queries/active-account-by-oidc (sqlite/connectable store)
                                             {:oidc_issuer  issuer
                                              :oidc_subject subject})))


(def ^:private absent-account-hash
  "Verified against when there is no such account, so that the time an answer
  takes does not tell which emails have one."
  (delay (secrets/hash-password (secrets/new-token ""))))


(defn of-password
  "Returns the account for this email address and password, or nil. Also nil for an
  account that was taken away or that signs in with single sign-on. Case and spaces at the
  ends of the address do not count. The time it takes does not tell whether the address has
  an account."
  [store email password]
  (let [row        (try
                     (queries/account-by-email (sqlite/connectable store)
                                               {:email_normalized (normalize-email email)})
                     (catch clojure.lang.ExceptionInfo ex
                       (when-not (= :invalid-email (:refused (ex-data ex)))
                         (throw ex))))
        candidate? (and (= "active" (:status row))
                        (= "password" (:auth-method row)))
        valid?     (secrets/password? password (if candidate?
                                                 (:password-hash row)
                                                 @absent-account-hash))]
    (when (and candidate? valid?)
      (->account row))))


(defn any?
  "Checks whether an account was ever made here, also one that was taken away."
  [store]
  (pos? (long (:account-count (queries/account-count (sqlite/connectable store) {})))))


(defn address-taken?
  "Checks whether an account has this email address, also one that was taken away. Needs a
  transaction. Refuses as `normalize-email` does."
  [tx email]
  (some? (queries/account-by-email tx {:email_normalized (normalize-email email)})))


(defn of-address
  "Returns the account with this email address. Returns nil when there is none or it was
  taken away. Refuses as `normalize-email` does."
  [store email]
  (let [row (queries/account-by-email (sqlite/connectable store) {:email_normalized (normalize-email email)})]
    (when (= "active" (:status row))
      (->account row))))


(defn require-active!
  "Returns the account with this uid. Refuses with `:not-active` when there is none or it
  was taken away."
  [store-or-tx user-uid]
  (or (active store-or-tx user-uid)
      (fail! :not-active "An active account is required.")))


(defn require-admin!
  "Returns the account with this uid when it is an active admin. Refuses with `:not-active`
  as `require-active!` does, and with `:admin-required` an account that is no admin."
  [store-or-tx user-uid]
  (let [account (require-active! store-or-tx user-uid)]
    (when-not (= :admin (:user/role account))
      (fail! :admin-required "Administrator access is required."))
    account))


(defn all
  "Returns every account, also those taken away, by email address. Only an admin may ask,
  and everyone else is refused as `require-admin!` does."
  [store actor-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-admin! tx actor-uid)
                         (mapv ->account (queries/list-accounts tx {}))))


(defn- last-active-admin?
  "Counts only who was made an admin here. Those of a group can all be gone tomorrow, and
  nobody here could change that."
  [tx target]
  (and (= "admin" (:role target))
       (= "active" (:status target))
       (= 1 (long (:admin-count (queries/active-admin-count tx {}))))))


(defn- require-role-change!
  [tx actor-uid target role]
  (let [role (require-role role)]
    (require-admin! tx actor-uid)
    (when (= actor-uid (:user-uid target))
      (fail! :self-target "You cannot change your own role."))
    (when (and (= role :member) (by-group? target))
      (fail! :admin-by-group "A group of your single sign-on service makes this person an admin. Take them out of it there."))
    (when (and (= role :member) (last-active-admin? tx target))
      (fail! :last-admin "The last active administrator cannot be demoted."))))


(defn- require-name-change!
  [target display-name]
  (when-not (= (require-display-name display-name) (:display-name target))
    (when (= "oidc" (:auth-method target))
      (fail! :name-of-provider "This name comes from single sign-on. Change it there, and then sign in again."))))


(defn require-change!
  "Returns the account that `change!` would change, as it is now. Refuses what `change!`
  refuses, and changes nothing. Takes the store or an open transaction."
  [store-or-tx actor-uid target-uid {:keys [display-name role]}]
  (let [source (sqlite/connectable store-or-tx)]
    (require-active! source actor-uid)
    (when-not (= actor-uid target-uid)
      (require-admin! source actor-uid))
    (let [target (or (row-by-uid source target-uid)
                     (fail! :not-found "Account not found."))]
      (when-not (= "active" (:status target))
        (fail! :target-not-active "This account was taken away."))
      (when (some? role)
        (require-role-change! source actor-uid target role))
      (when (some? display-name)
        (require-name-change! target display-name))
      (->account target))))


(defn- save-name!
  [source user-uid display-name]
  (queries/update-account-profile! source {:user_uid     user-uid
                                           :display_name (require-display-name display-name)
                                           :now          (now)}))


(defn change!
  "Changes the `:display-name`, the `:role`, or both, of an account, and returns it.
  A key that is nil or missing stays as it is. It changes all that is asked for or nothing.

  Everyone can change their own name, unless they sign in with single sign-on. The rest is
  for an admin, and nobody changes their own role. Refuses with:

  - `:not-active` when the account of `actor-uid` is not active
  - `:admin-required` when someone who is no admin changes another account or a role
  - `:not-found` for an unknown `target-uid`
  - `:target-not-active` for an account that was taken away
  - `:name-of-provider` for another name for an account with single sign-on
  - `:invalid-role`, `:self-target` or `:invalid-display-name`
  - `:admin-by-group` when someone becomes a member whom a group makes an admin
  - `:last-admin` when nobody would be left who was made an admin here"
  [store actor-uid target-uid {:keys [display-name role] :as changes}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-change! tx actor-uid target-uid changes)
                         (when (some? role)
                           (queries/update-account-role! tx {:user_uid target-uid :role (name (require-role role)) :now (now)}))
                         (when (some? display-name)
                           (save-name! tx target-uid display-name))
                         (->account (row-by-uid tx target-uid))))


(def ^:private waiting
  "In place of the issuer, for an account that waits for its first sign-in. No provider has
  this name, as that is an address."
  "waiting")


(defn connect!
  "From now on this account signs in with this identity of single sign-on, and no longer
  with its password. It can also be one that waits for an identity, see `add!`. Everything
  else about it stays. An identity belongs to one account at most. Returns nil.

  Refuses with `:conflict` an identity that another account has, and an account that is
  unknown, taken away or connected already. Refuses as `require-identity!` does."
  [store user-uid {:keys [issuer subject] :as identity}]
  (require-identity! identity)
  (sqlite/refusing-conflicts
    (when-not (sqlite/changed? (queries/connect-account-to-oidc!
                                 (sqlite/connectable store)
                                 {:user_uid     user-uid
                                  :oidc_issuer  issuer
                                  :oidc_subject subject
                                  :waiting      waiting
                                  :now          (now)}))
      (fail! :conflict "Only an active account without single sign-on can be connected."))))


(defn follow-address!
  "Gives an account that signs in with single sign-on the email address that the provider
  has for it. The caller makes sure that the provider verified the address. Returns nil.

  Changes nothing when `email` is no address, when another account has it, also one that was
  taken away, or when the account is unknown, taken away or signs in with a password."
  [store user-uid email]
  (when (address? email)
    (queries/update-account-address! (sqlite/connectable store)
                                     {:user_uid         user-uid
                                      :email            (str/trim email)
                                      :email_normalized (normalize-email email)
                                      :now              (now)}))
  nil)


(defn follow-name!
  "Gives an account that signs in with single sign-on the name that the provider has for the
  person. Returns nil. Changes nothing for a blank name, or when the account is unknown,
  taken away or signs in with a password."
  [store user-uid display-name]
  (when (and (not (str/blank? display-name))
             (= :oidc (:user/auth-method (active store user-uid))))
    (save-name! (sqlite/connectable store) user-uid display-name))
  nil)


(defn add!
  "Makes an active account and returns it. Needs a transaction.

  `account` has `:email`, `:display-name` and `:role`, and `:uid` unless any new one will
  do. It signs in either with `:password`, or with the `:issuer` and `:subject` of single
  sign-on, when it has the key `:issuer`. With `:waits?` it needs neither: nobody can sign
  in to it until `connect!` gives it an identity.

  Refuses with `:invalid-password`, `:invalid-email`, `:invalid-display-name`,
  `:invalid-role` or `:invalid-oidc-identity`. Refuses with `:conflict` a uid, address or
  identity that another account has, also one that was taken away."
  [tx {:keys [uid email display-name role password waits?] :as account}]
  (let [uid           (or uid (str (random-uuid)))
        {:keys [issuer subject] :as account} (cond-> account
                                               waits? (assoc :issuer waiting :subject uid))
        sso?          (contains? account :issuer)
        _             (when sso?
                        (require-identity! account))
        ;; First: a password that is refused is refused before anything else.
        password-hash (when-not sso?
                        (secrets/hash-password password))]
    (sqlite/refusing-conflicts
      (queries/insert-account!
        tx {:user_uid         uid
            :email            (some-> email str/trim)
            :email_normalized (normalize-email email)
            :display_name     (require-display-name display-name)
            :role             (name (require-role role))
            :auth_method      (if sso? "oidc" "password")
            :password_hash    password-hash
            :oidc_issuer      issuer
            :oidc_subject     subject
            :now              (now)}))
    (->account (row-by-uid tx uid))))


(defn remove!
  "Takes an account away and returns it. Needs a transaction. The account stays in `all`,
  and its address stays taken. Its tokens are not stopped here.

  Refuses with:

  - `:not-active` or `:admin-required`, as `require-admin!` does for `actor-uid`
  - `:self-target` for your own account
  - `:not-found` for an unknown `target-uid`
  - `:last-admin` for the last active one who was made an admin here, not by a group
  - `:target-not-active` for an account that was taken away already"
  [tx actor-uid target-uid]
  (require-admin! tx actor-uid)
  (when (= actor-uid target-uid)
    (fail! :self-target "You cannot revoke your own access."))
  (let [target (or (row-by-uid tx target-uid)
                   (fail! :not-found "Account not found."))]
    (when (last-active-admin? tx target)
      (fail! :last-admin "The last active administrator cannot be revoked."))
    (when-not (sqlite/changed? (queries/revoke-account-row! tx {:user_uid target-uid :now (now)}))
      (fail! :target-not-active "This account was taken away already."))
    (->account (row-by-uid tx target-uid))))


;; For a directory, which no person has to allow it

(defn suspend!
  "Takes an account away, as `remove!` does, until `restore!`. Needs a transaction. Returns
  true, or false when it was taken away already. Refuses with `:not-found` an unknown account
  and one that `delete!` deleted, and with `:last-admin` as `remove!` does."
  [tx user-uid]
  (let [target (row-by-uid tx user-uid)]
    (when (or (nil? target) (:deleted-at target))
      (fail! :not-found "Account not found."))
    (when (last-active-admin? tx target)
      (fail! :last-admin "This is the last active administrator of Athens. Make someone else one first."))
    (sqlite/changed? (queries/revoke-account-row! tx {:user_uid user-uid :now (now)}))))


(defn restore!
  "Gives an account back that was taken away, with everything it had but its tokens. Needs a
  transaction. Returns true, or false when there is none, when it is active already, and when
  `delete!` deleted it."
  [tx user-uid]
  (sqlite/changed? (queries/restore-account-row! tx {:user_uid user-uid :now (now)})))


(defn delete!
  "Takes an account away for good. Another account can have its address and its identity from
  then on, and gets nothing of this one. It stays in `all`, without its photo. Needs a transaction. Returns nil.
  Refuses as `suspend!` does."
  [tx user-uid]
  (suspend! tx user-uid)
  (queries/delete-account-row! tx {:user_uid user-uid :waiting waiting :now (now)})
  (queries/delete-photo! tx {:user_uid user-uid})
  nil)


(defn put-name!
  "Gives an active account this name, however it signs in. Changes nothing for any other
  account. Returns nil. Refuses with `:invalid-display-name`."
  [store user-uid display-name]
  (save-name! (sqlite/connectable store) user-uid display-name)
  nil)


(defn put-address!
  "Gives an account this email address, however it signs in, and also when it was taken away.
  Changes nothing for one that is unknown or was deleted. Needs a transaction. Returns nil.
  Refuses as `normalize-email` does, and with `:conflict` an address that another account
  has."
  [tx user-uid email]
  (sqlite/refusing-conflicts
    (queries/put-account-address! tx {:user_uid         user-uid
                                      :email            (some-> email str/trim)
                                      :email_normalized (normalize-email email)
                                      :now              (now)}))
  nil)


(defn photo-ids
  "Returns the id of the photo of each account that has one, as a map by uid."
  [store]
  (into {} (map (juxt :user-uid :photo-id)) (queries/photo-ids (:datasource store) {})))


(defn photo
  "Returns the photo with this id of an account, the bytes of a JPEG. Returns nil when the
  account does not have it, or not any more."
  [store user-uid photo-id]
  (:jpeg (queries/photo (:datasource store) {:user_uid user-uid :photo_id photo-id})))


(defn put-photo!
  "Gives an account this photo in place of the one it has: `:id`, a text that no other picture
  has, and `:jpeg`, the bytes. With nil, it has none any more. Returns nil."
  [store user-uid {:keys [id jpeg]}]
  (if id
    (queries/put-photo! (:datasource store) {:user_uid user-uid :photo_id id :jpeg jpeg})
    (queries/delete-photo! (:datasource store) {:user_uid user-uid}))
  nil)
