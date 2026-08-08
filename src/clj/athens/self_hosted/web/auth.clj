(ns athens.self-hosted.web.auth
  "Password-based login and invite-completion routes. See docs/AUTH_DESIGN.md.
  Unlike web.api-v1's Bearer-token-gated /api/v1/* routes, these are
  unauthenticated by design - they're how a session gets established in
  the first place. Account/session resolution (user-by,
  active-session-user, session-for) lives in athens.self-hosted.auth, not
  here, specifically so web.datascript can depend on it too without a
  require cycle (this namespace depends on web.datascript for
  process-event!, so the reverse isn't possible)."
  (:require
    [athens.common-events              :as common-events]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common.logging             :as log]
    [athens.self-hosted.auth           :as auth]
    [athens.self-hosted.web.datascript :as web.datascript]
    [compojure.core                    :as c])
  (:import
    (java.security MessageDigest)))


(defn login-response
  [user]
  {:status  200
   :session (auth/session-for user)
   ;; :user/uid is not a secret - the client needs its own, to attribute its
   ;; own writes to itself client-side (e.g. Reactions' toggle-reaction,
   ;; matching what the server already stamps server-side via
   ;; web.datascript/atomic-op-handler).
   :body    {:user/uid          (:user/uid user)
             :user/display-name (:user/display-name user)
             :user/role         (:user/role user)}})


(defn- login-handler
  [conn {{:keys [email password]} :body-params}]
  (let [user (auth/user-by @conn :user/email email)]
    (if (and user
             (= :active (:user/status user))
             (= :password (:user/auth-method user))
             (auth/valid-password? password (:user/password-hash user)))
      (login-response user)
      (do
        (log/warn "auth/login failed for email:" (pr-str email))
        {:status 401
         :body   {:error "Invalid email or password."}}))))


(defn- complete-invite-handler
  [datascript fluree config {{:keys [invite-token password display-name]} :body-params}]
  (let [conn    (:conn datascript)
        invited (auth/user-by @conn :user/invite-token invite-token)]
    (if-not (and invited (= :invited (:user/status invited)))
      {:status 400
       :body   {:error "Invalid or already-used invite token."}}
      (let [uid  (:user/uid invited)
            evt  (-> (atomic-graph-ops/make-user-complete-invite-password-op
                       invite-token display-name (auth/hash-password password))
                     common-events/build-atomic-event)]
        (if (web.datascript/process-event! datascript fluree config evt)
          (login-response (auth/user-by @conn :user/uid uid))
          {:status 400
           :body   {:error "Could not complete invite."}})))))


(defn- session-handler
  "Used by the frontend before deciding whether to render the app or
  redirect to /login - see AUTH_DESIGN.md and athens.boot. The failure
  body also tells the login page whether to show a plain login form or
  the one-time bootstrap form (see bootstrap-handler)."
  [conn {:keys [session]}]
  (let [user (some->> (:user/uid session) (auth/user-by @conn :user/uid))]
    (if (and user (= :active (:user/status user)))
      {:status 200
       :body   {:user/uid          (:user/uid user)
                :user/display-name (:user/display-name user)
                :user/role         (:user/role user)}}
      {:status 401
       :body   {:error                 "Not logged in."
                :bootstrap-available? (not (auth/any-users? @conn))}})))


(defn- logout-handler
  [_request]
  {:status 200 :session nil :body {:ok true}})


(defn- constant-time-eq?
  "Ordinary = short-circuits on the first differing character, which
  leaks how many leading characters of a guess were correct via response
  timing - irrelevant for most string comparisons in this codebase, but
  bootstrap-token exists specifically to resist guessing, so it's worth
  comparing properly. MessageDigest/isEqual is constant-time for equal-
  length inputs; different-length inputs short-circuit immediately, which
  is fine - length alone isn't secret or useful to an attacker here."
  [a b]
  (and (string? a) (string? b)
       (MessageDigest/isEqual (.getBytes ^String a) (.getBytes ^String b))))


(defn- expected-bootstrap-token
  "An operator can pin a known token via CONFIG_EDN's :bootstrap-token
  (for non-interactive/infra-as-code first-run setups - mirrors Pi-hole's
  FTLCONF_webserver_api_password env var), otherwise the process's own
  random default (auth/bootstrap-token, logged at WebServer startup)."
  [config]
  (or (-> config :config :bootstrap-token) auth/bootstrap-token))


(defn- bootstrap-handler
  "Creates the very first account on a fresh instance, as :admin, with no
  invite step - there's nobody yet to send one. Composes the existing
  :user/invite (invited-by nil, exactly the bootstrap-admin case it
  already supports) and :user/complete-invite ops rather than a new op
  type, since the data model already anticipated this. Rejects outright
  once any account exists.

  Also requires a bootstrap-token matching expected-bootstrap-token -
  matches Pi-hole's Docker first-run pattern (see auth/bootstrap-token's
  docstring): without this, safety relied entirely on 'don't expose the
  port until you've bootstrapped', a pure unauthenticated-network race
  between the legitimate operator and anyone else who can reach the
  port. The token moves the actual trust boundary to host/log access.

  Still not hardened against two concurrent, correctly-tokened bootstrap
  requests racing on an empty instance (both could win with different
  emails) - an accepted v1 tradeoff given how unlikely and low-stakes
  that specific race is for a first-run setup step, once the network
  race the token exists to close is already closed."
  [datascript fluree config {{:keys [email password display-name bootstrap-token]} :body-params}]
  (let [conn (:conn datascript)]
    (cond
      (auth/any-users? @conn)
      {:status 403
       :body   {:error "An account already exists - bootstrap is only available on a fresh instance."}}

      (not (constant-time-eq? bootstrap-token (expected-bootstrap-token config)))
      {:status 403
       :body   {:error "Invalid or missing bootstrap token - check the server logs (or CONFIG_EDN's :bootstrap-token, if set)."}}

      :else
      (let [invite-evt (common-events/build-atomic-event
                          (atomic-graph-ops/make-user-invite-op email :admin nil))]
        (if-not (web.datascript/process-event! datascript fluree config invite-evt)
          {:status 400 :body {:error "Could not create the first account."}}
          (let [token        (:user/invite-token (auth/user-by @conn :user/email email))
                complete-evt (common-events/build-atomic-event
                               (atomic-graph-ops/make-user-complete-invite-password-op
                                 token display-name (auth/hash-password password)))]
            (if (web.datascript/process-event! datascript fluree config complete-evt)
              (login-response (auth/user-by @conn :user/email email))
              {:status 400 :body {:error "Could not complete the first account."}})))))))


(defn make-routes
  "wrap-format (JSON/EDN :body-params decoding) is applied once, globally,
  in web.clj's make-handler - see web.admin/make-routes's docstring for
  why a locally-wrapped route group here would break it for every other
  route group compojure/routes falls through to first."
  [datascript fluree config]
  (let [conn (:conn datascript)]
    (c/routes
      (c/GET  "/auth/session" request (session-handler conn request))
      (c/POST "/auth/login" request (login-handler conn request))
      (c/POST "/auth/logout" request (logout-handler request))
      (c/POST "/auth/bootstrap" request (bootstrap-handler datascript fluree config request))
      (c/POST "/auth/complete-invite" request
              (complete-invite-handler datascript fluree config request)))))
