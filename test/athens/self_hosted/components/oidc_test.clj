(ns athens.self-hosted.components.oidc-test
  (:require
    [athens.self-hosted.components.oidc :as sut]
    [clojure.data.json :as json]
    [clojure.test :refer [deftest is testing]]
    [com.stuartsierra.component :as component]
    [org.httpkit.server :as http])
  (:import
    (com.nimbusds.jose
      JWSAlgorithm
      JWSHeader$Builder)
    (com.nimbusds.jose.crypto
      RSASSASigner)
    (com.nimbusds.jose.jwk
      JWKSet
      RSAKey)
    (com.nimbusds.jose.jwk.gen
      RSAKeyGenerator)
    (com.nimbusds.jwt
      JWTClaimsSet$Builder
      SignedJWT)
    (java.util
      Date)))


(def endpoints
  {:authorization-endpoint "https://issuer.example/authorize"
   :token-endpoint         "https://issuer.example/token"})


(deftest oidc-profile-contract
  (testing "uses discovery endpoints, stable Athens routes, safe defaults, and PKCE"
    (is (= {:authorize-uri    "https://issuer.example/authorize"
            :access-token-uri "https://issuer.example/token"
            :client-id        "athens-client"
            :client-secret    "secret"
            :scopes           ["openid" "email" "profile"]
            :launch-uri       "/oidc/login"
            :redirect-uri     "/oidc/callback"
            :landing-uri      "/oidc/complete"
            :pkce?            true}
           (#'sut/build-profile {:client-id "athens-client"
                                 :client-secret "secret"}
                                endpoints))))

  (testing "preserves explicitly configured provider scopes"
    (is (= ["openid" "groups"]
           (:scopes (#'sut/build-profile {:client-id "athens-client"
                                          :client-secret "secret"
                                          :scopes ["openid" "groups"]}
                                         endpoints))))))


(deftest who-says-what-groups-there-are
  (let [source (fn [config] (sut/group-source {:config config}))]
    (doseq [[claim used] [["groups" :sign-in] ["roles" :sign-in] [nil nil] ["" nil] [" " nil]]]
      (is (= used (source {:oidc {:groups-claim claim}})) (pr-str claim)))
    (is (nil? (source {})))
    (testing "is the directory when there is one, also when the provider names groups"
      (is (= :directory (source {:scim {:token "t"}})))
      (is (= :directory (source {:scim {:token "t"} :oidc {:groups-claim "groups"}}))))
    (testing "is not a directory without a token"
      (doseq [token [nil "" " "]]
        (is (nil? (source {:scim {:token token}})))
        (is (= :sign-in (source {:scim {:token token} :oidc {:groups-claim "groups"}})))))
    (testing "is a directory that Athens reads, when it has an address"
      (is (= :directory (source {:ldap {:url "ldap://localhost"} :oidc {:groups-claim "groups"}})))
      (is (nil? (source {:ldap {:url " " :minutes 5}}))))))


(deftest there-is-one-directory
  (let [directory #(sut/directory {:config %})]
    (is (= [:scim :ldap nil] (map directory [{:scim {:token "t"} :ldap {:url nil}} {:scim {:token nil} :ldap {:url "ldap://localhost"}} {}])))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Only one of :scim and :ldap"
          (directory {:scim {:token "t"} :ldap {:url "ldap://localhost"}})))))


(defn- started
  [config]
  (component/start (assoc (sut/new-oidc) :config {:config config})))


(defn- signed-token
  [^RSAKey signing-key issuer resource]
  (let [claims (-> (JWTClaimsSet$Builder.)
                   (.issuer issuer)
                   (.audience ^String resource)
                   (.subject "ann")
                   (.claim "scope" "read")
                   (.expirationTime (Date. (+ (System/currentTimeMillis) 600000)))
                   (.build))]
    (.serialize (doto (SignedJWT. (-> (JWSHeader$Builder. JWSAlgorithm/RS256) (.keyID "k") (.build)) claims)
                  (.sign (RSASSASigner. signing-key))))))


(deftest without-a-provider-there-is-nothing-to-ask
  (is (= [nil nil nil] ((juxt :provider :who-signed-in :read-access-token) (started {})))))


(deftest what-athens-gets-of-the-configured-provider
  (let [signing-key (-> (RSAKeyGenerator. 2048) (.keyID "k") (.generate))
        asked       (atom 0)
        address     (atom nil)
        server      (http/run-server
                      (fn [{:keys [uri]}]
                        (swap! asked inc)
                        {:status 200
                         :body   (case uri
                                   "/keys" (str (JWKSet. (.toPublicJWK ^RSAKey signing-key)))
                                   "/who"  (json/write-str {:sub "ann"})
                                   (json/write-str {:authorization_endpoint "https://issuer.example/authorize"
                                                    :token_endpoint         "https://issuer.example/token"
                                                    :userinfo_endpoint      (str @address "/who")
                                                    :jwks_uri               (str @address "/keys")}))})
                      {:port 0 :legacy-return-value? false :ip "127.0.0.1"})
        _           (reset! address (str "http://127.0.0.1:" (http/server-port server)))
        config      {:issuer @address :resource "https://athens.example.com/mcp" :client-id "athens-client" :client-secret "secret"}]
    (try
      (let [{:keys [provider who-signed-in read-access-token] :as oidc} (started {:oidc config})]
        (testing "starting does not ask"
          (is (zero? @asked)))
        (testing "the profile for the ring library"
          (is (= ["https://issuer.example/authorize" "https://issuer.example/token" "athens-client"]
                 ((juxt :authorize-uri :access-token-uri :client-id) (:profile (provider))))))
        (testing "who signed in"
          (is (= "ann" (:subject (who-signed-in "t" nil)))))
        (testing "what a token is for"
          (is (= {:issuer @address :subject "ann" :access :read :client ""}
                 (read-access-token (signed-token signing-key @address (:resource config))))))
        (testing "nothing after stopping"
          (is (= [nil nil nil] ((juxt :provider :who-signed-in :read-access-token) (component/stop oidc))))))
      (testing "no reading of tokens without a resource"
        (let [oidc (started {:oidc (dissoc config :resource)})]
          (is (nil? (:read-access-token oidc)))
          (is (some? (:who-signed-in oidc)))))
      (finally
        (http/server-stop! server))))
  (testing "no profile while the provider does not answer"
    (is (nil? ((:provider (started {:oidc {:issuer "http://127.0.0.1:1"}})))))))
