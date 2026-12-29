(ns athens.self-hosted.web.oidc-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.membership.core              :as membership]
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
            token  (atom nil)
            _      (membership/invite! store (:user/uid admin) {:kind :email :email "oidc@example.com" :role :member}
                                       (fn [_ raw-token] (reset! token raw-token) {:sent? true :attempts 1}))
            claim  {:email "oidc@example.com"
                    :email-verified? true
                    :name "OIDC User"
                    :subject "subject-123"}]
        (is (thrown? clojure.lang.ExceptionInfo
              (#'web.oidc/complete-or-login!
               store issuer @token
               (assoc claim :email-verified? false))))
        (let [user (#'web.oidc/complete-or-login!
                    store issuer @token claim)]
          (is (= :oidc (:user/auth-method user)))
          (is (= (:user/uid user)
                 (:user/uid (#'web.oidc/complete-or-login!
                             store issuer nil claim)))))
        (testing "email alone cannot select or take over an identity"
          (is (nil? (#'web.oidc/complete-or-login!
                     store issuer nil (assoc claim :subject "attacker")))))))))


(def ^:private handler
  (web.oidc/wrap-oidc (constantly {:status 404})
                      {:provider (constantly {:profile {:authorize-uri    "https://idp.example.com/authorize"
                                                        :access-token-uri "https://idp.example.com/token"
                                                        :client-id        "id"
                                                        :client-secret    "secret"
                                                        :scopes           [:openid]
                                                        :launch-uri       "/oidc/login"
                                                        :redirect-uri     "/oidc/callback"
                                                        :landing-uri      "/oidc/complete"}})}))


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


(def ^:private issuer "https://idp.example.com")


(defn- return-from-provider
  "The answer to a browser that comes back signed in as the subject, with this session."
  [store session subject]
  (let [who-signed-in (fn [token]
                        (when (= "token-of-this-sign-in" token)
                          {:subject subject :email "other@example.com" :email-verified? true :name "Someone"}))]
    ((web.oidc/make-routes store {:config {:oidc {:issuer issuer}}} {:provider (constantly {}) :who-signed-in who-signed-in})
     {:request-method :get :uri "/oidc/complete" :session session
      :oauth2/access-tokens {:oidc {:token "token-of-this-sign-in"}}})))


(defn- outcome
  [response]
  (second (re-find #"oidc=(.+)" (get-in response [:headers "Location"]))))


(deftest an-account-with-a-password-can-be-connected
  (helpers/with-store
    (fn [store]
      (let [{:user/keys [uid]} (helpers/bootstrap-admin! store)
            session  (web.oidc/ask-to-connect {:user/uid uid})
            response (return-from-provider store session "subject-1")
            account  (accounts/active store uid)]
        (is (= "connected" (outcome response)))
        (is (= {:user/uid uid} (:session response)))
        (testing "it is the same account, which now signs in with the provider only"
          (is (= [:oidc :admin "admin@example.com" "Admin"]
                 ((juxt :user/auth-method :user/role :user/email :user/display-name) account)))
          (is (nil? (accounts/of-password store "admin@example.com" "correct horse battery staple")))
          (is (= uid (:user/uid (accounts/of-identity store issuer "subject-1")))))))))


(deftest coming-back-connects-nothing-that-was-not-asked-for
  (helpers/with-store
    (fn [store]
      (let [{:user/keys [uid]} (helpers/bootstrap-admin! store)
            asked #(web.oidc/ask-to-connect {:user/uid uid})]
        (testing "without asking"
          (is (= "not-invited" (outcome (return-from-provider store {:user/uid uid} "subject-1")))))
        (testing "too late"
          (let [response (return-from-provider store (assoc (asked) :oidc/connect-until 0) "subject-1")]
            (is (= "connect-expired" (outcome response)))
            (is (= {:user/uid uid} (:session response)))))
        (testing "signed out meanwhile"
          (is (= "connect-expired" (outcome (return-from-provider store (dissoc (asked) :user/uid) "subject-1")))))
        (is (= :password (:user/auth-method (accounts/active store uid))))))))


(deftest a-blank-invite-token-invites-nobody
  (helpers/with-store
    (fn [store]
      (helpers/bootstrap-admin! store)
      (doseq [token ["" "  "]]
        (is (= "not-invited" (outcome (return-from-provider store {:oidc/invite-token token} "subject-1")))
            (pr-str token))))))


(deftest an-identity-belongs-to-one-account
  (helpers/with-store
    (fn [store]
      (let [{:user/keys [uid]} (helpers/bootstrap-admin! store)
            {:invite/keys [token]} (membership/invite! store uid {:kind :link :role :member})
            other    (membership/accept! store token {:email "taken@example.com" :email-verified? true :display-name "Other"
                                                      :issuer issuer :subject "taken"})
            response (return-from-provider store (web.oidc/ask-to-connect {:user/uid uid}) "taken")]
        (is (= "identity-taken" (outcome response)))
        (testing "nobody is signed in as the other account"
          (is (= {:user/uid uid} (:session response))))
        (is (= :password (:user/auth-method (accounts/active store uid))))
        (is (= (:user/uid other) (:user/uid (accounts/of-identity store issuer "taken"))))))))


(deftest only-single-sign-on-fails-while-the-provider-is-away
  (let [session {:user/uid "someone" :oidc/connect-until 1}
        ask     (fn [handler uri]
                  (handler {:request-method :get :uri uri :session session :scheme :https
                            :headers {"host" "athens.example.com"}
                            :query-params {"code" "code" "state" "state"}}))
        away    (web.oidc/wrap-oidc (constantly {:status 200}) {:provider (constantly nil)})]
    (is (= 200 (:status (ask away "/"))))
    (testing "whoever was signed in still is, and has not asked for anything any more"
      (let [response (ask away "/oidc/login")]
        (is (= "unavailable" (outcome response)))
        (is (= {:user/uid "someone"} (:session response)))))
    (testing "also when it goes away before it gives a token"
      (with-redefs [oauth2/get-access-token (fn [& _] (throw (java.net.ConnectException. "refused")))]
        (let [response (handler {:request-method :get :uri "/oidc/callback" :scheme :https
                                 :headers {"host" "athens.example.com"}
                                 :session (assoc session ::oauth2/state "state")
                                 :query-params {"code" "code" "state" "state"}})]
          (is (= "unavailable" (outcome response))))))
    (testing "and when they change their mind at the provider"
      (is (= "cancelled" (outcome (handler {:request-method :get :uri "/oidc/callback" :scheme :https
                                            :headers {"host" "athens.example.com"}
                                            :session (assoc session ::oauth2/state "state")
                                            :query-params {"error" "access_denied" "state" "state"}})))))))


(deftest nobody-is-signed-in-when-the-provider-does-not-say-who-it-was
  (let [routes   (web.oidc/make-routes nil {:config {:oidc {:issuer issuer}}} {:provider (constantly {}) :who-signed-in (constantly nil)})
        response (routes {:request-method :get :uri "/oidc/complete" :session {:user/uid "someone" :oidc/connect-until 1}})]
    (is (= "unavailable" (outcome response)))
    (is (= {:user/uid "someone"} (:session response)))))
