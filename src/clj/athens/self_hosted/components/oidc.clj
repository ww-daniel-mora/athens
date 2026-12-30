(ns athens.self-hosted.components.oidc
  "The OIDC provider that people can sign in with. See docs/OIDC_DESIGN.md. Each of these
  is nil when :oidc isn't in the configuration:

  - `:provider` returns the provider's `:profile` for the ring library, or nil while it
    does not answer.
  - `:who-signed-in` is `athens.lib.oidc.core/who-signed-in` for this provider.

  `:read-access-token` is `athens.lib.oidc.core/read-access-token` for this provider. It is
  nil when `:oidc` has no `:resource`."
  (:require
    [athens.lib.oidc.core       :as oidc]
    [clojure.string             :as str]
    [com.stuartsierra.component :as component]))


(defn- build-profile
  [{:keys [client-id client-secret scopes]} {:keys [authorization-endpoint token-endpoint]}]
  {:authorize-uri    authorization-endpoint
   :access-token-uri token-endpoint
   :client-id        client-id
   :client-secret    client-secret
   :scopes           (or scopes ["openid" "email" "profile"])
   :launch-uri       "/oidc/login"
   :redirect-uri     "/oidc/callback"
   :landing-uri      "/oidc/complete"
   :pkce?            true})


(defn- finds-profile
  "A function that gives `:profile`, or nil while the provider does not answer."
  [oidc-config provider]
  (fn []
    (when-some [endpoints (oidc/endpoints provider)]
      {:profile (build-profile oidc-config endpoints)})))


(defn directory
  "How a directory says who has an account and what groups there are, see
  `athens.features.provisioning.core`: `:scim`, `:ldap`, or nil when there is none. Throws
  when there are two, as each would take away the accounts of the other."
  [config]
  (let [{:keys [scim ldap]} (:config config)
        scim? (not (str/blank? (:token scim)))
        ldap? (not (str/blank? (:url ldap)))]
    (cond
      (and scim? ldap?) (throw (ex-info "Only one of :scim and :ldap can be in the configuration." {}))
      scim?             :scim
      ldap?             :ldap)))


(defn directory?
  "Checks whether a directory says who has an account and what groups there are."
  [config]
  (some? (directory config)))


(defn- groups-claim
  "The name under which the provider says what groups someone is in. A directory says that
  better: at any time, and not only when they sign in."
  [config]
  (let [{:keys [groups-claim]} (-> config :config :oidc)]
    (when-not (or (str/blank? groups-claim) (directory? config))
      groups-claim)))


(defn group-source
  "Who says what groups there are: `:directory`, `:sign-in`, or nil when groups are not used."
  [config]
  (cond
    (directory? config)   :directory
    (groups-claim config) :sign-in))


;; Athens starts without the provider: people who are signed in, and passwords, do not
;; need it.
(defrecord Oidc
  [config provider who-signed-in read-access-token]

  component/Lifecycle

  (start
    [component]
    (let [oidc-config (-> config :config :oidc)
          found       (some-> oidc-config (assoc :groups-claim (groups-claim config)
                                                 :id-claim (-> config :config :scim :id-claim not-empty)) oidc/provider)]
      (assoc component
             :provider          (when found (finds-profile oidc-config found))
             :who-signed-in     (when found (partial oidc/who-signed-in found))
             :read-access-token (when (:resource oidc-config) (partial oidc/read-access-token found)))))


  (stop
    [component]
    (assoc component :provider nil :who-signed-in nil :read-access-token nil)))


(defn new-oidc
  []
  (map->Oidc {}))
