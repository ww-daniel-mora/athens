(ns athens.features.single-sign-on.core-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.graph-access.core            :as graph-access]
    [athens.features.membership.core              :as membership]
    [athens.features.provisioning.core            :as provisioning]
    [athens.features.single-sign-on.core          :as single-sign-on]
    [athens.self-hosted.scim-test-helpers         :as scim]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                  :refer [deftest is testing]]
    [ring.middleware.oauth2                        :as oauth2]
    [ring.util.codec                              :as codec])
  (:import
    (java.net
      URI)))


(def ^:private handler
  (single-sign-on/wrap (constantly {:status 404})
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
  (let [who-signed-in (fn [token _]
                        (when (= "token-of-this-sign-in" token)
                          {:subject subject :email "other@example.com" :email-verified? true :name "Someone"}))]
    ((single-sign-on/routes store {:provider (constantly {}) :who-signed-in who-signed-in} {:issuer issuer :welcome! (fn [_ _])})
     {:request-method :get :uri "/oidc/complete" :session session
      :oauth2/access-tokens {:oidc {:token "token-of-this-sign-in"}}})))


(defn- outcome
  [response]
  (second (re-find #"oidc=(.+)" (get-in response [:headers "Location"]))))


(deftest an-account-with-a-password-can-be-connected
  (helpers/with-store
    (fn [store]
      (let [{:user/keys [uid]} (helpers/bootstrap-admin! store)
            session  (single-sign-on/ask-to-connect {:user/uid uid})
            response (return-from-provider store session "subject-1")
            account  (accounts/active store uid)]
        (is (= "connected" (outcome response)))
        (is (= {:user/uid uid} (:session response)))
        (is (:recreate (meta (:session response))))
        (testing "it is the same account, which now signs in with the provider only"
          (is (= [:oidc :admin "admin@example.com" "Admin"]
                 ((juxt :user/auth-method :user/role :user/email :user/display-name) account)))
          (is (nil? (accounts/of-password store "admin@example.com" "correct horse battery staple")))
          (is (= uid (:user/uid (accounts/of-identity store issuer "subject-1")))))))))


(deftest coming-back-connects-nothing-that-was-not-asked-for
  (helpers/with-store
    (fn [store]
      (let [{:user/keys [uid]} (helpers/bootstrap-admin! store)
            asked #(single-sign-on/ask-to-connect {:user/uid uid})]
        (testing "without asking"
          (is (= "not-invited" (outcome (return-from-provider store {:user/uid uid} "subject-1")))))
        (testing "too late"
          (let [response (return-from-provider store (assoc (asked) :oidc/connect-until 0) "subject-1")]
            (is (= "connect-expired" (outcome response)))
            (is (= {:user/uid uid} (:session response)))
            (is (:recreate (meta (:session response))))))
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
            {:invite/keys [token]} (membership/invite! store uid {:kind :link :role :member :graph "first"})
            other    (membership/accept! store token {:email "taken@example.com" :email-verified? true :display-name "Other"
                                                      :issuer issuer :subject "taken"})
            response (return-from-provider store (single-sign-on/ask-to-connect {:user/uid uid}) "taken")]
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
        away    (single-sign-on/wrap (constantly {:status 200}) {:provider (constantly nil)})]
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
  (let [routes   (single-sign-on/routes nil {:provider (constantly {}) :who-signed-in (constantly nil)} {:issuer issuer :sign-up? true :first-graph? true})
        response (routes {:request-method :get :uri "/oidc/complete" :session {:user/uid "someone" :oidc/connect-until 1}})]
    (is (= "unavailable" (outcome response)))
    (is (= {:user/uid "someone"} (:session response)))))


(deftest accepting-an-invite
  (helpers/with-store
    (fn [store]
      (let [admin    (helpers/bootstrap-admin! store)
            token    (atom nil)
            _        (membership/invite! store (:user/uid admin) {:kind :email :email "oidc@example.com" :role :member :graph "first"}
                                         (fn [_ raw-token] (reset! token raw-token) {:sent? true :attempts 1}))
            welcomed (atom [])
            verified (atom false)
            routes   (single-sign-on/routes
                       store
                       {:provider      (constantly {})
                        :who-signed-in (fn [subject _]
                                         {:subject subject :email "oidc@example.com" :email-verified? @verified
                                          :name    "OIDC User"})}
                       {:issuer issuer :welcome! (fn [a-store uid] (swap! welcomed conj [a-store uid]))})
            return   (fn [session subject]
                       (routes {:request-method :get :uri "/oidc/complete" :session session
                                :oauth2/access-tokens {:oidc {:token subject}}}))
            invited  {:oidc/invite-token @token}]
        (testing "needs an address that the provider verified"
          (is (= "unverified-address" (outcome (return invited "subject-123"))))
          (is (nil? (accounts/of-identity store issuer "subject-123")))
          (is (empty? @welcomed)))
        (reset! verified true)
        (let [response (return invited "subject-123")
              account  (accounts/of-identity store issuer "subject-123")]
          (testing "makes the account of the identity, signs it in and welcomes it"
            (is (= "/" (get-in response [:headers "Location"])))
            (is (= :oidc (:user/auth-method account)))
            (is (= {:user/uid (:user/uid account)} (:session response)))
            (is (:recreate (meta (:session response))))
            (is (= [[store (:user/uid account)]] @welcomed)))
          (testing "signs the same account in the next time, without a welcome"
            (is (= {:user/uid (:user/uid account)} (:session (return {} "subject-123"))))
            (is (= 1 (count @welcomed))))
          (testing "lets an address alone neither choose nor take over an identity"
            (let [response (return {} "attacker")]
              (is (= "not-invited" (outcome response)))
              (is (nil? (:session response))))))))))


(deftest signing-up
  (helpers/with-store
    (fn [store]
      (let [who      (atom {:email "new@example.com" :email-verified? true :name "New Person"})
            welcomed (atom [])
            return   (fn [settings session subject]
                       ((single-sign-on/routes
                          store
                          {:provider (constantly {}) :who-signed-in (fn [subject _] (assoc @who :subject subject))}
                          (merge {:issuer issuer :welcome! (fn [a-store uid] (swap! welcomed conj [a-store uid]))} settings))
                        {:request-method :get :uri "/oidc/complete" :session session
                         :oauth2/access-tokens {:oidc {:token subject}}}))
            open     (partial return {:sign-up? true :first-graph? true} {})
            account  #(accounts/of-identity store issuer %)]
        (testing "waits for the first account"
          (is (= "not-set-up" (outcome (open "new"))))
          (is (not (accounts/any? store))))
        (let [admin (helpers/bootstrap-admin! store)]
          (testing "is off unless the settings say so"
            (doseq [settings [{} {:sign-up? false}]]
              (is (= "not-invited" (outcome (return settings {} "new"))))
              (is (nil? (account "new")))))
          (testing "makes a member of whoever the provider lets in, signs them in and welcomes them"
            (let [response (open "new")]
              (is (= "/" (get-in response [:headers "Location"])))
              (is (= ["new@example.com" "New Person" :member :oidc]
                     ((juxt :user/email :user/display-name :user/role :user/auth-method) (account "new"))))
              (is (= {:user/uid (:user/uid (account "new"))} (:session response)))
              (is (:recreate (meta (:session response))))
              (is (= [[store (:user/uid (account "new"))]] @welcomed))))
          (testing "is done once: the next time it is the same account, without a welcome"
            (is (= {:user/uid (:user/uid (account "new"))} (:session (open "new"))))
            (is (= 2 (count (accounts/all store (:user/uid admin)))))
            (is (= 1 (count @welcomed))))
          (testing "does not bring someone back into the graph that they were taken out of"
            (let [uid (:user/uid (account "new"))]
              (graph-access/remove-person! store (:user/uid admin) "first" uid)
              (open "new")
              (is (= [] (graph-access/mine store uid)))))
          (testing "says that another account has the address, and signs nobody in"
            (let [response (open "impostor")]
              (is (= "address-taken" (outcome response)))
              (is (nil? (:session response)))))
          (testing "says that the address is not verified, or that there is none"
            (reset! who {:email "b@example.com" :email-verified? false :name "B"})
            (is (= "unverified-address" (outcome (open "b"))))
            (reset! who {:email nil :email-verified? true :name "B"})
            (is (= "unverified-address" (outcome (open "b")))))
          (testing "takes the start of the address for who has no name"
            (doseq [[subject no-name] {"kim" nil "lee" " "}]
              (reset! who {:email (str subject "@example.com") :email-verified? true :name no-name})
              (open subject)
              (is (= subject (:user/display-name (account subject))))))
          (testing "does not stand in for an invite that does not work"
            (reset! who {:email "c@example.com" :email-verified? true :name "C"})
            (is (= "not-invited" (outcome (return {:sign-up? true :first-graph? true} {:oidc/invite-token "athens_inv_old"} "c"))))
            (is (nil? (account "c")))))))))


(deftest what-the-provider-says-of-groups
  (helpers/with-store
    (fn [store]
      (let [{:user/keys [uid]} (helpers/bootstrap-admin! store)
            remembered (atom [])
            return     (fn [session identity]
                         ((single-sign-on/routes
                            store
                            {:provider (constantly {}) :who-signed-in (constantly (merge {:email "new@example.com" :email-verified? true :name "New"} identity))}
                            {:issuer issuer :sign-up? true :first-graph? true :welcome! (fn [_ _])
                             :remember-groups! (fn [_ who groups] (swap! remembered conj [who groups]))})
                          {:request-method :get :uri "/oidc/complete" :session session
                           :oauth2/access-tokens {:oidc {:token "t"}}}))
            ends       (fn [response] (some-> response :session :session/ends-at java.time.Instant/parse))
            in-7-days? (fn [at] (< -60 (.toSeconds (java.time.Duration/between (.plus (java.time.Instant/now) (java.time.Duration/ofDays 7)) at)) 60))]
        (testing "is remembered for a new account, and the session lasts as long as groups do"
          (let [response (return {} {:subject "new" :groups ["dnd"]})
                new-uid  (:user/uid (accounts/of-identity store issuer "new"))]
            (is (= [[new-uid ["dnd"]]] @remembered))
            (is (= new-uid (get-in response [:session :user/uid])))
            (is (:recreate (meta (:session response))))
            (is (in-7-days? (ends response)))
            (testing "and at each sign-in, also when there are none any more"
              (is (in-7-days? (ends (return {} {:subject "new" :groups []}))))
              (is (= [new-uid []] (last @remembered))))
            (testing "but not when the provider was not asked for groups"
              (is (nil? (ends (return {} {:subject "new"}))))
              (is (= 2 (count @remembered))))))
        (testing "is remembered when an account is connected"
          (let [response (return (single-sign-on/ask-to-connect {:user/uid uid}) {:subject "admin" :groups ["keepers"]})]
            (is (= "connected" (outcome response)))
            (is (= [uid ["keepers"]] (last @remembered)))
            (is (in-7-days? (ends response)))))
        (testing "is not remembered for who is refused"
          (reset! remembered [])
          (is (= "address-taken" (outcome (return {} {:subject "impostor" :groups ["dnd"]}))))
          (is (= "identity-taken" (outcome (return (single-sign-on/ask-to-connect {:user/uid (:user/uid (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"}))})
                                                   {:subject "admin" :groups ["dnd"]}))))
          (is (= [] @remembered)))))))


(deftest signing-in-again
  (helpers/with-store
    (fn [store]
      (helpers/bootstrap-admin! store)
      (let [who     (atom {:email "old@example.com" :email-verified? true :name "Kim"})
            renamed (atom [])
            busy?   (atom true)
            return  #((single-sign-on/routes store {:provider (constantly {}) :who-signed-in (fn [_ _] (assoc @who :subject "kim"))}
                                             {:issuer issuer :sign-up? true :welcome! (fn [_ _])
                                              :rename! (fn [account new-name save!]
                                                         (swap! renamed conj [(:user/display-name account) new-name])
                                                         (when @busy? (throw (ex-info "Not now" {})))
                                                         (save!))})
                      {:request-method :get :uri "/oidc/complete" :session {}
                       :oauth2/access-tokens {:oidc {:token "t"}}})
            account #(accounts/of-identity store issuer "kim")
            _       (return)
            uid     (:user/uid (account))]
        (testing "gives the account the address that the provider has now"
          (reset! who {:email "new@example.com" :email-verified? true :name "Kim"})
          (is (= {:user/uid uid} (:session (return))))
          (is (= "new@example.com" (:user/email (account)))))
        (testing "keeps the address, and signs in, when the provider has none that works here"
          (doseq [there [{:email "unverified@example.com" :email-verified? false}
                         {:email nil :email-verified? true}
                         {:email "admin@example.com" :email-verified? true}]]
            (reset! who there)
            (is (= {:user/uid uid} (:session (return))) (pr-str there))
            (is (= "new@example.com" (:user/email (account))) (pr-str there))))
        (testing "changes no name that is the same, or that the provider does not say"
          (doseq [same ["Kim" " Kim " "" nil]]
            (reset! who {:email "new@example.com" :email-verified? true :name same})
            (return))
          (is (= [] @renamed)))
        (testing "signs in with the old name when it cannot be changed now, and tries again the next time"
          (reset! who {:email "new@example.com" :email-verified? true :name "Kim Lee"})
          (is (= {:user/uid uid} (:session (return))))
          (is (= "Kim" (:user/display-name (account))))
          (reset! busy? false)
          (is (= {:user/uid uid} (:session (return))))
          (is (= [["Kim" "Kim Lee"] ["Kim" "Kim Lee"]] @renamed))
          (is (= "Kim Lee" (:user/display-name (account)))))))))


(deftest who-may-sign-up
  (is (true? (single-sign-on/sign-up? {:allow-sign-up? true})))
  (doseq [settings [nil {} {:allow-sign-up? false} {:allow-sign-up? "true"} {:allow-sign-up? "false"}]]
    (is (false? (single-sign-on/sign-up? settings)) (pr-str settings))))


(deftest starting-to-accept-an-invite
  (let [routes (single-sign-on/routes nil {} {:issuer issuer})
        ask    (fn [uri params]
                 (routes {:request-method :get :uri uri :params params :session {:kept true}}))]
    (testing "keeps the token in the session and goes to the provider"
      (let [response (ask "/oidc/invite" {"invite-token" "athens_inv_abc"})]
        (is (= "/oidc/login" (get-in response [:headers "Location"])))
        (is (= {:kept true :oidc/invite-token "athens_inv_abc"} (:session response)))))
    (testing "says when the address has no token"
      (is (= "missing-invite" (outcome (ask "/oidc/invite" {})))))
    (testing "answers no other address"
      (is (nil? (ask "/oidc/other" {}))))
    (testing "cannot complete without a provider"
      (is (= 404 (:status (ask "/oidc/complete" {})))))))


(deftest a-failure-that-is-no-refusal-comes-through
  (helpers/with-store
    (fn [store]
      (let [{:user/keys [uid]} (helpers/bootstrap-admin! store)
            broken (fn [& _] (throw (ex-info "The disk is full" {})))]
        (with-redefs [accounts/connect! broken
                      membership/accept! broken]
          (is (thrown-with-msg? Exception #"disk is full"
                (return-from-provider store (single-sign-on/ask-to-connect {:user/uid uid}) "subject-1")))
          (is (thrown-with-msg? Exception #"disk is full"
                (return-from-provider store {:oidc/invite-token "athens_inv_abc"} "subject-1"))))))))


(deftest asking-to-connect-lasts-ten-minutes
  (helpers/with-store
    (fn [store]
      (let [{:user/keys [uid]} (helpers/bootstrap-admin! store)
            clock (atom 1000000)]
        (with-redefs-fn {#'single-sign-on/now-ms (fn [] @clock)}
          (fn []
            (let [session (single-sign-on/ask-to-connect {:user/uid uid})]
              (testing "and no longer"
                (reset! clock (+ 1000000 600000))
                (is (= "connect-expired" (outcome (return-from-provider store session "subject-1")))))
              (testing "up to then"
                (reset! clock (+ 1000000 599999))
                (is (= "connected" (outcome (return-from-provider store session "subject-1"))))))))))))


(deftest without-a-provider-there-is-nothing-around-the-handler
  (let [handler (constantly {:status 200})]
    (is (identical? handler (single-sign-on/wrap handler {})))))


(deftest signing-in-where-a-directory-says-who-has-an-account
  (helpers/with-store
    (fn [store]
      (helpers/bootstrap-admin! store)
      (let [directory (provisioning/handler store "the-token" {:first-graph? true :welcome! (fn [_ _]) :moved! (fn [& _]) :signed-out! (fn [_])
                                                               :rename! (fn [_ _ save!] (save!))})
            uid       (get-in (scim/ask directory :post "/Users" {:schemas [scim/user] :userName "cy@example.com" :externalId "x-cy" :displayName "Cy Young"})
                              [:body "id"])
            return    (fn [settings identity]
                        ((single-sign-on/routes store {:provider (constantly {}) :who-signed-in (constantly identity)}
                                                (merge {:issuer issuer :welcome! (fn [_ _]) :rename! (fn [_ _ save!] (save!))} settings))
                         {:request-method :get :uri "/oidc/complete" :session {} :oauth2/access-tokens {:oidc {:token "t"}}}))
            cy        {:subject "s-cy" :external-id "x-cy" :email "cy@idp.example.com" :email-verified? true :name "C. Young"}]
        (testing "is refused while the settings do not say that there is one"
          (is (= "not-invited" (outcome (return {} cy)))))
        (testing "is to the account that it made, with its name and address, and needs no sign-up"
          (dotimes [_ 2]
            (is (= {:user/uid uid} (:session (return {:directory? true} cy))))
            (is (= ["Cy Young" "cy@example.com"] ((juxt :user/display-name :user/email) (accounts/active store uid))))))
        (testing "is refused to whom it does not know, as without one"
          (is (= "not-invited" (outcome (return {:directory? true} (assoc cy :subject "s" :external-id "x" :email "x@example.com"))))))
        (testing "is refused with the id of someone who signs in with another identity"
          (is (= "address-taken" (outcome (return {:directory? true} (assoc cy :subject "s-other"))))))
        (testing "leaves name and address of anyone else to the provider"
          (let [di {:subject "s-di" :external-id "x-di" :email "di@example.com" :email-verified? true :name "Di"}]
            (return {:directory? true :sign-up? true} di)
            (return {:directory? true} (assoc di :name "Diana" :email "diana@example.com"))
            (is (= ["Diana" "diana@example.com"] ((juxt :user/display-name :user/email) (accounts/of-identity store issuer "s-di"))))))))))
