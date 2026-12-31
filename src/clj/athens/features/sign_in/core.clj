(ns athens.features.sign-in.core
  "Who is asking: sessions, tokens and passwords.

  A store has the data source of its file at `:datasource`. An account is a map as
  `athens.features.accounts.core` describes it. A session is the map that Ring keeps for a
  browser. The one of someone who signed in has their uid at `:user/uid`."
  (:require
    [athens.features.accounts.core        :as accounts]
    [athens.features.api-tokens.core      :as api-tokens]
    [athens.features.connected-agents.core :as connected-agents]
    [athens.features.sign-in.impl.queries :as queries]
    [athens.lib.secrets.core              :as secrets]
    [athens.lib.sqlite.core               :as sqlite]
    [clojure.edn                          :as edn]
    [clojure.string                       :as str]
    [next.jdbc                            :as jdbc]
    [ring.middleware.session              :as ring.session]
    [ring.middleware.session.store        :as session.store])
  (:import
    (com.github.benmanes.caffeine.cache
      Cache
      Caffeine)
    (io.github.bucket4j
      Bandwidth
      Bucket
      TimeMeter)
    (java.net
      URLDecoder)
    (java.time
      Duration
      Instant)
    (java.util.function
      Function)))


(defn- now
  []
  (Instant/now))


;; Sessions

(def ^:private session-lifetime (Duration/ofDays 30))


(defn- read-session
  [store token]
  (when-not (str/blank? token)
    (some-> (queries/session-by-token-hash (:datasource store)
                                           {:token_hash (secrets/hash-token token) :now (str (now))})
            :data
            edn/read-string)))


(defn- create-session!
  "Returns the token, which is not stored."
  [store data]
  (let [token (secrets/new-token "")]
    (jdbc/with-transaction [tx (:datasource store)]
                           (queries/delete-expired-sessions! tx {:now (str (now))})
                           (queries/insert-session! tx {:token_hash (secrets/hash-token token)
                                                        :data       (pr-str data)
                                                        :expires_at (str (.plus ^Instant (now) session-lifetime))}))
    token))


(defn- update-session!
  "Returns false when the session no longer exists."
  [store token data]
  (sqlite/changed? (queries/update-session! (:datasource store)
                                            {:token_hash (secrets/hash-token token)
                                             :data       (pr-str data)
                                             :now        (str (now))})))


(defn- session-store
  [store]
  (reify session.store/SessionStore
    (read-session [_ token] (read-session store token))

    (write-session
      [_ token data]
      (if (and token (update-session! store token data))
        token
        (create-session! store data)))

    (delete-session
      [_ token]
      (when-not (str/blank? token)
        (queries/delete-session! (:datasource store) {:token_hash (secrets/hash-token token)}))
      nil)))


