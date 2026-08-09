(ns athens.self-hosted.web.tokens-test
  (:require
    [athens.self-hosted.secure-store              :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.tokens                :as web.tokens]
    [clojure.test                                  :refer [deftest is testing]]))


(defn- request!
  [store session method path & [body-params]]
  ((web.tokens/make-routes store)
   (cond-> {:request-method method :uri path :session session}
     body-params (assoc :body-params body-params))))


(deftest token-routes-require-a-live-account-and-round-trip
  (helpers/with-store
    (fn [store]
      (let [admin   (helpers/bootstrap-admin! store)
            uid     (:user/uid admin)
            session {:user/uid uid}]
        (is (= 401 (:status (request! store nil :get "/api/tokens"))))
        (let [created (request! store session :post "/api/tokens"
                                {:display-name "Automation"})
              token   (:body created)]
          (is (= 200 (:status created)))
          (is (.startsWith ^String (:token/value token) "athens_pat_"))
          (let [listed (request! store session :get "/api/tokens")]
            (is (= 1 (count (get-in listed [:body :tokens]))))
            (is (nil? (:token/value (first (get-in listed [:body :tokens]))))))
          (is (= 200 (:status
                       (request! store session :post
                                 (str "/api/tokens/" (:token/uid token) "/revoke")))))
          (is (nil? (secure-store/active-api-token-account store (:token/value token)))))))))


(deftest token-revocation-is-owner-scoped
  (helpers/with-store
    (fn [store]
      (let [admin  (helpers/bootstrap-admin! store)
            invite (secure-store/create-link-invite! store (:user/uid admin) :member)
            member (secure-store/consume-password-invite!
                     store (:raw-token invite)
                     {:email "member@example.com"
                      :display-name "Member"
                      :password "a sufficiently long password"})
            token  (secure-store/create-api-token! store (:user/uid admin) {})]
        (testing "another active account receives a non-enumerating 404"
          (is (= 404 (:status
                       (request! store {:user/uid (:user/uid member)} :post
                                 (str "/api/tokens/" (:token/uid token) "/revoke")))))
          (is (some? (secure-store/active-api-token-account store (:token/value token)))))))))
