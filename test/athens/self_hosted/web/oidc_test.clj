(ns athens.self-hosted.web.oidc-test
  (:require
    [athens.self-hosted.secure-store              :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.oidc                  :as web.oidc]
    [clojure.test                                  :refer [deftest is testing]]
    [ring.middleware.oauth2                        :as oauth2]
    [ring.util.codec                              :as codec])
  (:import
    (java.net
      URI)))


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


(def ^:private handler
  (web.oidc/wrap-oidc (constantly {:status 404})
                      {:profile {:authorize-uri    "https://idp.example.com/authorize"
                                 :access-token-uri "https://idp.example.com/token"
                                 :client-id        "id"
                                 :client-secret    "secret"
                                 :scopes           [:openid]
                                 :launch-uri       "/oidc/login"
                                 :redirect-uri     "/oidc/callback"
                                 :landing-uri      "/oidc/complete"}}))


(deftest callback-without-state-is-refused
  (let [exchanged (atom 0)
        callback  #(handler {:request-method :get :uri "/oidc/callback" :session {} :scheme :https
                             :headers {"host" "athens.example.com"} :query-params %})]
    (with-redefs [oauth2/get-access-token (fn [& _] (swap! exchanged inc) {:token "t"})]
      (doseq [params [{"code" "attacker"} {"code" "attacker" "state" ""} {"code" "attacker" "state" "guess"}]]
        (is (= 400 (:status (callback params))) (pr-str params)))
      (is (zero? @exchanged)))))


(deftest return-address-has-the-scheme-the-browser-used
  (let [return-address (fn [headers]
                         (-> (handler {:request-method :get :uri "/oidc/login" :session {} :scheme :http
                                       :headers (assoc headers "host" "athens.example.com")})
                             (get-in [:headers "Location"])
                             (URI/create)
                             .getRawQuery
                             codec/form-decode
                             (get "redirect_uri")))]
    (doseq [forwarded ["https" "https,http" "https, https" "HTTPS"]]
      (is (= "https://athens.example.com/oidc/callback" (return-address {"x-forwarded-proto" forwarded})) forwarded))
    (is (= "http://athens.example.com/oidc/callback" (return-address {"x-forwarded-proto" "http, https"})))
    (is (= "http://athens.example.com/oidc/callback" (return-address {})))))
