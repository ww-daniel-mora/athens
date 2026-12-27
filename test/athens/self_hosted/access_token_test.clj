(ns athens.self-hosted.access-token-test
  (:require
    [athens.self-hosted.access-token :as sut]
    [clojure.test :refer [deftest is testing]])
  (:import
    (com.nimbusds.jose
      JOSEObjectType
      JWSAlgorithm
      JWSHeader$Builder)
    (com.nimbusds.jose.crypto
      MACSigner
      RSASSASigner)
    (com.nimbusds.jose.jwk
      JWKSet
      RSAKey)
    (com.nimbusds.jose.jwk.gen
      RSAKeyGenerator)
    (com.nimbusds.jose.jwk.source
      ImmutableJWKSet)
    (com.nimbusds.jwt
      JWTClaimsSet$Builder
      PlainJWT
      SignedJWT)
    (java.util
      Date)))


(def ^:private provider-key
  (delay (-> (RSAKeyGenerator. 2048) (.keyID "k") (.generate))))


(def ^:private athens
  {:issuer "https://idp.example.com" :resource "https://athens.example.com/mcp"})


(defn- claims
  [changes]
  (let [now    (System/currentTimeMillis)
        values (merge {"iss" (:issuer athens) "aud" [(:resource athens)] "sub" "ann" "scope" "read"
                       "exp" (Date. (+ now 600000))}
                      changes)]
    (.build ^JWTClaimsSet$Builder
     (reduce (fn [^JWTClaimsSet$Builder builder [k v]] (cond-> builder (some? v) (.claim k v)))
             (JWTClaimsSet$Builder.)
             values))))


(defn- token
  ([changes]
   (token changes @provider-key "at+jwt"))
  ([changes ^RSAKey signing-key type]
   (let [header (-> (JWSHeader$Builder. JWSAlgorithm/RS256) (.keyID "k") (.type (some-> type JOSEObjectType.)) (.build))]
     (.serialize (doto (SignedJWT. header (claims changes))
                   (.sign (RSASSASigner. signing-key)))))))


(defn- accessed
  [token]
  ((sut/reader athens (ImmutableJWKSet. (JWKSet. (.toPublicJWK ^RSAKey @provider-key)))) token))


(deftest a-token-of-the-provider-says-who-and-what
  (is (= {:issuer "https://idp.example.com" :subject "ann" :access :read} (accessed (token {}))))
  (testing "however the provider writes the scopes"
    (doseq [[access changes] {:write {"scope" "openid read write"}
                              :read  {"scope" nil "scp" ["openid" "read"]}}]
      (is (= access (:access (accessed (token changes)))))))
  (testing "and the type"
    (is (accessed (token {} @provider-key "JWT")))
    (is (accessed (token {} @provider-key nil)))))


(deftest any-other-token-is-refused
  (doseq [[what changes] {"for something else"      {"aud" ["https://other.example.com"]}
                          "for nothing in particular" {"aud" nil}
                          "of another provider"     {"iss" "https://evil.example.com"}
                          "too old"                 {"exp" (Date. (- (System/currentTimeMillis) 120000))}
                          "without an end"          {"exp" nil}
                          "for nobody"              {"sub" nil}
                          "without a scope of ours" {"scope" "openid readwrite"}
                          "without any scope"       {"scope" nil}}]
    (is (nil? (accessed (token changes))) what))
  (testing "signed by someone else"
    (is (nil? (accessed (token {} (-> (RSAKeyGenerator. 2048) (.keyID "k") (.generate)) "at+jwt")))))
  (testing "not signed"
    (is (nil? (accessed (.serialize (PlainJWT. (claims {})))))))
  (testing "signed with the public key as if it were a secret"
    (let [public-key (.getEncoded (.toPublicKey ^RSAKey @provider-key))]
      (is (nil? (accessed (.serialize (doto (SignedJWT. (-> (JWSHeader$Builder. JWSAlgorithm/HS256) (.keyID "k") (.build)) (claims {}))
                                        (.sign (MACSigner. public-key)))))))))
  (testing "of another kind"
    (is (nil? (accessed (token {} @provider-key "logout+jwt")))))
  (testing "no JWT at all"
    (is (nil? (accessed "athens_pat_x")))))


(deftest keys-that-cannot-be-read-are-no-answer
  (is (= :oidc/unanswered
         (try ((sut/reader athens (sut/keys-at "http://localhost:1/jwks.json")) (token {}))
              (catch clojure.lang.ExceptionInfo ex (:type (ex-data ex)))))))
