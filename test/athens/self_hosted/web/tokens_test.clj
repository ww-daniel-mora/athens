(ns athens.self-hosted.web.tokens-test
  (:require
    [athens.common-db             :as common-db]
    [athens.self-hosted.auth      :as auth]
    [athens.self-hosted.web.tokens :as web.tokens]
    [clojure.test                 :as t :refer [deftest is testing]]
    [datascript.core              :as d]))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(defn- active-user!
  [conn uid email]
  (d/transact! conn [{:user/uid uid :user/email email :user/display-name "Someone"
                      :user/role :member :user/status :active}]))


(defn- request!
  [datascript session method path & [body-params]]
  (let [handler (web.tokens/make-routes datascript nil in-memory-config)]
    (handler (cond-> {:request-method method :uri path :session session}
               body-params (assoc :body-params body-params)))))


(deftest tokens-routes-require-a-live-active-session
  (testing "no session at all, or one naming a non-existent/inactive account, is
            rejected outright - matches the same active-session-user discipline
            every other authenticated route in this codebase already uses"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}]
      (is (= 401 (:status (request! datascript nil :post "/api/tokens" {}))))
      (is (= 401 (:status (request! datascript {:user/uid "nonexistent"} :get "/api/tokens")))))))


(deftest create-list-revoke-round-trip
  (testing "the full self-service lifecycle: create a token, see it in your own
            list (never the hash or the raw value again), revoke it"
    (let [conn          (common-db/create-conn)
          datascript    {:conn conn}
          _             (active-user! conn "user-1" "u1@example.com")
          session       {:user/uid "user-1"}
          create-result (request! datascript session :post "/api/tokens" {:display-name "My Script"})
          {:token/keys [uid prefix value]} (:body create-result)]
      (is (= 200 (:status create-result)))
      (is (some? uid))
      (is (.startsWith ^String value "athens_pat_"))
      (is (.startsWith ^String value prefix))

      (testing "the raw value round-trips to a live-resolvable account via auth/active-api-token-account"
        (is (= "user-1" (:user/uid (auth/active-api-token-account @conn value)))))

      (testing "list shows the token's metadata, never a hash or the raw value"
        (let [list-result (request! datascript session :get "/api/tokens")
              token       (first (:tokens (:body list-result)))]
          (is (= 200 (:status list-result)))
          (is (= 1 (count (:tokens (:body list-result)))))
          (is (= uid (:api-token/uid token)))
          (is (= "My Script" (:api-token/display-name token)))
          (is (= :active (:api-token/status token)))
          (is (not (contains? token :api-token/hash)))))

      (testing "revoke succeeds, and the token stops authenticating immediately"
        (let [revoke-result (request! datascript session :post (str "/api/tokens/" uid "/revoke"))]
          (is (= 200 (:status revoke-result)))
          (is (nil? (auth/active-api-token-account @conn value))))))))


(deftest cannot-revoke-someone-elses-token
  (testing "revoking a token uid that exists but belongs to a different account
            404s (not 403 - avoids confirming the uid exists at all) - a
            session for one account can't touch another account's tokens"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}]
      (active-user! conn "alice-uid" "alice@example.com")
      (active-user! conn "bob-uid" "bob@example.com")
      (let [create-result (request! datascript {:user/uid "alice-uid"} :post "/api/tokens" {})
            alice-token-uid (:token/uid (:body create-result))
            result (request! datascript {:user/uid "bob-uid"} :post
                             (str "/api/tokens/" alice-token-uid "/revoke"))]
        (is (= 404 (:status result)))
        (is (= :active (:api-token/status (d/entity @conn [:api-token/uid alice-token-uid]))))))))
