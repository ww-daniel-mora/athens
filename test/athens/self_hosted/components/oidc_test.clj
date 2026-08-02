(ns athens.self-hosted.components.oidc-test
  (:require
    [athens.self-hosted.components.oidc :as sut]
    [clojure.test :refer [deftest is testing]]))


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
