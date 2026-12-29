(ns athens.lib.oidc.core
  "Asks an OpenID Connect provider where people sign in, who signed in, and what an
  access token is for. It gives out no tokens of its own.

  The other functions take the value that `provider` returns. It keeps what the provider
  said, so make one and use it for as long as the settings stay the same."
  (:require
    [athens.lib.logging.core           :as log]
    [athens.lib.oidc.impl.access-token :as access-token]
    [clojure.data.json                 :as json]
    [org.httpkit.client                :as http]))


(defn- fetch-discovery
  "The provider's own description of itself, or nil when it does not answer."
  [issuer]
  (let [{:keys [status body error]} @(http/get (str issuer "/.well-known/openid-configuration")
                                               {:as :text :timeout 5000})]
    (if (= 200 status)
      (json/read-str body :key-fn keyword)
      (log/warn "The OIDC provider did not answer." {:issuer issuer :status status :error (some-> error class .getName)}))))


(defn- discovered
  "The description of the provider. It is asked for until it answers once."
  [{:keys [issuer discovery]}]
  (or @discovery
      (when-let [document (fetch-discovery issuer)]
        (reset! discovery document))))


(defn- fetch-userinfo
  "Who the token is for, or nil when the provider does not say."
  [userinfo-endpoint access-token]
  (let [{:keys [status body]} @(http/get userinfo-endpoint
                                         {:headers {"Authorization" (str "Bearer " access-token)}
                                          :as      :text
                                          :timeout 5000})]
    (if (= 200 status)
      (json/read-str body :key-fn keyword)
      (log/warn "The OIDC provider did not say who signed in." {:status status}))))


(defn provider
  "Returns the provider at the address `:issuer`, without asking it anything. `:resource`
  is the address that access tokens must be for. Without it no token is valid."
  [{:keys [issuer resource]}]
  {:issuer    issuer
   :resource  resource
   :discovery (atom nil)
   :reader    (atom nil)})


(defn endpoints
  "Returns the addresses to send someone to for signing in, as `:authorization-endpoint`
  and `:token-endpoint`. Returns nil while the provider does not answer. Once it answers,
  it is not asked for them again."
  [provider]
  (when-some [document (discovered provider)]
    {:authorization-endpoint (:authorization_endpoint document)
     :token-endpoint         (:token_endpoint document)}))


(defn who-signed-in
  "Returns who just signed in at the provider, given the access token of that sign-in:
  `:subject`, `:email`, `:email-verified?` and `:name`. `:email-verified?` is true only
  when the provider says `true`. Returns nil when the provider does not say."
  [provider access-token]
  (when-some [endpoint (:userinfo_endpoint (discovered provider))]
    (when-let [{:keys [sub email email_verified name]} (fetch-userinfo endpoint access-token)]
      {:subject         sub
       :email           email
       :email-verified? (true? email_verified)
       :name            name})))


(defn read-access-token
  "Returns who a program's access token is for, as `:issuer` and `:subject`, and what it
  allows as `:access`, which is `:read` or `:write`. Returns nil for a token that is not
  valid, is not meant for the `:resource` of the provider, or allows neither. A token that
  is no JWT does not make it ask the provider.

  Throws `ex-info` with the `:type` `:oidc/unanswered` when it needs the provider and the
  provider does not answer. Logs why it refuses a JWT, and never the token."
  [{:keys [resource reader] :as provider} token]
  (when resource
    (when-some [jwt (access-token/parse token)]
      ((or @reader
           (if-some [jwks-uri (:jwks_uri (discovered provider))]
             (reset! reader (access-token/reader provider (access-token/keys-at jwks-uri)))
             (throw (ex-info "The OIDC provider did not answer" {:type :oidc/unanswered}))))
       jwt))))
