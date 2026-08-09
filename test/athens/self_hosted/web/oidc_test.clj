(ns athens.self-hosted.web.oidc-test
  (:require
    [athens.self-hosted.secure-store              :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.oidc                  :as web.oidc]
    [clojure.test                                  :refer [deftest is testing]]))


(deftest oidc-invite-requires-verified-email-and-binds-issuer-subject
  (helpers/with-store
    (fn [store]
      (let [admin  (helpers/bootstrap-admin! store)
            issuer "https://idp.example.com"
            invite (secure-store/create-email-invite!
                     store (:user/uid admin) "oidc@example.com" :member)
            claim  {:email "oidc@example.com"
                    :email_verified true
                    :name "OIDC User"
                    :sub "subject-123"}]
        (is (thrown? clojure.lang.ExceptionInfo
                     (#'web.oidc/complete-or-login!
                       store issuer (:raw-token invite)
                       (assoc claim :email_verified false))))
        (let [user (#'web.oidc/complete-or-login!
                     store issuer (:raw-token invite) claim)]
          (is (= :oidc (:user/auth-method user)))
          (is (= (:user/uid user)
                 (:user/uid (#'web.oidc/complete-or-login!
                              store issuer nil claim)))))
        (testing "email alone cannot select or take over an identity"
          (is (nil? (#'web.oidc/complete-or-login!
                      store issuer nil (assoc claim :sub "attacker")))))))))
