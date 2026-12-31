(ns athens.lib.oidc.impl.access-token-test
  (:require
    [athens.lib.oidc.impl.access-token :as sut]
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


(def athens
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


(defn token
  "A token for `athens`, signed by the provider unless told otherwise."
  ([changes]
   (token changes @provider-key "at+jwt"))
  ([changes ^RSAKey signing-key type]
   (let [header (-> (JWSHeader$Builder. JWSAlgorithm/RS256) (.keyID (.getKeyID signing-key)) (.type (some-> type JOSEObjectType.)) (.build))]
     (.serialize (doto (SignedJWT. header (claims changes))
                   (.sign (RSASSASigner. signing-key)))))))


(defn- accessed
  [token]
  (some-> (sut/parse token)
          ((sut/reader athens (ImmutableJWKSet. (JWKSet. (.toPublicJWK ^RSAKey @provider-key)))))))


(deftest a-token-of-the-provider-says-who-and-what
  (is (= {:issuer "https://idp.example.com" :subject "ann" :access :read :client ""} (accessed (token {}))))
  (testing "with the program that has it, however the provider writes that"
    (is (= ["app" "app" "app"] (map #(:client (accessed (token %))) [{"client_id" "app"} {"azp" "app"} {"client_id" "app" "azp" "other"}]))))
  (testing "however the provider writes the scopes"
    (doseq [[access changes] {:write {"scope" "openid read write"}
                              :read  {"scope" nil "scp" ["openid" "read"]}}]
      (is (= access (:access (accessed (token changes)))))))
  (testing "and the type"
    (doseq [type ["application/at+jwt" "JWT" nil]]
      (is (accessed (token {} @provider-key type)) type)))
  (testing "also when it is for more than Athens"
    (is (accessed (token {"aud" ["https://other.example.com" (:resource athens)]})))))


(deftest any-other-token-is-refused
  (doseq [[what changes] {"for something else"      {"aud" ["https://other.example.com"]}
                          "for nothing in particular" {"aud" nil}
                          "of another provider"     {"iss" "https://evil.example.com"}
                          "too old"                 {"exp" (Date. (- (System/currentTimeMillis) 120000))}
                          "without an end"          {"exp" nil}
                          "for nobody"              {"sub" nil}
                          "without a scope of ours" {"scope" "openid readwrite"}
                          "not valid yet"           {"nbf" (Date. (+ (System/currentTimeMillis) 120000))}
                          "without any scope"       {"scope" nil}
                          "with a scope that is no text" {"scope" 5}}]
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
    (is (nil? (accessed "athens_pat_x")))
    ;; Its header is the JSON `null`.
    (is (nil? (accessed "bnVsbA.e30.AA")))))


(deftest keys-that-cannot-be-read-are-no-answer
  (is (= :oidc/unanswered
         (try ((sut/reader athens (sut/keys-at "http://localhost:1/jwks.json")) (sut/parse (token {})))
              (catch clojure.lang.ExceptionInfo ex (:type (ex-data ex)))))))
