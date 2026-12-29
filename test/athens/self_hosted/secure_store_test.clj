(ns athens.self-hosted.secure-store-test
  (:require
    [athens.self-hosted.secure-store              :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                  :refer [deftest is testing]])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- domain-error
  [f]
  (try
    (f)
    nil
    (catch ExceptionInfo ex
      (:secure-store/error (ex-data ex)))))


(deftest api-token-material-is-random-hashed-and-safely-identifiable
  (let [tokens (repeatedly 20 secure-store/generate-api-token)
        a      (first tokens)
        b      (second tokens)
        prefix (secure-store/api-token-display-prefix a)]
    (is (= 20 (count (distinct tokens))))
    (is (every? #(.startsWith ^String % "athens_pat_") tokens))
    (is (every? #(> (count %) 30) tokens))
    (is (= (secure-store/hash-token a) (secure-store/hash-token a)))
    (is (not= (secure-store/hash-token a) (secure-store/hash-token b)))
    (is (.startsWith ^String a prefix))
    (is (< (count prefix) (count a)))))


(deftest bootstrap-and-password-authentication
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)]
        (is (= :admin (:user/role admin)))
        (is (= (:user/uid admin)
               (:user/uid (secure-store/authenticate-password
                            store " ADMIN@example.com "
                            "correct horse battery staple"))))
        (is (nil? (secure-store/authenticate-password store "not-an-email" "wrong")))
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


(deftest an-invitation-works-only-while-its-maker-is-an-admin
  (helpers/with-store
    (fn [store]
      (let [first-admin (:user/uid (helpers/bootstrap-admin! store))
            join        (fn [raw-token email]
                          (secure-store/consume-password-invite!
                            store raw-token
                            {:email email :display-name "Someone" :password "a sufficiently long password"}))
            new-admin   (fn [email]
                          (:user/uid (join (:raw-token (secure-store/create-link-invite! store first-admin :admin)) email)))
            invite-by   #(:raw-token (secure-store/create-link-invite! store % :admin))]
        (testing "not after that admin was taken away"
          (let [removed (new-admin "removed@example.com")
                kept    (invite-by removed)
                another (invite-by removed)]
            (secure-store/revoke-account! store first-admin removed)
            (is (= :invite-unavailable (domain-error #(join kept "again@example.com"))))
            (is (= :invite-unavailable
                   (domain-error #(secure-store/consume-oidc-invite!
                                    store another {:email "other@example.com" :display-name "Someone"
                                                   :issuer "https://id.example.com" :subject "again"}))))))
        (testing "not after that admin was made a member"
          (let [demoted (new-admin "demoted@example.com")
                kept    (invite-by demoted)]
            (secure-store/update-account! store first-admin demoted {:role :member})
            (is (= :invite-unavailable (domain-error #(join kept "second@example.com"))))))
        (testing "and the invitations of others still work"
          (is (= :admin (:user/role (join (invite-by first-admin) "third@example.com")))))))))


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


(deftest last-active-admin-is-preserved
  "The sole admin acting on themselves now hits the self-target guard
  (below) before ever reaching last-active-admin?'s own :last-admin
  check - structurally, update-account!/revoke-account! only reach that
  check when actor and target are the same account anyway (require-
  admin! already forces the actor to be an active admin, and
  last-active-admin? only fires when there's exactly one such account
  total, so a distinct actor/target pair can never trigger it). The
  invariant this test protects - the last admin can never be locked
  out - still holds, just entirely via self-target now; last-
  active-admin?/:last-admin stays in place as defense-in-depth."
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)
            uid   (:user/uid admin)]
        (is (= :self-target
               (domain-error #(secure-store/update-account! store uid uid {:role :member}))))
        (is (= :self-target
               (domain-error #(secure-store/revoke-account! store uid uid))))))))


(deftest self-targeting-is-always-rejected
  "Distinct from last-active-admin-is-preserved above: this holds even
  with other active admins around - self-revoke/self-demote is never a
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
               (domain-error #(secure-store/update-account! store uid uid {:role :member}))))
        (is (= :self-target
               (domain-error #(secure-store/revoke-account! store uid uid))))))))


(deftest personal-access-token-lifecycle-is-account-scoped
  (helpers/with-store
    (fn [store]
      (let [admin (helpers/bootstrap-admin! store)
            uid   (:user/uid admin)
            token (secure-store/create-api-token! store uid {:display-name "Automation" :access :read})]
        (is (= uid (:user/uid
                     (secure-store/active-api-token-account store (:token/value token)))))
        (is (= 1 (count (secure-store/own-api-tokens store uid))))
        (is (true? (secure-store/revoke-api-token! store uid (:token/uid token))))
        (is (nil? (secure-store/active-api-token-account store (:token/value token))))))))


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
               (domain-error #(secure-store/update-instance-features!
                                store (:user/uid member) {:queries true}))))
        (is (false? (:queries (secure-store/instance-features store))))))))


(deftest password-length
  (doseq [password [nil "" "1234567" (apply str (repeat 257 "a"))]]
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"8 to 256" (secure-store/hash-password password))))
  (is (string? (secure-store/hash-password "12345678"))))
