(ns athens.self-hosted.auth
  "Password hashing and SecureStore-backed account/session resolution.

  active-session-user is THE single function in this codebase allowed to
  resolve a trusted identity from a session - every write path (WS
  :op/atomic via web.datascript/atomic-op-handler, :presence/hello via
  web.presence, and every admin/user/REST route) must call this, live,
  every time, rather than trust a cached or client-supplied :user/uid.
  Lives in this low-level namespace so every transport shares one identity
  resolution rule without depending on route handlers."
  (:require
    [athens.self-hosted.secure-store :as secure-store]))


(defn hash-password
  "Hashes a raw password for storage as :user/password-hash. Never store
  the raw password itself."
  [raw-password]
  (secure-store/hash-password raw-password))


(defn valid-password?
  "Checks a raw password against a stored :user/password-hash."
  [raw-password stored-hash]
  (secure-store/valid-password? raw-password stored-hash))


(defn user-by
  "Compatibility-shaped account lookup over SecureStore. New callers should
  prefer account-by-uid/account-by-email on the domain namespace directly."
  [store attr v]
  (case attr
    :user/uid   (secure-store/account-by-uid store v)
    :user/email (secure-store/account-by-email store v)
    (throw (ex-info "Unsupported SecureStore account lookup" {:attribute attr}))))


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
  [store session]
  (when-let [uid (:user/uid session)]
    (secure-store/active-account-by-uid store uid)))


(defn any-users?
  "Whether any account has ever existed - true forever after the first one
  is created, even if every account since has been revoked. Gates both
  web/auth.clj's bootstrap-handler (which does nothing at all once this
  is true) and whether bootstrap-token is worth logging (see its
  docstring) at WebServer startup."
  [store]
  (secure-store/any-accounts? store))


(defn generate-api-token
  "A fresh, raw Personal Access Token: 32 bytes from SecureRandom,
  base64url-encoded, with a short recognizable prefix (matching GitHub/
  Stripe convention, so a leaked token is identifiable at a glance and
  distinguishable from a password or invite token in a log line). Shown
  to its owner exactly once, at creation - only its hash (see
  hash-api-token) is ever stored, and it's never part of any op's args,
  so it never lands in Fluree's durable event log either."
  []
  (secure-store/generate-api-token))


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
  (secure-store/hash-token raw-token))


(defn api-token-display-prefix
  "The short, non-secret slice of a raw token shown in listings so an
  owner can tell their tokens apart without the full secret ever being
  displayed again after creation - enough of the token's own random
  portion (not just the static prefix, which is identical for every
  token) to be distinguishable, not enough to be a meaningful head start
  on guessing the rest."
  [raw-token]
  (secure-store/api-token-display-prefix raw-token))


(defn active-api-token-account
  "Resolves the account behind a raw Bearer token, re-checked live
  against db on every call - same 'never trust a cache' discipline as
  active-session-user. Requires BOTH the token's own status :active AND
  the owning account's status :active. Token revocation is an irreversible
  SecureStore state transition, and authentication stops immediately when
  either the token or its owner is revoked."
  [store raw-token]
  (secure-store/active-api-token-account store raw-token))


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
