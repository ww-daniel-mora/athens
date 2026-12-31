(ns athens.lib.oidc.core
  "Asks an OpenID Connect provider where people sign in, who signed in, and what an
  access token is for. It gives out no tokens of its own.

  The other functions take the value that `provider` returns. It keeps what the provider
  said, so make one and use it for as long as the settings stay the same."
  (:require
    [athens.lib.logging.core           :as log]
    [athens.lib.oidc.impl.access-token :as access-token]
    [clojure.data.json                 :as json]
    [org.httpkit.client                :as http])
  (:import
    (com.nimbusds.jwt
      JWTParser)
    (java.text
      ParseException)))


(defn- ask
  "What the provider says at an address, as a map, or nil when that cannot be read. Then
  the log has `complaint`."
  [url options complaint]
  (let [{:keys [status body error]} @(http/get url (merge {:as :text :timeout 5000} options))
        answer (when (= 200 status)
                 (try (json/read-str body :key-fn keyword)
                      (catch Exception _ nil)))]
    (if (map? answer)
      answer
      (log/warn complaint {:status status :error (some-> error class .getName)}))))


(defn- discovered
  "The description of the provider. It is asked for until it answers once."
  [{:keys [issuer discovery]}]
  (or @discovery
      (when-let [document (ask (str issuer "/.well-known/openid-configuration") {} "The OIDC provider did not answer.")]
        (reset! discovery document))))


(defn provider
  "Returns the provider at the address `:issuer`, without asking it anything. `:resource`
  is the address that access tokens must be for. Without it no token is valid.
  `:groups-claim` is the name under which it says what groups someone is in, or nil.
  `:id-claim` is the name under which its ID token has the id of someone in its directory.
  Without it that is the subject."
  [{:keys [issuer resource groups-claim id-claim]}]
  {:issuer       issuer
   :resource     resource
   :groups-claim groups-claim
   :id-claim     id-claim
   :discovery    (atom nil)
   :reader       (atom nil)})


(defn endpoints
  "Returns the addresses to send someone to for signing in, as `:authorization-endpoint`
  and `:token-endpoint`. Returns nil while the provider does not answer. Once it answers,
  it is not asked for them again."
  [provider]
  (when-some [document (discovered provider)]
    {:authorization-endpoint (:authorization_endpoint document)
     :token-endpoint         (:token_endpoint document)}))


(defn- claims-of
  "What an ID token says, when it is about this subject. Its signature is not checked: the
  provider itself handed it over, and not the browser (OpenID Connect Core, 3.1.3.7)."
  [^String id-token subject]
  (let [claims (try (some-> id-token JWTParser/parse .getJWTClaimsSet .getClaims)
                    (catch ParseException _ nil))]
    (when (= subject (get claims "sub"))
      claims)))


(defn- external-id
  [{:keys [id-claim]} id-token subject]
  (if id-claim
    (let [id (get (claims-of id-token subject) id-claim)]
      (if (string? id)
        id
        (log/warn "The OIDC provider gave no ID token with the claim of :id-claim." {})))
    subject))


(defn who-signed-in
  "Returns who just signed in at the provider, given the access token and the ID token of that
  sign-in: `:subject`, `:email`, `:email-verified?`, `:name` and `:external-id`.
  `:email-verified?` is true only when the provider says `true`. `:external-id` is their id in
  the directory of the provider, see `provider`, or nil when the ID token does not have it.
  Returns nil when the provider does not say who it is.

  The ID token has to come from the provider itself. It can be nil.

  A provider with a `:groups-claim` also has `:groups`, a vector of the names of their
  groups. It is empty when the provider says nothing of groups. A single text counts as one
  group."
  [{:keys [groups-claim] :as provider} access-token id-token]
  (when-some [endpoint (:userinfo_endpoint (discovered provider))]
    (let [{:keys [sub email email_verified name] :as claims}
          (ask endpoint {:headers {"Authorization" (str "Bearer " access-token)}}
               "The OIDC provider did not say who signed in.")]
      (when sub
        (cond-> {:subject         sub
                 :email           email
                 :email-verified? (true? email_verified)
                 :name            name
                 :external-id     (external-id provider id-token sub)}
          groups-claim (assoc :groups (let [groups (get claims (keyword groups-claim))]
                                        (if (sequential? groups)
                                          (filterv string? groups)
                                          (filterv string? [groups])))))))))


(defn read-access-token
  "Returns who a program's access token is for, as `:issuer` and `:subject`, and what it
  allows as `:access`, which is `:read` or `:write`. `:client` is the id that the provider
  has for the program, or an empty text when the token does not say it. Returns nil for a token that is not
  valid, is not meant for the `:resource` of the provider, or allows neither. A token that
  is no JWT does not make it ask the provider.

  Throws `ex-info` with the `:type` `:oidc/unanswered` when it needs the provider and the
  provider does not answer. Logs why a JWT fails its checks, and never the token."
  [{:keys [resource reader] :as provider} token]
  (when resource
    (when-some [jwt (access-token/parse token)]
      ((or @reader
           (if-some [jwks-uri (:jwks_uri (discovered provider))]
             (reset! reader (access-token/reader provider (access-token/keys-at jwks-uri)))
             (throw (ex-info "The OIDC provider did not answer" {:type :oidc/unanswered}))))
       jwt))))
