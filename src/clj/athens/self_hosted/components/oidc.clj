(ns athens.self-hosted.components.oidc
  "OIDC discovery + ring-oauth2 profile setup. See docs/AUTH_DESIGN.md.
  A no-op component (like :fluree in :in-memory? mode) when :oidc isn't
  present in config - OIDC is opt-in, the password-account auth method
  keeps working unchanged when it's absent."
  (:require
    [athens.common.logging      :as log]
    [clojure.data.json          :as json]
    [com.stuartsierra.component :as component]
    [org.httpkit.client         :as http]))


(defn- fetch-discovery
  [issuer]
  (let [url  (str issuer "/.well-known/openid-configuration")
        resp @(http/get url {:as :text})]
    (when (not= 200 (:status resp))
      (throw (ex-info "Failed to fetch OIDC discovery document"
                      {:issuer issuer :status (:status resp)})))
    (json/read-str (:body resp) :key-fn keyword)))


(defn- build-profile
  [{:keys [client-id client-secret scopes]} discovery]
  {:authorize-uri    (:authorization_endpoint discovery)
   :access-token-uri (:token_endpoint discovery)
   :client-id        client-id
   :client-secret    client-secret
   :scopes           (or scopes ["openid" "email" "profile"])
   :launch-uri       "/oidc/login"
   :redirect-uri     "/oidc/callback"
   :landing-uri      "/oidc/complete"
   :pkce?            true})


(defrecord Oidc
  [config profile userinfo-endpoint]

  component/Lifecycle

  (start
    [component]
    (if-let [oidc-config (-> config :config :oidc)]
      (let [discovery (fetch-discovery (:issuer oidc-config))]
        (log/info "Starting OIDC component for issuer:" (:issuer oidc-config))
        (assoc component
               :profile           (build-profile oidc-config discovery)
               :userinfo-endpoint (:userinfo_endpoint discovery)))
      component))


  (stop
    [component]
    (assoc component :profile nil :userinfo-endpoint nil)))


(defn new-oidc
  []
  (map->Oidc {}))
