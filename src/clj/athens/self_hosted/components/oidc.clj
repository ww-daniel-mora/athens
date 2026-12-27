(ns athens.self-hosted.components.oidc
  "The OIDC provider that people can sign in with. `:provider` finds it when someone
  needs it, and is nil when :oidc isn't in the configuration. See docs/OIDC_DESIGN.md.

  `:read-access-token` checks what a program got from the provider to use Athens, as
  `access-token/reader` says. It is nil when `:oidc` has no `:resource`."
  (:require
    [athens.common.logging         :as log]
    [athens.self-hosted.access-token :as access-token]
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
                           :userinfo-endpoint (:userinfo_endpoint discovery)
                           :jwks-uri          (:jwks_uri discovery)}))))))


(defn- reads-access-tokens
  [oidc-config provider]
  (when (:resource oidc-config)
    (let [reader (atom nil)]
      (fn [text]
        ;; The provider is not asked about tokens of Athens, which are no JWTs.
        (when-some [token (access-token/parse text)]
          ((or @reader
               (if-some [jwks-uri (:jwks-uri (provider))]
                 (reset! reader (access-token/reader oidc-config (access-token/keys-at jwks-uri)))
                 (throw (ex-info "The OIDC provider did not answer" {:type :oidc/unanswered}))))
           token))))))


;; Athens starts without the provider: people who are signed in, and passwords, do not
;; need it.
(defrecord Oidc
  [config provider read-access-token]

  component/Lifecycle

  (start
    [component]
    (let [oidc-config (-> config :config :oidc)
          provider    (some-> oidc-config finds-provider)]
      (assoc component
             :provider          provider
             :read-access-token (reads-access-tokens oidc-config provider))))


  (stop
    [component]
    (assoc component :provider nil :read-access-token nil)))


(defn new-oidc
  []
  (map->Oidc {}))
