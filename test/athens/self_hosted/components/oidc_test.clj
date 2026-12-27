(ns athens.self-hosted.components.oidc-test
  (:require
    [athens.self-hosted.components.oidc :as sut]
    [clojure.test :refer [deftest is testing]]
    [com.stuartsierra.component :as component]))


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
