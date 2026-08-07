(ns athens.self-hosted.web.oidc
  "OIDC login - see docs/AUTH_DESIGN.md. wrap-oidc wraps the whole handler
  with ring-oauth2's wrap-oauth2 (registering GET /oidc/login and
  GET /oidc/callback) when :oidc is configured; a no-op passthrough
  otherwise. wrap-oauth2's own /oidc/callback handler does the token
  exchange (POST to the token endpoint) and stores the resulting token in
  the session, then redirects to the profile's :landing-uri -
  /oidc/complete, routed below - where we fetch userinfo and resolve the
  account. We must NOT set :redirect-handler on the profile: doing so
  replaces wrap-oauth2's entire callback handling, including the token
  exchange itself, rather than running after it - see ring-oauth2's
  wrap-oauth2 implementation, where a profile's :redirect-handler is
  called directly on the raw callback request instead of the library's
  own make-redirect-handler."
  (:require
    [athens.common-events              :as common-events]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common.logging             :as log]
    [athens.self-hosted.web.auth       :as web.auth]
    [athens.self-hosted.web.datascript :as web.datascript]
    [clojure.data.json                 :as json]
    [compojure.core                    :as compojure]
    [org.httpkit.client                :as http]
    [ring.middleware.oauth2            :as oauth2]
    [ring.util.response                :as resp]))


(defn- fetch-userinfo
  [userinfo-endpoint access-token]
  (let [resp @(http/get userinfo-endpoint
                        {:headers {"Authorization" (str "Bearer " access-token)}
                         :as      :text})]
    (when (not= 200 (:status resp))
      (throw (ex-info "Failed to fetch OIDC userinfo" {:status (:status resp)})))
    (json/read-str (:body resp) :key-fn keyword)))


(defn- complete-or-login!
  "Resolves an OIDC login to a user account: logs in an already-completed
  OIDC user, completes a pending password-less invite for one that matches
  by email, or returns nil if there's no invite for this email at all -
  OIDC doesn't bypass invite-gated membership, see docs/AUTH_DESIGN.md."
  [datascript fluree config issuer email display-name subject]
  (let [conn    (:conn datascript)
        invited (web.auth/user-by @conn :user/email email)]
    (cond
      (and invited
           (= :active (:user/status invited))
           (= :oidc (:user/auth-method invited))
           (= issuer (:user/oidc-issuer invited))
           (= subject (:user/oidc-subject invited)))
      invited

      (and invited
           (= :active (:user/status invited))
           (= :oidc (:user/auth-method invited)))
      (do
        (log/warn "OIDC identity mismatch for existing account:" (pr-str email))
        nil)

      (and invited (= :invited (:user/status invited)))
      (let [evt (-> (atomic-graph-ops/make-user-complete-invite-oidc-op
                      (:user/invite-token invited) display-name issuer subject)
                    common-events/build-atomic-event)]
        (when (web.datascript/process-event! datascript fluree config evt)
          (web.auth/user-by @conn :user/uid (:user/uid invited))))

      :else
      (do
        (log/warn "OIDC login for an email with no matching invite:" (pr-str email))
        nil))))


(defn- make-complete-handler
  [datascript fluree config oidc]
  (fn [request]
    (if-let [userinfo-endpoint (:userinfo-endpoint oidc)]
      (let [token    (get-in request [:oauth2/access-tokens :oidc :token])
            issuer   (-> config :config :oidc :issuer)
            userinfo (fetch-userinfo userinfo-endpoint token)
            {:keys [email name sub]} userinfo
            user     (complete-or-login! datascript fluree config issuer email name sub)]
        (if user
          (assoc (resp/redirect "/") :session (web.auth/session-for user))
          (resp/redirect "/?oidc-error=not-invited")))
      {:status 404 :headers {} :body "OIDC not configured"})))


(defn make-routes
  "Mounts /oidc/complete, the profile's :landing-uri - reached after
  wrap-oauth2's own callback handler has already exchanged the code for a
  token and stashed it in the session, which is why this route lives
  inside the handler wrap-oidc wraps (see wrap-oidc), not inside the
  oauth2 profile itself."
  [datascript fluree config oidc]
  (compojure/routes
    (compojure/GET "/oidc/complete" []
      (make-complete-handler datascript fluree config oidc))))


(defn wrap-oidc
  [handler oidc]
  (if-let [profile (:profile oidc)]
    (oauth2/wrap-oauth2 handler {:oidc profile})
    handler))
