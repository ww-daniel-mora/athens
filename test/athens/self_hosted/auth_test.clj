(ns athens.self-hosted.auth-test
  (:require
    [athens.common-db        :as common-db]
    [athens.self-hosted.auth :as auth]
    [clojure.test            :as t :refer [deftest is testing]]
    [datascript.core         :as d]))


(deftest generate-api-token-produces-high-entropy-distinct-values
  (testing "every call produces a distinct, prefixed, sufficiently long token -
            SecureRandom-backed, not something guessable/repeatable"
    (let [tokens (repeatedly 20 auth/generate-api-token)]
      (is (every? #(.startsWith ^String % "athens_pat_") tokens))
      (is (= 20 (count (distinct tokens))))
      (is (every? #(> (count %) 30) tokens)))))


(deftest hash-api-token-is-deterministic-and-distinct-per-input
  (testing "hashing the same raw token twice gives the same hash (needed for
            lookup-by-hash to work at all); different tokens hash differently"
    (let [a (auth/generate-api-token)
          b (auth/generate-api-token)]
      (is (= (auth/hash-api-token a) (auth/hash-api-token a)))
      (is (not= (auth/hash-api-token a) (auth/hash-api-token b))))))


(deftest api-token-display-prefix-never-reveals-the-full-secret
  (testing "the display prefix is a short, fixed-length slice - long enough to
            tell tokens apart, short enough not to be most of the secret"
    (let [token  (auth/generate-api-token)
          prefix (auth/api-token-display-prefix token)]
      (is (.startsWith ^String token prefix))
      (is (< (count prefix) (count token))))))


(deftest active-api-token-account-resolves-live-and-rejects-revoked-or-wrong
  (testing "active-api-token-account requires BOTH the token and its owning
            account to be :active, re-checked against db every call - not a
            cached resolution"
    (let [conn      (common-db/create-conn)
          raw-token (auth/generate-api-token)
          token-uid "tok-1"]
      (d/transact! conn [{:user/uid "user-1" :user/email "u@example.com"
                          :user/display-name "User" :user/role :member
                          :user/status :active}])
      (d/transact! conn [{:api-token/uid    token-uid
                          :api-token/user   [:user/uid "user-1"]
                          :api-token/hash   (auth/hash-api-token raw-token)
                          :api-token/prefix (auth/api-token-display-prefix raw-token)
                          :api-token/status :active}])

      (testing "the correct raw token resolves the owning, active account"
        (is (= "user-1" (:user/uid (auth/active-api-token-account @conn raw-token)))))

      (testing "a wrong/unknown token resolves nothing"
        (is (nil? (auth/active-api-token-account @conn (auth/generate-api-token)))))

      (testing "a revoked token no longer resolves, even though the account is still active"
        (d/transact! conn [{:api-token/uid token-uid :api-token/status :revoked}])
        (is (nil? (auth/active-api-token-account @conn raw-token))))

      (testing "reactivating the token but revoking the account still resolves nothing"
        (d/transact! conn [{:api-token/uid token-uid :api-token/status :active}
                           {:user/uid "user-1" :user/status :revoked}])
        (is (nil? (auth/active-api-token-account @conn raw-token)))))))
