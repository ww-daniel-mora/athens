(ns athens.self-hosted.secure-store-test
  (:require
    [athens.features.api-tokens.core              :as api-tokens]
    [athens.self-hosted.secure-store              :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]]
    [next.jdbc                                    :as jdbc]
    [next.jdbc.result-set                         :as result-set])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- refusal
  [f]
  (try
    (f)
    nil
    (catch ExceptionInfo ex
      (:refused (ex-data ex)))))


(defn- domain-error
  [f]
  (try
    (f)
    nil
    (catch ExceptionInfo ex
      (:secure-store/error (ex-data ex)))))


(defn- any-refusal
  "The kind of a refusal, of the store or of a library. Calls `f` once."
  [f]
  (try
    (f)
    nil
    (catch ExceptionInfo ex
      (or (:refused (ex-data ex)) (:secure-store/error (ex-data ex))))))


(deftest an-invitation-token-says-what-it-is
  (helpers/with-store
    (fn [store]
      (let [uid (:user/uid (helpers/bootstrap-admin! store))]
        (is (.startsWith ^String (:raw-token (secure-store/create-link-invite! store uid :member))
                         "athens_inv_"))))))


(deftest bootstrap-happens-once
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)]
        (is (= :admin (:user/role admin)))
        (is (= :bootstrap-closed
               (domain-error #(helpers/bootstrap-admin! store))))))))


(deftest link-invitation-is-one-time-and-unbound
  (helpers/with-store
    (fn [store]
      (let [admin                   (helpers/bootstrap-admin! store)
            {:keys [invite raw-token]}
            (secure-store/create-link-invite! store (:user/uid admin) :member)
            claimed                 (secure-store/consume-password-invite!
                                      store raw-token
                                      {:email "member@example.com"
                                       :display-name "Member"
                                       :password "a sufficiently long password"})]
        (is (= :link (:invite/kind invite)))
        (is (nil? (:invite/email invite)))
        (is (= (:invite/reserved-user-uid invite) (:user/uid claimed)))
        (is (= :invite-unavailable
               (domain-error
                 #(secure-store/consume-password-invite!
                    store raw-token
                    {:email "attacker@example.com"
                     :display-name "Attacker"
                     :password "another sufficiently long password"}))))))))


(deftest failed-email-claim-rolls-back-token-reservation
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)
            {:keys [invite raw-token]}
            (secure-store/create-email-invite!
              store (:user/uid admin) "Bound@Example.com" :member)]
        (is (= "Bound@Example.com" (:invite/email invite)))
        (is (= :invite-email-mismatch
               (domain-error
                 #(secure-store/consume-password-invite!
                    store raw-token
                    {:email "different@example.com"
                     :display-name "Wrong"
                     :password "a sufficiently long password"}))))
        (is (= "Bound@Example.com"
               (:user/email
                 (secure-store/consume-password-invite!
                   store raw-token
                   {:email "bound@example.com"
                    :display-name "Right"
                    :password "a sufficiently long password"}))))))))


(deftest concurrent-claim-has-exactly-one-winner
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)
            {:keys [raw-token]}
            (secure-store/create-link-invite! store (:user/uid admin) :member)
            claim (fn [email]
                    (try
                      (secure-store/consume-password-invite!
                        store raw-token
                        {:email email
                         :display-name email
                         :password "a sufficiently long password"})
                      (catch ExceptionInfo ex
                        (:secure-store/error (ex-data ex)))))
            results (mapv deref [(future (claim "one@example.com"))
                                 (future (claim "two@example.com"))])]
        (is (= 1 (count (filter map? results))))
        (is (= [:invite-unavailable] (filter keyword? results)))))))


