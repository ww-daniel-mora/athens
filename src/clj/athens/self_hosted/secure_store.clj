(ns athens.self-hosted.secure-store
  "Instance features and sessions, and whether the account store answers. Accounts, API
  tokens, graphs and invites are bricks under `athens.features`.

  Route handlers call these functions, never the datasource or the private HugSQL
  namespace."
  (:require
    [athens.features.accounts.core           :as accounts]
    [athens.lib.secrets.core                 :as secrets]
    [athens.lib.sqlite.core                  :as sqlite]
    [athens.self-hosted.secure-store.queries :as queries]
    [clojure.edn                            :as edn]
    [clojure.string                         :as str]
    [next.jdbc                              :as jdbc])
  (:import
    (java.time
      Duration
      Instant)))


(defn- now
  []
  (str (Instant/now)))


(defn healthy?
  [store]
  (try
    (accounts/any? store)
    true
    (catch Exception _ false)))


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
