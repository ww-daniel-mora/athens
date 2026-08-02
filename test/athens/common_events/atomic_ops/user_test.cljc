(ns athens.common-events.atomic-ops.user-test
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events             :as common-events]
    [athens.common-events.fixture      :as fixture]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [clojure.test                      :as t]
    [datascript.core                   :as d]))


(t/use-fixtures :each (partial fixture/integration-test-fixture []))


(defn- user-by-email
  [email]
  (let [db  @@fixture/connection
        eid (common-db/e-by-av db :user/email email)]
    (when eid
      (d/entity db eid))))


(t/deftest user-invite-atomic-test
  (t/testing "user/invite creates an invited user with a fresh token"
    (let [email "alice@example.com"]
      (t/is (nil? (user-by-email email)))
      (-> (atomic-graph-ops/make-user-invite-op email :member nil)
          fixture/op-resolve-transact!)
      (let [user (user-by-email email)]
        (t/is (some? user))
        (t/is (= :member (:user/role user)))
        (t/is (= :invited (:user/status user)))
        (t/is (some? (:user/invite-token user)))
        (t/is (nil? (:user/invited-by user))))))

  (t/testing "user/invite rejects a duplicate email"
    (let [email "bob@example.com"]
      (-> (atomic-graph-ops/make-user-invite-op email :member nil)
          fixture/op-resolve-transact!)
      (t/is (thrown-with-msg?
              #?(:clj clojure.lang.ExceptionInfo :cljs js/Error)
              #"already exists"
              (-> (atomic-graph-ops/make-user-invite-op email :admin nil)
                  fixture/op-resolve-transact!)))))

  (t/testing "user/invite with an inviter resolves the :user/invited-by ref"
    (let [admin-email  "admin@example.com"
          member-email "member@example.com"]
      (-> (atomic-graph-ops/make-user-invite-op admin-email :admin nil)
          fixture/op-resolve-transact!)
      (let [admin-uid (:user/uid (user-by-email admin-email))]
        (-> (atomic-graph-ops/make-user-invite-op member-email :member admin-uid)
            fixture/op-resolve-transact!)
        (t/is (= admin-uid (-> (user-by-email member-email) :user/invited-by :user/uid)))))))


(t/deftest user-invite-resolves-identically-on-every-replica
  (let [conn-a (common-db/create-conn)
        conn-b (common-db/create-conn)
        op     (atomic-graph-ops/make-user-invite-op "replica@example.com" :member nil)
        event  (common-events/build-atomic-event op)]
    (atomic-resolver/resolve-transact! conn-a event)
    (atomic-resolver/resolve-transact! conn-b event)
    (let [user-a (d/entity @conn-a [:user/email "replica@example.com"])
          user-b (d/entity @conn-b [:user/email "replica@example.com"])]
      (t/is (= (get-in op [:op/args :user/uid]) (:user/uid user-a) (:user/uid user-b)))
      (t/is (= (get-in op [:op/args :user/invite-token])
               (:user/invite-token user-a)
               (:user/invite-token user-b))))))


(t/deftest user-complete-invite-password-atomic-test
  (t/testing "user/complete-invite (password) activates the user and consumes the token"
    (let [email "carol@example.com"]
      (-> (atomic-graph-ops/make-user-invite-op email :member nil)
          fixture/op-resolve-transact!)
      (let [token (:user/invite-token (user-by-email email))]
        (-> (atomic-graph-ops/make-user-complete-invite-password-op token "Carol" "hashed-password")
            fixture/op-resolve-transact!)
        (let [user (user-by-email email)]
          (t/is (= :active (:user/status user)))
          (t/is (= :password (:user/auth-method user)))
          (t/is (= "Carol" (:user/display-name user)))
          (t/is (= "hashed-password" (:user/password-hash user)))
          ;; Single-use: the token is retracted on completion.
          (t/is (nil? (:user/invite-token user)))))))

  (t/testing "user/complete-invite rejects an unknown token"
    (t/is (thrown-with-msg?
            #?(:clj clojure.lang.ExceptionInfo :cljs js/Error)
            #"Invalid or already-used"
            (-> (atomic-graph-ops/make-user-complete-invite-password-op "not-a-real-token" "Nobody" "hash")
                fixture/op-resolve-transact!)))))


(t/deftest user-complete-invite-oidc-atomic-test
  (t/testing "user/complete-invite (oidc) activates the user with issuer/subject, no password"
    (let [email "dave@example.com"]
      (-> (atomic-graph-ops/make-user-invite-op email :admin nil)
          fixture/op-resolve-transact!)
      (let [token (:user/invite-token (user-by-email email))]
        (-> (atomic-graph-ops/make-user-complete-invite-oidc-op
              token "Dave" "https://idp.example.com" "idp-subject-123")
            fixture/op-resolve-transact!)
        (let [user (user-by-email email)]
          (t/is (= :active (:user/status user)))
          (t/is (= :oidc (:user/auth-method user)))
          (t/is (= "https://idp.example.com" (:user/oidc-issuer user)))
          (t/is (= "idp-subject-123" (:user/oidc-subject user)))
          (t/is (nil? (:user/password-hash user))))))))


(t/deftest user-update-role-atomic-test
  (t/testing "user/update-role changes an existing user's role"
    (let [email "erin@example.com"]
      (-> (atomic-graph-ops/make-user-invite-op email :member nil)
          fixture/op-resolve-transact!)
      (let [uid (:user/uid (user-by-email email))]
        (-> (atomic-graph-ops/make-user-update-role-op uid :admin)
            fixture/op-resolve-transact!)
        (t/is (= :admin (:user/role (user-by-email email)))))))

  (t/testing "user/update-role rejects an unknown uid"
    (t/is (thrown-with-msg?
            #?(:clj clojure.lang.ExceptionInfo :cljs js/Error)
            #"User not found"
            (-> (atomic-graph-ops/make-user-update-role-op "not-a-real-uid" :admin)
                fixture/op-resolve-transact!)))))


(t/deftest user-revoke-atomic-test
  (t/testing "user/revoke marks an existing user as revoked"
    (let [email "frank@example.com"]
      (-> (atomic-graph-ops/make-user-invite-op email :member nil)
          fixture/op-resolve-transact!)
      (let [uid (:user/uid (user-by-email email))]
        (-> (atomic-graph-ops/make-user-revoke-op uid)
            fixture/op-resolve-transact!)
        (t/is (= :revoked (:user/status (user-by-email email)))))))

  (t/testing "user/revoke rejects an unknown uid"
    (t/is (thrown-with-msg?
            #?(:clj clojure.lang.ExceptionInfo :cljs js/Error)
            #"User not found"
            (-> (atomic-graph-ops/make-user-revoke-op "not-a-real-uid")
                fixture/op-resolve-transact!)))))
