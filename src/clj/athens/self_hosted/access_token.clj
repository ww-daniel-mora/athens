(ns athens.self-hosted.access-token
  "Checks the access tokens that an OIDC provider gives to programs for Athens: JWTs as
  RFC 9068 describes them. Athens gives out none of these."
  (:require
    [clojure.string :as string])
  (:import
    (com.nimbusds.jose
      JOSEException
      JOSEObjectType
      JWSAlgorithm$Family
      KeySourceException)
    (com.nimbusds.jose.jwk.source
      JWKSource
      JWKSourceBuilder)
    (com.nimbusds.jose.proc
      BadJOSEException
      DefaultJOSEObjectTypeVerifier
      JWSVerificationKeySelector)
    (com.nimbusds.jose.util
      DefaultResourceRetriever)
    (com.nimbusds.jwt
      JWTClaimsSet
      JWTClaimsSet$Builder)
    (com.nimbusds.jwt.proc
      DefaultJWTClaimsVerifier
      DefaultJWTProcessor)
    (java.net
      URI)
    (java.text
      ParseException)))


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
                           (into-array JOSEObjectType [(JOSEObjectType. "at+jwt") JOSEObjectType/JWT nil])))
    (.setJWTClaimsSetVerifier (DefaultJWTClaimsVerifier.
                                ^String resource
                                (-> (JWTClaimsSet$Builder.) (.issuer issuer) (.build))
                                #{"sub" "exp"}))))


(defn- scopes
  "The standard has a text in `scope`. Some providers have a list in `scp`."
  [^JWTClaimsSet claims]
  (let [value (or (.getClaim claims "scope") (.getClaim claims "scp"))]
    (set (if (string? value) (string/split value #" ") value))))


(defn reader
  "A function that takes a token and returns the `:issuer` and `:subject` that it is for,
  with what it allows as `:access`, which is `:read` or `:write`. It returns nil for a
  token that is not valid, that is for something other than `resource`, or that allows
  neither. It throws `:oidc/unanswered` when the keys of the provider cannot be read."
  [{:keys [issuer] :as oidc-config} public-keys]
  (let [processor (processor oidc-config public-keys)]
    (fn [^String token]
      (try
        (let [claims  (.process ^DefaultJWTProcessor processor token nil)
              allowed (scopes claims)]
          (when-some [access (cond (allowed "write") :write (allowed "read") :read)]
            {:issuer issuer :subject (.getSubject claims) :access access}))
        (catch KeySourceException ex
          (throw (ex-info "The OIDC provider did not answer" {:type :oidc/unanswered} ex)))
        (catch ParseException _ nil)
        (catch BadJOSEException _ nil)
        (catch JOSEException _ nil)))))
