(ns athens.self-hosted.web.auth-test
  (:require
    [athens.common-db             :as common-db]
    [athens.self-hosted.auth      :as auth]
    [athens.self-hosted.web.auth  :as web.auth]
    [clojure.test                 :as t :refer [deftest is testing]]
    [datascript.core              :as d]))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(defn- bootstrap!
  [datascript config body-params]
  (let [handler (web.auth/make-routes datascript nil config)]
    (handler {:request-method :post :uri "/auth/bootstrap" :body-params body-params})))


(deftest bootstrap-requires-a-valid-token
  (testing "on a fresh instance, bootstrap is rejected without the correct token
            and accepted with it - matches Pi-hole's Docker first-run pattern:
            possessing the token (surfaced only via server logs/CONFIG_EDN), not
            merely reaching the endpoint over the network, is what gates the
            very first account's creation"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}]
      (testing "missing token is rejected, no account created"
        (let [result (bootstrap! datascript in-memory-config
                                 {:email "admin@example.com" :password "pw" :display-name "Admin"})]
          (is (= 403 (:status result)))
          (is (nil? (common-db/e-by-av @conn :user/email "admin@example.com")))))

      (testing "wrong token is rejected, no account created"
        (let [result (bootstrap! datascript in-memory-config
                                 {:email "admin@example.com" :password "pw" :display-name "Admin"
                                  :bootstrap-token "not-the-real-token"})]
          (is (= 403 (:status result)))
          (is (nil? (common-db/e-by-av @conn :user/email "admin@example.com")))))

      (testing "correct (process-default) token succeeds and creates an :admin account"
        (let [result (bootstrap! datascript in-memory-config
                                 {:email "admin@example.com" :password "pw" :display-name "Admin"
                                  :bootstrap-token auth/bootstrap-token})
              eid    (common-db/e-by-av @conn :user/email "admin@example.com")]
          (is (= 200 (:status result)))
          (is (= :admin (:user/role (d/entity @conn eid))))))

      (testing "a second bootstrap attempt, even with the right token, is rejected
                once an account already exists - any-users? wins regardless of token"
        (let [result (bootstrap! datascript in-memory-config
                                 {:email "second@example.com" :password "pw" :display-name "Second"
                                  :bootstrap-token auth/bootstrap-token})]
          (is (= 403 (:status result)))
          (is (nil? (common-db/e-by-av @conn :user/email "second@example.com"))))))))


(deftest bootstrap-honors-a-config-pinned-token-override
  (testing "CONFIG_EDN's :bootstrap-token, if set, replaces the random process
            default entirely - mirrors Pi-hole's FTLCONF_webserver_api_password
            env var for non-interactive/infra-as-code first-run setups"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          config     (assoc-in in-memory-config [:config :bootstrap-token] "pinned-secret")]
      (testing "the random process default no longer works once an override is configured"
        (let [result (bootstrap! datascript config
                                 {:email "admin@example.com" :password "pw" :display-name "Admin"
                                  :bootstrap-token auth/bootstrap-token})]
          (is (= 403 (:status result)))
          (is (nil? (common-db/e-by-av @conn :user/email "admin@example.com")))))

      (testing "the pinned override works"
        (let [result (bootstrap! datascript config
                                 {:email "admin@example.com" :password "pw" :display-name "Admin"
                                  :bootstrap-token "pinned-secret"})]
          (is (= 200 (:status result)))
          (is (some? (common-db/e-by-av @conn :user/email "admin@example.com"))))))))
