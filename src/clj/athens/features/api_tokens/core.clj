(ns athens.features.api-tokens.core
  "The tokens with which a program acts for an account.

  A function takes the store first. `revoke-all!` takes an open next.jdbc transaction of
  the store instead. What a token may do is `:read`, or `:write`, which includes it.

  A token is listed as a map with these keys:

  - `:token/uid`
  - `:token/prefix`, its first 20 characters
  - `:token/display-name`, or nil
  - `:token/access`, `:read` or `:write`
  - `:token/status`, `:active` or `:revoked`
  - `:token/created-at` and `:token/revoked-at`, instants in UTC as ISO 8601 text. The
    last one is nil for an active token.
  - `:token/last-used-at`, such an instant, to the minute. Nil for a token that was not used.

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [athens.features.accounts.core           :as accounts]
    [athens.features.api-tokens.impl.queries :as queries]
    [athens.lib.secrets.core                 :as secrets]
    [athens.lib.sqlite.core                  :as sqlite]
    [clojure.string                          :as str]
    [next.jdbc                               :as jdbc])
  (:import
    (java.time
      Instant)))


(def ^:private token-start "athens_pat_")


(defn- now
  []
  (str (Instant/now)))


(defn make!
  "Makes a token for this account. `:access` is `:read` or `:write`. `:display-name` can
  be nil, and spaces at its ends are cut off. A blank one counts as nil.

  Returns the token as it is listed, with the token itself at `:token/value`. No other
  answer holds it, so show it now. It begins with `athens_pat_`.

  Refuses with `:not-active` an account that is unknown or taken away."
  [store user-uid {:keys [display-name access]}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-active! tx user-uid)
                         (let [raw-token    (secrets/new-token token-start)
                               token-uid    (str (random-uuid))
                               prefix       (subs raw-token 0 20)
                               display-name (some-> display-name str/trim not-empty)
                               created-at   (now)]
                           (queries/insert-api-token!
                             tx {:token_uid      token-uid
                                 :token_hash     (secrets/hash-token raw-token)
                                 :user_uid       user-uid
                                 :display_prefix prefix
                                 :display_name   display-name
                                 :access         (name access)
                                 :now            created-at})
                           {:token/uid          token-uid
                            :token/prefix       prefix
                            :token/display-name display-name
                            :token/access       access
                            :token/status       :active
                            :token/created-at   created-at
                            :token/revoked-at   nil
                            :token/last-used-at nil
                            :token/value        raw-token})))


(defn mine
  "Returns the tokens of this account, newest first, also the revoked ones. Returns an
  empty vector when it has none. Refuses with `:not-active` an account that is unknown or
  taken away."
  [store user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-active! tx user-uid)
                         (mapv (fn [row]
                                 {:token/uid          (:token-uid row)
                                  :token/prefix       (:display-prefix row)
                                  :token/display-name (:display-name row)
                                  :token/access       (keyword (:access row))
                                  :token/status       (if (:revoked-at row) :revoked :active)
                                  :token/created-at   (:created-at row)
                                  :token/revoked-at   (:revoked-at row)
                                  :token/last-used-at (:last-used-at row)})
                               (queries/own-api-tokens tx {:user_uid user-uid}))))


(defn revoke!
  "Stops one of the tokens of this account at once, and returns true. Refuses with
  `:not-found` a token that is unknown, of another account or revoked already, and with
  `:not-active` an account that is unknown or taken away."
  [store user-uid token-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-active! tx user-uid)
                         (when-not (sqlite/changed? (queries/revoke-own-api-token!
                                                      tx {:user_uid  user-uid
                                                          :token_uid token-uid
                                                          :now       (now)}))
                           (throw (ex-info "Token not found." {:refused :not-found})))
                         true))


(defn revoke-all!
  "Stops all tokens of this account. Needs a transaction. Returns nil."
  [tx user-uid]
  (queries/revoke-account-tokens! tx {:user_uid user-uid :now (now)})
  nil)


;; From the hash of each token that `lend` gave out to the store and the account it is for.
;; In memory, so that none is left when the server stops in the middle.
(defonce ^:private lent (atom {}))


(defn lend
  "Calls `f` with a new token that can only read, for this account, and returns what `f`
  returns. The token stops when `f` returns or throws. It is for Athens itself, when it asks
  another program to read for someone. It is not saved, and `mine` does not list it."
  [store user-uid f]
  (let [raw-token  (secrets/new-token token-start)
        token-hash (secrets/hash-token raw-token)]
    (swap! lent assoc token-hash [(:datasource store) user-uid])
    (try
      (f raw-token)
      (finally (swap! lent dissoc token-hash)))))


(defn- lent-token
  [store token-hash]
  (let [[datasource user-uid] (get @lent token-hash)]
    (when (and user-uid (identical? datasource (:datasource store)))
      {:user-uid user-uid :access "read" :lent? true})))


(defn- note-use!
  "Notes that a token works, once a minute at most."
  [store token-hash last-used-at]
  (let [time (Instant/now)]
    (when (or (nil? last-used-at) (.isAfter time (.plusSeconds (Instant/parse last-used-at) 60)))
      (queries/use-api-token! (sqlite/connectable store) {:token_hash token-hash :now (str time)}))))


(defn account-of
  "Returns the account of a token, as `athens.features.accounts.core` describes it, with
  what the token may do at `:token/access`. Returns nil when the token is unknown, blank or
  revoked, and when its account was taken away. Notes that the token was used, which `mine`
  shows."
  [store raw-token]
  (when (and (string? raw-token) (not (str/blank? raw-token)))
    (let [token-hash (secrets/hash-token raw-token)]
      (when-some [{:keys [user-uid access last-used-at] :as token} (or (lent-token store token-hash)
                                                                       (queries/working-api-token (sqlite/connectable store) {:token_hash token-hash}))]
        (when-some [account (accounts/active store user-uid)]
          (when-not (:lent? token)
            (note-use! store token-hash last-used-at))
          (assoc account :token/access (keyword access)))))))
