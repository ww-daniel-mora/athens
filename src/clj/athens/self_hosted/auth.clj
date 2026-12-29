(ns athens.self-hosted.auth
  "SecureStore-backed account/session resolution.

  active-session-user is THE single function in this codebase allowed to
  resolve a trusted identity from a session - every write path (WS
  :op/atomic via web.datascript/atomic-op-handler, :presence/hello via
  web.presence, and every admin/user/REST route) must call this, live,
  every time, rather than trust a cached or client-supplied :user/uid.
  Lives in this low-level namespace so every transport shares one identity
  resolution rule without depending on route handlers."
  (:require
    [athens.self-hosted.secure-store :as secure-store])
  (:import
    (java.security
      MessageDigest)))


(defn session-for
  "The session of someone who just signed in. It gets a new id: whoever knew
  the id from before the login does not get the account."
  [user]
  (with-meta {:user/uid (:user/uid user)}
    {:recreate true}))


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


(defn active-member
  "The account of a session, when it is in this graph. Asked live, like
  `active-session-user`: someone who is taken out of a graph can do nothing more in it,
  also over a connection that is open."
  [store graph session]
  (when-some [{:user/keys [uid] :as user} (active-session-user store session)]
    (when (secure-store/member? store graph uid)
      user)))


(defn any-users?
  "Whether any account has ever existed - true forever after the first one
  is created, even if every account since has been revoked. Gates both
  web.api-v1.auth's bootstrap-handler (which does nothing at all once this
  is true) and whether bootstrap-token is worth logging (see its
  docstring) at WebServer startup."
  [store]
  (secure-store/any-accounts? store))


(defn active-api-token-account
  "Resolves the account behind a raw Bearer token, re-checked live
  against db on every call - same 'never trust a cache' discipline as
  active-session-user. Requires BOTH the token's own status :active AND
  the owning account's status :active. Token revocation is an irreversible
  SecureStore state transition, and authentication stops immediately when
  either the token or its owner is revoked."
  [store raw-token]
  (secure-store/active-api-token-account store raw-token))


(defn constant-time-eq?
  "Timing-safe string comparison - shared by every Bearer-token-style gate
  that isn't already a hashed SecureStore lookup: the metrics listener's
  optional token (components/web.clj) and POST /api/v1/auth/bootstrap's
  own token (web.api-v1.auth)."
  [a b]
  (and (string? a) (string? b)
       (MessageDigest/isEqual (.getBytes ^String a) (.getBytes ^String b))))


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
  :bootstrap-token or the ATHENS_BOOTSTRAP_TOKEN env var (see web.api-v1.auth's expected-bootstrap-token) for
  non-interactive/infra-as-code first-run setups, mirroring Pi-hole's
  FTLCONF_webserver_api_password env var escape hatch from having to
  scrape logs at all."}
  bootstrap-token
  (str (random-uuid)))
