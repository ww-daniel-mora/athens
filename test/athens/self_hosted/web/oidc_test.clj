(ns athens.self-hosted.web.oidc-test
  (:require
    [athens.common-db                      :as common-db]
    [athens.common-events                  :as common-events]
    [athens.common-events.graph.atomic     :as atomic-graph-ops]
    [athens.common-events.resolver.atomic  :as atomic-resolver]
    [athens.self-hosted.web.oidc           :as web.oidc]
    [clojure.test                          :refer [deftest is testing]]
    [datascript.core                       :as d]))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(defn- invite!
  [conn email]
  (atomic-resolver/resolve-transact!
    conn
    (common-events/build-atomic-event
      (atomic-graph-ops/make-user-invite-op email :member nil)))
  (:user/invite-token (d/entity @conn [:user/email email])))


(defn- active-oidc-user!
  [conn email issuer subject]
  (let [token (invite! conn email)]
    (atomic-resolver/resolve-transact!
      conn
      (common-events/build-atomic-event
        (atomic-graph-ops/make-user-complete-invite-oidc-op
          token "OIDC User" issuer subject)))
    (d/entity @conn [:user/email email])))


(defn- active-password-user!
  [conn email]
  (let [token (invite! conn email)]
    (atomic-resolver/resolve-transact!
      conn
      (common-events/build-atomic-event
        (atomic-graph-ops/make-user-complete-invite-password-op
          token "Password User" "irrelevant-hash")))
    (d/entity @conn [:user/email email])))


(defn- complete-or-login
  [conn issuer email subject]
  (#'web.oidc/complete-or-login!
    {:conn conn} nil in-memory-config issuer email "Claimed Name" subject))


(deftest existing-oidc-account-is-bound-to-issuer-and-subject
  (let [conn    (common-db/create-conn)
        email   "oidc@example.com"
        issuer  "https://idp.example.com"
        subject "subject-123"
        user    (active-oidc-user! conn email issuer subject)]
    (testing "the original issuer and subject can log in"
      (is (= (:user/uid user)
             (:user/uid (complete-or-login conn issuer email subject)))))

    (testing "the same email cannot switch to another subject"
      (is (nil? (complete-or-login conn issuer email "attacker-subject"))))

    (testing "the same email and subject cannot switch to another issuer"
      (is (nil? (complete-or-login conn "https://other-idp.example.com" email subject))))))


(deftest oidc-cannot-take-over-a-password-account
  (let [conn  (common-db/create-conn)
        email "password@example.com"]
    (active-password-user! conn email)
    (is (nil? (complete-or-login conn "https://idp.example.com" email "subject-123")))))
