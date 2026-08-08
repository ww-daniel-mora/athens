(ns athens.self-hosted.auth
  "Password hashing, and account/session resolution, for :user/auth-method
  :password accounts. See docs/AUTH_DESIGN.md.

  active-session-user is THE single function in this codebase allowed to
  resolve a trusted identity from a session - every write path (WS
  :op/atomic via web.datascript/atomic-op-handler, :presence/hello via
  web.presence, and every admin/user/REST route) must call this, live,
  every time, rather than trust a cached or client-supplied :user/uid.
  Lives in this low-level namespace (not web/auth.clj, where it used to be
  defined) specifically so web.datascript can depend on it without a
  require cycle - web/auth.clj itself depends on web.datascript's
  process-event! for invite-completion/bootstrap, so the reverse
  dependency isn't possible."
  (:require
    [athens.common-db :as common-db]
    [buddy.hashers    :as hashers]
    [datascript.core  :as d])
  (:import
    (java.security MessageDigest SecureRandom)
    (java.util Base64)))


(def ^:private hash-opts
  "Argon2id per current OWASP guidance - see docs/AUTH_DESIGN.md."
  {:alg :argon2id})


(defn hash-password
  "Hashes a raw password for storage as :user/password-hash. Never store
  the raw password itself."
  [raw-password]
  (hashers/derive raw-password hash-opts))


(defn valid-password?
  "Checks a raw password against a stored :user/password-hash."
  [raw-password stored-hash]
  (:valid (hashers/verify raw-password stored-hash)))


(defn user-by
  "Looks up a user entity by any unique :user/* attribute (:user/email,
  :user/uid, :user/invite-token, ...). Shared by every path that needs to
  resolve an account, so this lookup logic exists in exactly one place."
  [db attr v]
  (when-let [eid (common-db/e-by-av db attr v)]
    (d/entity db eid)))


(defn session-for
  [user]
  {:user/uid  (:user/uid user)
   :user/role (:user/role user)})


(defn active-session-user
  "Resolves the request/WS session's account, re-checked live against db
  (not just trusted from the session or a mutable in-memory cache) so a
  revoked account loses access immediately rather than waiting for the
  session to expire or a cache to be invalidated. Shared by every
  route-level auth gate and by web.datascript/atomic-op-handler (every
  :op/atomic write, not just route handlers) so that repeated 'resolve
  :user/uid from session -> look up -> check :active' logic lives in
  exactly one place."
  [db session]
  (when-let [uid (:user/uid session)]
    (let [user (user-by db :user/uid uid)]
      (when (= :active (:user/status user))
        user))))


(defn any-users?
  "Whether any account has ever existed - true forever after the first one
  is created, even if every account since has been revoked (revoke never
  retracts the account entity, see :user/revoke's resolver). Gates both
  web/auth.clj's bootstrap-handler (which does nothing at all once this
  is true) and whether bootstrap-token is worth logging (see its
  docstring) at WebServer startup."
  [db]
  (boolean (seq (d/datoms db :aevt :user/email))))


(def ^:private api-token-prefix
  "athens_pat_")


(defn generate-api-token
  "A fresh, raw Personal Access Token: 32 bytes from SecureRandom,
  base64url-encoded, with a short recognizable prefix (matching GitHub/
  Stripe convention, so a leaked token is identifiable at a glance and
  distinguishable from a password or invite token in a log line). Shown
  to its owner exactly once, at creation - only its hash (see
  hash-api-token) is ever stored, and it's never part of any op's args,
  so it never lands in Fluree's durable event log either."
  []
  (let [bytes (byte-array 32)]
    (.nextBytes (SecureRandom.) bytes)
    (str api-token-prefix (.encodeToString (Base64/getUrlEncoder) bytes))))


(defn hash-api-token
  "SHA-256, not Argon2id, and no per-token salt - deliberately different
  from hash-password, for reasons specific to what's being hashed. A
  password needs a slow hash because it's the only thing standing
  between an attacker and the account: passwords are low-entropy and
  human-chosen, so slowness is what makes brute-forcing impractical.
  generate-api-token's 32 bytes of SecureRandom output has none of that
  weakness - its own entropy, not hash slowness or salting, is what
  makes it unguessable - and it's re-verified on every single API
  request, where Argon2id's deliberate slowness would just be needless
  per-request latency for no real security gain. A per-token salt
  defends against precomputed rainbow tables over a small, guessable
  input space; a 2^256 random token space has no practical rainbow
  table to defend against, so skipping it isn't a shortcut, it's just
  not paying for a defense this input doesn't need. Matches how
  high-entropy API tokens are hashed in practice (GitHub, Stripe)."
  [raw-token]
  (->> (.getBytes ^String raw-token "UTF-8")
       (.digest (MessageDigest/getInstance "SHA-256"))
       (map #(format "%02x" %))
       (apply str)))


(defn api-token-display-prefix
  "The short, non-secret slice of a raw token shown in listings so an
  owner can tell their tokens apart without the full secret ever being
  displayed again after creation - enough of the token's own random
  portion (not just the static prefix, which is identical for every
  token) to be distinguishable, not enough to be a meaningful head start
  on guessing the rest."
  [raw-token]
  (subs raw-token 0 (min 20 (count raw-token))))


(defn active-api-token-account
  "Resolves the account behind a raw Bearer token, re-checked live
  against db on every call - same 'never trust a cache' discipline as
  active-session-user. Requires BOTH the token's own status :active AND
  the owning account's status :active - a token survives its own
  revocation being a purely additive event (api-token/revoke never
  retracts the token entity, matching :user/revoke's precedent), but
  must stop authenticating immediately either way."
  [db raw-token]
  (when-let [token (some->> raw-token
                            hash-api-token
                            (common-db/e-by-av db :api-token/hash)
                            (d/entity db))]
    (when (= :active (:api-token/status token))
      (let [user (:api-token/user token)]
        (when (= :active (:user/status user))
          user)))))


(defonce
  ^{:doc "A random, process-lifetime token gating POST /auth/bootstrap -
  matches Pi-hole's Docker first-run pattern (docs.pi-hole.net/docker/
  configuration): rather than 'whoever's unauthenticated HTTP request
  reaches the port first wins the admin account' (a pure network race),
  the bootstrap request must also supply this token, which is only ever
  surfaced via the server's own logs (components/web.clj's WebServer
  start) - moving the trust boundary from network reachability to
  host/log access, the same boundary Pi-hole uses for its auto-generated
  webserver password. Regenerating it fresh on every process start (never
  persisted) is fine, even preferable, precisely because it only gates a
  one-time action, unlike Pi-hole's password which IS the ongoing admin
  credential and so has to persist - once any-users? is true this token
  is permanently irrelevant regardless of its value. An operator can
  override this default with an explicit, known value via CONFIG_EDN's
  :bootstrap-token (see web/auth.clj's expected-bootstrap-token) for
  non-interactive/infra-as-code first-run setups, mirroring Pi-hole's
  FTLCONF_webserver_api_password env var escape hatch from having to
  scrape logs at all."}
  bootstrap-token
  (str (random-uuid)))
