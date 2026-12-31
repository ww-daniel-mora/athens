(ns athens.lib.oidc.core-test
  (:require
    [athens.lib.oidc.core :as oidc]
    [clojure.data.json :as json]
    [clojure.string :as string]
    [clojure.test :refer [deftest is testing]]
    [clojure.tools.logging.test :as log-test]
    [org.httpkit.server :as http])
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
    (com.nimbusds.jwt
      JWTClaimsSet$Builder
      PlainJWT
      SignedJWT)
    (java.util
      Date)))


(defn- new-key
  [id]
  (-> (RSAKeyGenerator. 2048) (.keyID id) (.generate)))


(def ^:private provider-key
  (delay (new-key "k")))


(def ^:private resource "https://athens.example.com/mcp")


(defn- with-server
  "Calls `f` with a provider that runs here. `:address` is its issuer, `:asked` the
  requests it got, and `:answers` what it says at each path. An answer is
  a body, or a whole response. A path without one gets a 503."
  [f]
  (let [asked   (atom [])
        answers (atom {})
        server  (http/run-server (fn [{:keys [uri headers]}]
                                   (swap! asked conj [uri (get headers "authorization")])
                                   (let [answer (get @answers uri {:status 503 :body "no"})]
                                     (if (map? answer) answer {:status 200 :body answer})))
                                 {:port 0 :legacy-return-value? false :ip "127.0.0.1"})
        address (str "http://127.0.0.1:" (http/server-port server))]
    (reset! answers {"/.well-known/openid-configuration"
                     (json/write-str {:authorization_endpoint (str address "/authorize")
                                      :token_endpoint         (str address "/token")
                                      :userinfo_endpoint      (str address "/who")
                                      :jwks_uri               (str address "/keys")})
                     "/keys" (str (JWKSet. (.toPublicJWK ^RSAKey @provider-key)))})
    (try
      (f {:address address :asked asked :answers answers
          :provider (oidc/provider {:issuer address :resource resource})})
      (finally
        @(http/server-stop! server)))))


(defn- paths
  [asked]
  (map first @asked))


(defn- claims
  [issuer changes]
  (let [values (merge {"iss" issuer "aud" [resource] "sub" "ann" "scope" "read"
                       "exp" (Date. (+ (System/currentTimeMillis) 600000))}
                      changes)]
    (.build ^JWTClaimsSet$Builder
     (reduce (fn [^JWTClaimsSet$Builder builder [k v]] (cond-> builder (some? v) (.claim k v)))
             (JWTClaimsSet$Builder.)
             values))))


(defn- token
  "A token for Athens, signed by the provider unless told otherwise."
  ([issuer changes]
   (token issuer changes @provider-key "at+jwt"))
  ([issuer changes ^RSAKey signing-key type]
   (let [header (-> (JWSHeader$Builder. JWSAlgorithm/RS256) (.keyID (.getKeyID signing-key)) (.type (some-> type JOSEObjectType.)) (.build))]
     (.serialize (doto (SignedJWT. header (claims issuer changes))
                   (.sign (RSASSASigner. signing-key)))))))


(defn- thrown-type
  [f]
  (try (f) :nothing
       (catch clojure.lang.ExceptionInfo ex (:type (ex-data ex)))))


