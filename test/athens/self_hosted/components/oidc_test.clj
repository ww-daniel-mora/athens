(ns athens.self-hosted.components.oidc-test
  (:require
    [athens.self-hosted.access-token-test :as access-token-test]
    [athens.self-hosted.components.oidc :as sut]
    [clojure.test :refer [deftest is testing]]
    [com.stuartsierra.component :as component]
    [org.httpkit.server :as http])
  (:import
    (com.nimbusds.jose.jwk.gen
      RSAKeyGenerator)))


(def discovery
  {:authorization_endpoint "https://issuer.example/authorize"
   :token_endpoint         "https://issuer.example/token"})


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
                                discovery))))

  (testing "preserves explicitly configured provider scopes"
    (is (= ["openid" "groups"]
           (:scopes (#'sut/build-profile {:client-id "athens-client"
                                          :client-secret "secret"
                                          :scopes ["openid" "groups"]}
                                         discovery))))))


(deftest the-provider-is-asked-until-it-answers
  (let [answers  (atom [nil discovery])
        provider (fn [config] (:provider (component/start (assoc (sut/new-oidc) :config {:config config}))))]
    (is (nil? (provider {})))
    (with-redefs [sut/fetch-discovery (fn [_]
                                        (let [[answer & others] @answers]
                                          (reset! answers others)
                                          answer))]
      (let [find-provider (provider {:oidc {:issuer "https://issuer.example"}})]
        (testing "starting does not ask"
          (is (= 2 (count @answers))))
        (is (nil? (find-provider)))
        (is (= "https://issuer.example/authorize" (get-in (find-provider) [:profile :authorize-uri])))
        (testing "and not again after that"
          (is (find-provider)))))))


(deftest tokens-of-the-provider-are-read-when-they-are-for-athens
  (let [asked  (atom 0)
        server (http/run-server (fn [_] (swap! asked inc) {:status 200 :body (access-token-test/provider-keys)})
                                {:port 0 :legacy-return-value? false})
        keys   {:jwks_uri (str "http://localhost:" (http/server-port server) "/jwks.json")}
        read   (fn [config] (:read-access-token (component/start (assoc (sut/new-oidc) :config {:config {:oidc config}}))))
        token  (access-token-test/token {})]
    (try
      (testing "not without a resource"
        (is (nil? (read (dissoc access-token-test/athens :resource)))))
      (testing "while the provider is silent, only a JWT is a reason to ask it"
        (with-redefs [sut/fetch-discovery (constantly nil)]
          (is (nil? ((read access-token-test/athens) "athens_pat_x")))
          (is (= :oidc/unanswered (try ((read access-token-test/athens) token)
                                       (catch clojure.lang.ExceptionInfo ex (:type (ex-data ex))))))))
      (with-redefs [sut/fetch-discovery (constantly keys)]
        (let [read (read access-token-test/athens)]
          (is (= :read (:access (read token))))
          (testing "unknown keys do not make Athens ask again and again, nor stop those who are known"
            (dotimes [n 5]
              (is (nil? (read (access-token-test/token {} (-> (RSAKeyGenerator. 2048) (.keyID (str n)) (.generate)) "at+jwt")))))
            (is (> 4 @asked))
            (is (read token)))))
      (finally
        (http/server-stop! server)))))
