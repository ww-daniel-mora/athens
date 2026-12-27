(ns athens.self-hosted.components.oidc
  "The OIDC provider that people can sign in with. `:provider` finds it when someone
  needs it, and is nil when :oidc isn't in the configuration. See docs/OIDC_DESIGN.md."
  (:require
    [athens.common.logging      :as log]
    [clojure.data.json          :as json]
    [com.stuartsierra.component :as component]
    [org.httpkit.client         :as http]))


(defn- fetch-discovery
  "The provider's own description of itself, or nil when it does not answer."
  [issuer]
  (let [{:keys [status body error]} @(http/get (str issuer "/.well-known/openid-configuration")
                                               {:as :text :timeout 5000})]
    (if (= 200 status)
      (json/read-str body :key-fn keyword)
      (log/warn "The OIDC provider did not answer." {:issuer issuer :status status :error (some-> error class .getName)}))))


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


(defn- finds-provider
  "A function that gives the provider's profile for the library and its
  `:userinfo-endpoint`, or nil while it does not answer. It is asked until it answers once."
  [{:keys [issuer] :as oidc-config}]
  (let [found (atom nil)]
    (fn []
      (or @found
          (when-let [discovery (fetch-discovery issuer)]
            (reset! found {:profile           (build-profile oidc-config discovery)
                           :userinfo-endpoint (:userinfo_endpoint discovery)}))))))


;; Athens starts without the provider: people who are signed in, and passwords, do not
;; need it.
(defrecord Oidc
  [config provider]

  component/Lifecycle

  (start
    [component]
    (assoc component :provider (some-> config :config :oidc finds-provider)))


  (stop
    [component]
    (assoc component :provider nil)))


(defn new-oidc
  []
  (map->Oidc {}))