(deftest a-provider
  (with-server
    (fn [{:keys [provider address asked answers]}]
      (testing "is asked nothing when it is made"
        (is (empty? @asked)))
      (testing "is asked again while it does not answer"
        (let [discovery (get @answers "/.well-known/openid-configuration")]
          (swap! answers dissoc "/.well-known/openid-configuration")
          (is (nil? (oidc/endpoints provider)))
          (is (nil? (oidc/endpoints provider)))
          (is (= 2 (count @asked)))
          (swap! answers assoc "/.well-known/openid-configuration" discovery)))
      (testing "says where to send someone to sign in"
        (is (= {:authorization-endpoint (str address "/authorize")
                :token-endpoint         (str address "/token")}
               (oidc/endpoints provider))))
      (testing "is not asked again once it answered"
        (reset! answers {})
        (is (some? (oidc/endpoints provider)))
        (is (= 3 (count @asked))))))
  (testing "whose answer cannot be read has not answered"
    (with-server
      (fn [{:keys [provider address answers]}]
        (let [discovery (get @answers "/.well-known/openid-configuration")]
          (doseq [answer ["<html>" "" "null" "[]" {:status 404 :body discovery}]]
            (swap! answers assoc "/.well-known/openid-configuration" answer)
            (is (nil? (oidc/endpoints provider)) (pr-str answer))
            (is (= :oidc/unanswered (thrown-type #(oidc/read-access-token provider (token address {})))) (pr-str answer)))
          (swap! answers assoc "/.well-known/openid-configuration" discovery)
          (is (some? (oidc/endpoints provider)))))))
  (testing "that cannot be reached has no endpoints"
    (is (nil? (oidc/endpoints (oidc/provider {:issuer "http://127.0.0.1:1"}))))))


(defn- signed-in
  "What `who-signed-in` returns when the provider says this."
  [userinfo]
  (with-server
    (fn [{:keys [provider answers]}]
      (swap! answers assoc "/who" (json/write-str userinfo))
      (oidc/who-signed-in provider "the-access-token" nil))))


(deftest who-just-signed-in
  (with-server
    (fn [{:keys [provider asked answers]}]
      (swap! answers assoc "/who" (json/write-str {:sub "subject-1" :email "ann@example.com" :email_verified true :name "Ann" :extra "x"}))
      (testing "is what the provider says, under names of the library"
        (is (= {:subject "subject-1" :email "ann@example.com" :email-verified? true :name "Ann" :external-id "subject-1"}
               (oidc/who-signed-in provider "the-access-token" nil))))
      (testing "is asked with the access token"
        (is (= ["/who" "Bearer the-access-token"] (last @asked))))))
  (testing "says their groups only for a provider that has a claim for them"
    (with-server
      (fn [{:keys [address answers]}]
        (let [groups (fn [claim value]
                       (swap! answers assoc "/who" (json/write-str {:sub "subject-1" :groups value "https://a/b" ["c"]}))
                       (:groups (oidc/who-signed-in (oidc/provider {:issuer address :groups-claim claim}) "t" nil) :none))]
          (is (= :none (groups nil ["dnd"])))
          (is (= ["dnd" "family"] (groups "groups" ["dnd" "family"])))
          (is (= ["c"] (groups "https://a/b" ["dnd"])))
          (is (= ["dnd"] (groups "groups" "dnd")))
          (is (= ["dnd"] (groups "groups" ["dnd" 1 nil {"a" 1}])))
          (doseq [nothing [nil [] 7 {"dnd" true}]]
            (is (= [] (groups "groups" nothing)) (pr-str nothing)))
          (is (= [] (groups "roles" ["dnd"])) "a provider that does not say has none")))))
  (testing "has a verified email only when the provider says true"
    (doseq [value ["true" false nil 1 "yes"]]
      (is (false? (:email-verified? (signed-in {:sub "subject-1" :email_verified value}))) (pr-str value))))
  (testing "is nil when the provider does not say"
    (doseq [userinfo [nil {} {:email "ann@example.com" :email_verified true :name "Ann"}]]
      (is (nil? (signed-in userinfo)) (pr-str userinfo)))
    (with-server
      (fn [{:keys [provider answers]}]
        (doseq [answer ["<html>" "" {:status 401 :body (json/write-str {:sub "subject-1"})}]]
          (swap! answers assoc "/who" answer)
          (is (nil? (oidc/who-signed-in provider "the-access-token" nil)) (pr-str answer)))))
    (with-server
      (fn [{:keys [provider]}]
        (is (nil? (oidc/who-signed-in provider "the-access-token" nil)))))
    (with-server
      (fn [{:keys [provider answers]}]
        (swap! answers assoc "/.well-known/openid-configuration" "{}")
        (is (nil? (oidc/who-signed-in provider "the-access-token" nil)))))
    (is (nil? (oidc/who-signed-in (oidc/provider {:issuer "http://127.0.0.1:1"}) "the-access-token" nil)))))


(deftest the-id-in-the-directory-of-the-provider
  (with-server
    (fn [{:keys [address answers]}]
      (swap! answers assoc "/who" (json/write-str {:sub "ann" :oid "of userinfo"}))
      (let [found (fn [claim id-token]
                    (let [found (oidc/who-signed-in (oidc/provider {:issuer address :id-claim claim}) "t" id-token)]
                      (is (= "ann" (:subject found)))
                      (:external-id found)))]
        (testing "is the subject, unless the provider has a claim for it"
          (is (= "ann" (found nil (token address {"oid" "o-1"})))))
        (testing "is what the ID token says under that claim"
          (is (= "o-1" (found "oid" (token address {"oid" "o-1"})))))
        (testing "is nil when the ID token does not say, is about someone else, or is none"
          (doseq [id-token [(token address {})
                            (token address {"oid" 7})
                            (token address {"oid" "o-1" "sub" "bob"})
                            (token address {"oid" "o-1" "sub" nil})
                            "no.token.this" "" nil]]
            (is (nil? (found "oid" id-token)) (pr-str id-token))))))))


(deftest an-access-token-of-the-provider
  (with-server
    (fn [{:keys [provider address]}]
      (let [accessed #(oidc/read-access-token provider %)]
        (testing "says who it is for and what it allows"
          (is (= {:issuer address :subject "ann" :access :read :client ""} (accessed (token address {})))))
        (testing "however the provider writes the scopes"
          (doseq [[access changes] {:write {"scope" "openid read write"}
                                    :read  {"scope" nil "scp" ["openid" "read"]}}]
            (is (= access (:access (accessed (token address changes)))))))
        (testing "and the type"
          (doseq [type ["at+jwt" "application/at+jwt" "JWT" nil]]
            (is (accessed (token address {} @provider-key type)) type)))
        (testing "also when it is for more than Athens"
          (is (accessed (token address {"aud" ["https://other.example.com" resource]}))))))))


(deftest any-other-token
  (with-server
    (fn [{:keys [provider address]}]
      (let [accessed #(oidc/read-access-token provider %)]
        (testing "is refused for what it says"
          (doseq [[what changes] {"for something else"           {"aud" ["https://other.example.com"]}
                                  "for nothing in particular"    {"aud" nil}
                                  "of another provider"          {"iss" "https://evil.example.com"}
                                  "too old"                      {"exp" (Date. (- (System/currentTimeMillis) 120000))}
                                  "without an end"               {"exp" nil}
                                  "for nobody"                   {"sub" nil}
                                  "without a scope of ours"      {"scope" "openid readwrite read:all write:other"}
                                  "not valid yet"                {"nbf" (Date. (+ (System/currentTimeMillis) 120000))}
                                  "without any scope"            {"scope" nil}
                                  "with a scope that is no text" {"scope" 5}}]
            (is (nil? (accessed (token address changes))) what)))
        (testing "is refused when someone else signed it"
          (is (nil? (accessed (token address {} (new-key "k") "at+jwt")))))
        (testing "is refused when nobody signed it"
          (is (nil? (accessed (.serialize (PlainJWT. (claims address {})))))))
        (testing "is refused when the public key signed it as a secret"
          (let [public-key (.getEncoded (.toPublicKey ^RSAKey @provider-key))]
            (is (nil? (accessed (.serialize (doto (SignedJWT. (-> (JWSHeader$Builder. JWSAlgorithm/HS256) (.keyID "k") (.build)) (claims address {}))
                                              (.sign (MACSigner. public-key)))))))))
        (testing "is refused when it is of another kind"
          (is (nil? (accessed (token address {} @provider-key "logout+jwt")))))
        (testing "is refused when it is no JWT"
          (is (nil? (accessed "athens_pat_x")))
          ;; Its header is the JSON `null`.
          (is (nil? (accessed "bnVsbA.e30.AA")))
          (is (nil? (accessed nil))))))))


(deftest a-provider-without-a-resource
  (with-server
    (fn [{:keys [address asked]}]
      (testing "finds no token valid, not even one for nothing in particular"
        (let [provider (oidc/provider {:issuer address})]
          (is (nil? (oidc/read-access-token provider (token address {}))))
          (is (nil? (oidc/read-access-token provider (token address {"aud" nil}))))
          (is (empty? @asked)))))))


(deftest reading-tokens-asks-the-provider
  (with-server
    (fn [{:keys [provider asked]}]
      (testing "not for a token that is no JWT"
        (oidc/read-access-token provider "athens_pat_x")
        (is (empty? @asked)))))
  (with-server
    (fn [{:keys [provider address asked]}]
      (testing "once for its description and its keys"
        (dotimes [_ 3]
          (is (oidc/read-access-token provider (token address {}))))
        (is (= ["/.well-known/openid-configuration" "/keys"] (paths asked))))
      (testing "not again and again for unknown keys, and known ones still count"
        (dotimes [n 5]
          (is (nil? (oidc/read-access-token provider (token address {} (new-key (str n)) "at+jwt")))))
        (is (> 4 (count (filter #{"/keys"} (paths asked)))))
        (is (oidc/read-access-token provider (token address {})))))))


(deftest a-provider-that-does-not-answer
  (with-server
    (fn [{:keys [provider address answers]}]
      (let [discovery (get @answers "/.well-known/openid-configuration")
            keys      (get @answers "/keys")
            read      #(oidc/read-access-token provider (token address {}))]
        (reset! answers {})
        (testing "does not matter for a token that is no JWT"
          (is (nil? (oidc/read-access-token provider "athens_pat_x"))))
        (testing "makes reading a JWT throw while it has no description"
          (is (= :oidc/unanswered (thrown-type read))))
        (testing "makes reading a JWT throw while it has no keys"
          (reset! answers {"/.well-known/openid-configuration" discovery})
          (is (= :oidc/unanswered (thrown-type read))))
        (testing "is asked again, and the token is read when it answers"
          (swap! answers assoc "/keys" keys)
          (Thread/sleep 100)
          (is (= :read (:access (read)))))))))


(deftest keys-that-stay-away
  (with-server
    (fn [{:keys [provider address answers asked]}]
      (swap! answers dissoc "/keys")
      (testing "are no refusal, also when they are not asked for each time"
        (dotimes [_ 5]
          (is (= :oidc/unanswered (thrown-type #(oidc/read-access-token provider (token address {}))))))
        (is (> 5 (count (filter #{"/keys"} (paths asked)))))))))


(deftest a-refusal
  (with-server
    (fn [{:keys [provider address]}]
      (testing "is logged with its reason and without the token"
        (let [refused (token address {"aud" ["https://other.example.com"]})]
          (log-test/with-log
            (is (nil? (oidc/read-access-token provider refused)))
            (let [[{:keys [level message]} & others] (log-test/the-log)]
              (is (empty? others))
              (is (= :info level))
              (is (string/includes? message "was refused"))
              (is (string/includes? message "aud"))
              (doseq [part (string/split refused #"\.")]
                (is (not (string/includes? message part))))))))))
  (testing "for want of an answer is logged without the token too"
    (with-server
      (fn [{:keys [provider address answers]}]
        (let [discovery (get @answers "/.well-known/openid-configuration")
              unread    (token address {})]
          (log-test/with-log
            (doseq [said [{} {"/.well-known/openid-configuration" discovery}]]
              (reset! answers said)
              (is (= :oidc/unanswered (thrown-type #(oidc/read-access-token provider unread)))))
            (is (<= 2 (count (log-test/the-log))))
            (doseq [{:keys [message]} (log-test/the-log)
                    part              (string/split unread #"\.")]
              (is (not (string/includes? message part))))))))))
