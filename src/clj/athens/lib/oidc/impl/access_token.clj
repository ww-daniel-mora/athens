(ns ^:no-doc athens.lib.oidc.impl.access-token
  "Checks the access tokens that an OIDC provider gives to programs for Athens: JWTs as
  RFC 9068 describes them. Athens gives out none of these."
  (:require
    [athens.lib.logging.core :as log]
    [clojure.string          :as string])
  (:import
    (com.nimbusds.jose
      JOSEException
      JOSEObjectType
      JWSAlgorithm$Family
      KeySourceException)
    (com.nimbusds.jose.jwk.source
      JWKSource
      JWKSourceBuilder
      RateLimitReachedException)
    (com.nimbusds.jose.proc
      BadJOSEException
      DefaultJOSEObjectTypeVerifier
      JWSVerificationKeySelector)
    (com.nimbusds.jose.util
      DefaultResourceRetriever)
    (com.nimbusds.jwt
      JWTClaimsSet
      JWTClaimsSet$Builder
      SignedJWT)
    (com.nimbusds.jwt.proc
      DefaultJWTClaimsVerifier
      DefaultJWTProcessor)
    (java.net
      URI)))


(defn parse
  "The signed JWT that a text holds, or nil when it holds none. It is not checked yet."
  [^String token]
  ;; The library throws more than it says it does, for odd input.
  (try (SignedJWT/parse token)
       (catch Exception _ nil)))


(defn keys-at
  "The public keys of a provider, from the `jwks_uri` of its discovery document. They are
  kept, and asked for again when a token names one that is not among them."
  [jwks-uri]
  (-> (JWKSourceBuilder/create (.toURL (URI. jwks-uri)) (DefaultResourceRetriever. 5000 5000 100000))
      (.build)))


(defn- processor
  [{:keys [issuer resource]} ^JWKSource public-keys]
  (doto (DefaultJWTProcessor.)
    ;; With a public key only: never `none`, nor a shared secret.
    (.setJWSKeySelector (JWSVerificationKeySelector. JWSAlgorithm$Family/SIGNATURE public-keys))
    ;; Some providers write JWT or nothing where the standard has at+jwt.
    (.setJWSTypeVerifier (DefaultJOSEObjectTypeVerifier.
                           (into-array JOSEObjectType [(JOSEObjectType. "at+jwt") (JOSEObjectType. "application/at+jwt")
                                                       JOSEObjectType/JWT nil])))
    (.setJWTClaimsSetVerifier (DefaultJWTClaimsVerifier.
                                ^String resource
                                (-> (JWTClaimsSet$Builder.) (.issuer issuer) (.build))
                                #{"sub" "exp"}))))


(defn- scopes
  "The standard has a text in `scope`. Some providers have a list in `scp`."
  [^JWTClaimsSet claims]
  (let [value (or (.getClaim claims "scope") (.getClaim claims "scp"))]
    (cond
      (string? value)            (set (string/split value #" "))
      (instance? Iterable value) (set value)
      :else                      #{})))


(defn- client
  "The standard has the id of the program in `client_id`. Some providers have it in `azp`.
  An empty text when it is in neither."
  [^JWTClaimsSet claims]
  (str (or (.getClaim claims "client_id") (.getClaim claims "azp"))))


(defn- refused
  "Says in the log why, since whoever sent the token only learns that it is not valid."
  [^Exception ex]
  (log/info "An access token of the OIDC provider was refused." {:reason (ex-message ex)}))


(defn reader
  "A function that takes a token from `parse` and returns the `:issuer` and `:subject` that it is for,
  with what it allows as `:access`, which is `:read` or `:write`, and the program that has it as
  `:client`. It returns nil for a
  token that is not valid, that is for something other than `resource`, or that allows
  neither. It throws `:oidc/unanswered` when the keys of the provider cannot be read."
  [{:keys [issuer] :as oidc-config} public-keys]
  (let [processor  (processor oidc-config public-keys)
        silent?    (atom false)
        unanswered (fn [ex]
                     (reset! silent? true)
                     (log/warn "The keys of the OIDC provider could not be read." {:reason (ex-message ex)})
                     (throw (ex-info "The OIDC provider did not answer" {:type :oidc/unanswered} ex)))]
    (fn [^SignedJWT token]
      (try
        (let [claims  (.process ^DefaultJWTProcessor processor token nil)
              allowed (scopes claims)]
          (reset! silent? false)
          (when-some [access (cond (allowed "write") :write (allowed "read") :read)]
            {:issuer issuer :subject (.getSubject claims) :access access :client (client claims)}))
        ;; The keys are not asked for again so soon: because the provider was silent, or
        ;; after too many tokens with a key that it does not have.
        (catch RateLimitReachedException ex
          (if @silent? (unanswered ex) (refused ex)))
        (catch KeySourceException ex (unanswered ex))
        (catch BadJOSEException ex (refused ex))
        (catch JOSEException ex (refused ex))))))
