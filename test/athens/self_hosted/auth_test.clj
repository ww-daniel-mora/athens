(ns athens.self-hosted.auth-test
  (:require
    [athens.self-hosted.auth :as auth]
    [clojure.test            :as t :refer [deftest is testing]]))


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
