(ns athens.self-hosted.web.auth-test
  (:require
    [athens.self-hosted.auth                      :as auth]
    [athens.self-hosted.secure-store              :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.auth                  :as web.auth]
    [clojure.test                                  :refer [deftest is testing]]))


(defn- request!
  [store config method path body-params]
  ((web.auth/make-routes store config)
   {:request-method method :uri path :body-params body-params}))


(deftest bootstrap-requires-token-and-closes-after-first-account
  (helpers/with-store
    (fn [store]
      (let [config (assoc-in (helpers/test-config (:database-path store))
                             [:config :bootstrap-token]
                             "pinned-secret")
            body   {:email "admin@example.com"
                    :password "a sufficiently long password"
                    :display-name "Admin"}]
        (testing "missing and process-random tokens do not create an account"
          (is (= 403 (:status (request! store config :post "/auth/bootstrap" body))))
          (is (= 403 (:status (request! store config :post "/auth/bootstrap"
                                       (assoc body :bootstrap-token auth/bootstrap-token)))))
          (is (false? (secure-store/any-accounts? store))))
        (testing "the configured token succeeds exactly once"
          (is (= 200 (:status (request! store config :post "/auth/bootstrap"
                                       (assoc body :bootstrap-token "pinned-secret")))))
          (is (= 403 (:status (request! store config :post "/auth/bootstrap"
                                       (assoc body :email "second@example.com"
                                                   :bootstrap-token "pinned-secret"))))))))))


(deftest malformed-login-is-an-authentication-failure-not-a-server-error
  (helpers/with-store
    (fn [store]
      (helpers/bootstrap-admin! store)
      (is (= 401 (:status (request! store (helpers/test-config (:database-path store))
                                   :post "/auth/login"
                                   {:email "not-an-email" :password "wrong"})))))))


(deftest session-discovery-advertises-oidc-without-claiming-an-identity
  (helpers/with-store
    (fn [store]
      (let [config   (assoc-in (helpers/test-config (:database-path store))
                               [:config :oidc]
                               {:issuer "https://idp.example.com"})
            response (request! store config :get "/auth/session" nil)]
        (is (= 401 (:status response)))
        (is (true? (get-in response [:body :oidc-enabled?])))))))