(defn https?
  "Checks whether the browser used HTTPS. A proxy tells it in the header
  `x-forwarded-proto`, and the first value of that header counts."
  [{:keys [scheme headers]}]
  ;; A forged header can do no more than keep the forger's own cookie off plain HTTP.
  (or (= :https scheme)
      (some? (some->> (get headers "x-forwarded-proto") (re-find #"(?i)^\s*https\s*(?:,|$)")))))


(defn with-sessions
  "Ring middleware that gives a request its session at `:session` and saves the `:session`
  of a response. A session is saved in the store, so it stays when the server restarts. It
  ends 30 days after it was made. A change to it does not make it last longer.

  The browser holds a random token in a cookie that is HttpOnly and SameSite=Lax, and
  Secure when `https?`. The store holds only the hash of the token."
  [handler store]
  (let [wrap   (fn [secure?]
                 (ring.session/wrap-session
                   handler
                   {:store        (session-store store)
                    ;; Lax, not Strict: the return from single sign-on is a
                    ;; navigation from another site and needs the cookie.
                    :cookie-attrs {:http-only true
                                   :same-site :lax
                                   :secure    secure?
                                   :max-age   (.toSeconds ^Duration session-lifetime)}}))
        plain  (wrap false)
        secure (wrap true)]
    (fn [request]
      (if (https? request)
        (secure request)
        (plain request)))))


(defn start
  "Returns the session of an account that just signed in, for the `:session` of a response.
  It holds nothing of the session before, and `with-sessions` gives it a new token. The
  old token is worth nothing from then on. With `days`, `signed-in` takes it for that many
  days at most."
  ([account]
   (with-meta {:user/uid (:user/uid account)}
     {:recreate true}))
  ([account days]
   (assoc (start account) :session/ends-at (str (.plus ^Instant (now) (Duration/ofDays days))))))


(defn end-all!
  "Ends every session of an account. Without it, they work again when the account was taken
  away and is given back. Needs a transaction. Returns nil."
  [tx user-uid]
  (doseq [{:keys [token-hash data]} (queries/all-sessions tx {})
          :when (= user-uid (:user/uid (edn/read-string data)))]
    (queries/delete-session! tx {:token_hash token-hash}))
  nil)


;; Who is asking

(defn signed-in
  "Returns the account of a session, as it is now. Returns nil for a session that nobody
  signed in to, for one that is over, and when the account was taken away."
  [store {:session/keys [ends-at] :user/keys [uid]}]
  (when (and uid (or (nil? ends-at) (.isBefore ^Instant (now) (Instant/parse ends-at))))
    (accounts/active store uid)))


(defn bearer-token
  "Returns the token in the header `Authorization: Bearer` of a request, whether it works
  or not. Returns nil without that header."
  [request]
  (let [header (get-in request [:headers "authorization"])]
    (when (and header (.startsWith ^String header "Bearer "))
      (subs header 7))))


(defn- agent-name
  "What an agent calls itself, from a header that is percent-encoded UTF-8. Nil without it,
  and when it is not encoded so."
  [request]
  (when-some [header (get-in request [:headers "agent-name"])]
    (try (URLDecoder/decode ^String header "UTF-8")
         (catch IllegalArgumentException _ nil))))


(defn caller
  "Returns the account of whoever sent a request, as it is now, or nil.

  A request with the header `Authorization: Bearer` is judged by its token alone, never by
  its session. The token is one of `athens.features.api-tokens.core`, or one of a single
  sign-on provider for the account that is connected to it. `read-access-token` reads the
  latter and can be nil: see `athens.lib.oidc.core/read-access-token`. The account then has
  what the token may do at `:token/access`, `:read` or `:write`. A token of the provider is
  noted in `athens.features.connected-agents.core`, with the name in the header `Agent-Name`.

  Every other request is judged by its `:session`, as `signed-in` does. That account has no
  `:token/access`, as it may do all that the account may."
  [store read-access-token request]
  (if-let [token (bearer-token request)]
    (or (api-tokens/account-of store token)
        (when-some [{:keys [issuer subject access client]} (when read-access-token (read-access-token token))]
          (when-some [account (accounts/of-identity store issuer subject)]
            (connected-agents/saw! store (:user/uid account) {:client client :access access :name (agent-name request)})
            (assoc account :token/access access))))
    (signed-in store (:session request))))


;; Passwords

(defn password-limit
  "Returns a new limit on wrong passwords, for `try-password`. A server makes one and uses
  it for everything that asks for a password."
  []
  (let [meter      (reify TimeMeter
                     (currentTimeNanos [_] (* 1000000 (.toEpochMilli ^Instant (now))))

                     (isWallClockBased [_] true))
        new-bucket (reify Function
                     (apply
                       [_ _]
                       (-> (Bucket/builder)
                           (.addLimit (-> (Bandwidth/builder)
                                          (.capacity 10)
                                          (.refillGreedy 1 (Duration/ofSeconds 30))
                                          .build))
                           (.withCustomTimePrecision meter)
                           .build)))]
    {:new-bucket new-bucket
     ;; A bucket for each address that was tried.
     :buckets    (-> (Caffeine/newBuilder)
                     (.maximumSize 10000)
                     (.expireAfterAccess (Duration/ofMinutes 10))
                     .build)}))


(defn try-password
  "Checks a password for an email address, within the limit of `password-limit`. Returns:

  - `{:account account}` for the right password
  - `{:refused :wrong-password}` for a wrong one, as `accounts/of-password` judges it
  - `{:refused :limited}` when there were too many wrong ones, without a look at the password

  An address has ten tries, and gets one more every 30 seconds. A right password gives it
  all ten again. Case and spaces at the ends of the address do not count."
  [{:keys [^Cache buckets new-bucket]} store email password]
  ;; Counted by email and not by address: behind a proxy every address is the proxy's, or
  ;; a header that the caller wrote.
  (let [limit-key (str/lower-case (str/trim email))]
    (if-not (.tryConsume ^Bucket (.get buckets limit-key new-bucket) 1)
      {:refused :limited}
      (if-let [account (accounts/of-password store email password)]
        (do (.invalidate buckets limit-key)
            {:account account})
        {:refused :wrong-password}))))


;; The first account

(defonce
  ^{:doc "A random setup token, new in each process. It counts for `setup-token?` when the
  configuration names none. The server writes it to its log, so that only someone who can
  read the log can make the first account."}
  process-setup-token
  (str (random-uuid)))


(defn setup-token?
  "Checks whether `given` is the setup token for the first account. That is `configured`,
  or `process-setup-token` when `configured` is nil. Spaces and line ends around `given` do
  not count. Returns false for nil."
  [configured given]
  (secrets/same? (some-> given str/trim) (or configured process-setup-token)))