(deftest the-only-admin-cannot-revoke-themselves
  (helpers/with-store
    (fn [store]
      (let [uid (:user/uid (helpers/bootstrap-admin! store))]
        (is (= :self-target
               (refusal #(secure-store/revoke-account! store uid uid))))))))


(deftest self-targeting-is-always-rejected
  "Distinct from the-only-admin-cannot-revoke-themselves above: this holds even
  with other active admins around - self-revoke is never a
  sensible admin action, not just a last-admin-lockout risk."
  (helpers/with-store
    (fn [store]
      (let [admin         (helpers/bootstrap-admin! store)
            uid           (:user/uid admin)
            invite        (secure-store/create-link-invite! store uid :admin)
            _second-admin (secure-store/consume-password-invite!
                            store (:raw-token invite)
                            {:email "second-admin@example.com" :display-name "Second Admin"
                             :password "a sufficiently long password"})]
        (is (= :self-target
               (refusal #(secure-store/revoke-account! store uid uid))))))))


(deftest revoking-an-account-stops-its-tokens
  (helpers/with-store
    (fn [store]
      (let [uid   (:user/uid (helpers/bootstrap-admin! store))
            _     (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
            token (api-tokens/make! store "ann" {:access :read})]
        (testing "both or neither"
          (with-redefs [api-tokens/revoke-all! (fn [_ _] (throw (ex-info "broken" {})))]
            (is (thrown? Exception (secure-store/revoke-account! store uid "ann"))))
          (is (= "ann" (:user/uid (api-tokens/account-of store (:token/value token))))))
        (is (= :revoked (:user/status (secure-store/revoke-account! store uid "ann"))))
        (is (= [(:token/uid token)]
               (mapv :token-uid
                     (jdbc/execute! (:datasource store)
                                    ["SELECT token_uid FROM api_tokens WHERE user_uid = 'ann' AND revoked_at IS NOT NULL"]
                                    {:builder-fn result-set/as-unqualified-kebab-maps}))))))))


(deftest which-refusal-comes-first
  (helpers/with-store
    (fn [store]
      (let [uid   (:user/uid (helpers/bootstrap-admin! store))
            link  (:raw-token (secure-store/create-link-invite! store uid :member))
            bound (:raw-token (secure-store/create-email-invite! store uid "bound@example.com" :member))
            claim (fn [token email display-name password]
                    (any-refusal #(secure-store/consume-password-invite!
                                    store token {:email email :display-name display-name :password password})))
            sso   (fn [token email display-name issuer]
                    (any-refusal #(secure-store/consume-oidc-invite!
                                    store token {:email email :display-name display-name :issuer issuer :subject "s"})))]
        (testing "an unknown invitation before a bad password"
          (is (= :invite-unavailable (claim "nothing" "bad" " " "x"))))
        (testing "a bad password before the address"
          (is (= :invalid-password (claim link "bad" " " "x"))))
        (testing "but another address than the invited one before a bad password"
          (is (= :invalid-email (claim bound "bad" " " "x")))
          (is (= :invite-email-mismatch (claim bound "other@example.com" " " "x"))))
        (testing "the address before the name"
          (is (= :invalid-email (claim link "bad" " " "long enough")))
          (is (= :invalid-email (claim bound "bad" " " "long enough")))
          (is (= :invite-email-mismatch (claim bound "other@example.com" " " "long enough")))
          (is (= :invite-email-mismatch (sso bound "other@example.com" " " "i"))))
        (testing "a bad identity before the invitation"
          (is (= :invalid-oidc-identity (sso "nothing" "bad" " " ""))))
        (testing "and a refused claim leaves the invitation"
          (is (nil? (claim bound "bound@example.com" "Bound" "long enough")))))))
  (testing "at bootstrap, a bad address before a bad password"
    (helpers/with-store
      (fn [store]
        (is (= :invalid-email
               (any-refusal #(secure-store/bootstrap-admin! store {:email "bad" :display-name " " :password "x"}))))))))


(deftest resend-rotates-email-invitation-token
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)
            uid   (:user/uid admin)
            first-invite (secure-store/create-email-invite!
                           store uid "resend@example.com" :member)
            replacement  (secure-store/resend-email-invite!
                           store uid (get-in first-invite [:invite :invite/uid]))]
        (is (not= (:raw-token first-invite) (:raw-token replacement)))
        (is (= :invite-unavailable
               (domain-error
                 #(secure-store/consume-password-invite!
                    store (:raw-token first-invite)
                    {:email "resend@example.com"
                     :display-name "Old"
                     :password "a sufficiently long password"}))))
        (is (= "resend@example.com"
               (:user/email
                 (secure-store/consume-password-invite!
                   store (:raw-token replacement)
                   {:email "resend@example.com"
                    :display-name "New"
                    :password "a sufficiently long password"}))))))))


(deftest instance-features-default-off-and-partial-update-merges
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)
            uid   (:user/uid admin)]
        (is (= {:queries false :reactions false :notifications false
                :properties false :cover-photo false :comments false}
               (secure-store/instance-features store)))
        (is (= {:queries false :reactions true :notifications false
                :properties false :cover-photo true :comments false}
               (secure-store/update-instance-features! store uid {:reactions true :cover-photo true})))
        (testing "a second, single-field update merges onto the first rather than clobbering it"
          (is (= {:queries true :reactions true :notifications false
                  :properties false :cover-photo true :comments false}
                 (secure-store/update-instance-features! store uid {:queries true}))))
        (testing "comments, joined the other flags later, round-trips the same way"
          (is (= {:queries true :reactions true :notifications false
                  :properties false :cover-photo true :comments true}
                 (secure-store/update-instance-features! store uid {:comments true}))))
        (testing "the removed tasks flag is ignored, not stored"
          (is (not (contains? (secure-store/update-instance-features! store uid {:tasks true}) :tasks))))
        (is (= (secure-store/instance-features store)
               (secure-store/update-instance-features! store uid {})))))))


(deftest instance-features-write-is-admin-only
  (helpers/with-store
    (fn [store]
      (let [admin  (helpers/bootstrap-admin! store)
            invite (secure-store/create-link-invite! store (:user/uid admin) :member)
            member (secure-store/consume-password-invite!
                     store (:raw-token invite)
                     {:email "member@example.com" :display-name "Member"
                      :password "a sufficiently long password"})]
        (is (= :admin-required
               (refusal #(secure-store/update-instance-features!
                           store (:user/uid member) {:queries true}))))
        (is (false? (:queries (secure-store/instance-features store))))))))


(deftest invitations-are-for-admins
  (helpers/with-store
    (fn [store]
      (let [uid    (:user/uid (helpers/bootstrap-admin! store))
            invite (:invite/uid (:invite (secure-store/create-email-invite! store uid "new@example.com" :member)))]
        (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
        (doseq [ask [#(secure-store/create-link-invite! store "ann" :member)
                     #(secure-store/create-email-invite! store "ann" "other@example.com" :member)
                     #(secure-store/list-invites store "ann")
                     #(secure-store/revoke-invite! store "ann" invite)
                     #(secure-store/resend-email-invite! store "ann" invite)]]
          (is (= :admin-required (any-refusal ask))))
        (testing "and an address that has an account is not invited"
          (is (= :conflict (any-refusal #(secure-store/create-email-invite! store uid "ANN@example.com" :member)))))))))
