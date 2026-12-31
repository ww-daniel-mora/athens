(ns athens.features.api-tokens.core-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.api-tokens.core              :as api-tokens]
    [athens.lib.secrets.core                      :as secrets]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]]
    [next.jdbc                                    :as jdbc])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.time
      Instant)))


(defn- refused
  [f]
  (try (f) nil (catch ExceptionInfo ex (:refused (ex-data ex)))))


(defn- with-people
  "A store with the admin `root` and the member `ann`."
  [f]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "root" :email "root@example.com" :display-name "Root" :role :admin})
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (f store))))


(defn- remove!
  [store uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/remove! tx "root" uid)))


(deftest making-a-token
  (with-people
    (fn [store]
      (testing "returns it with the token itself"
        (let [token (api-tokens/make! store "ann" {:display-name " Automation " :access :read})]
          (is (= {:token/display-name "Automation" :token/access :read :token/status :active :token/revoked-at nil :token/last-used-at nil}
                 (dissoc token :token/uid :token/prefix :token/created-at :token/value)))
          (is (= (subs (:token/value token) 0 20) (:token/prefix token)))
          (testing "and no other answer holds it"
            (is (= [(dissoc token :token/value)] (api-tokens/mine store "ann")))
            (is (not (contains? (api-tokens/account-of store (:token/value token)) :token/value))))))
      (testing "the tokens are random, begin with athens_pat_ and differ from their hashes"
        (let [tokens (repeatedly 20 #(:token/value (api-tokens/make! store "ann" {:access :read})))
              a      (first tokens)
              b      (second tokens)]
          (is (= 20 (count (distinct tokens))))
          (is (every? #(.startsWith ^String % "athens_pat_") tokens))
          (is (every? #(> (count %) 30) tokens))
          (is (= (secrets/hash-token a) (secrets/hash-token a)))
          (is (not= (secrets/hash-token a) (secrets/hash-token b)))))
      (testing "a blank name counts as none"
        (is (nil? (:token/display-name (api-tokens/make! store "ann" {:display-name "  " :access :write}))))
        (is (nil? (:token/display-name (api-tokens/make! store "ann" {:access :write})))))
      (testing "refuses an account that is unknown or taken away"
        (is (= :not-active (refused #(api-tokens/make! store "nobody" {:access :read}))))
        (remove! store "ann")
        (is (= :not-active (refused #(api-tokens/make! store "ann" {:access :read}))))))))


(deftest your-tokens
  (with-people
    (fn [store]
      (testing "none at first"
        (is (= [] (api-tokens/mine store "ann"))))
      (let [[a b c] (vec (for [n ["c" "a" "b"]]
                           (do (Thread/sleep 5)
                               (api-tokens/make! store "ann" {:display-name n :access :write}))))]
        (api-tokens/make! store "root" {:access :read})
        (api-tokens/revoke! store "ann" (:token/uid b))
        (testing "are yours only, newest first, also the revoked ones"
          (let [mine (api-tokens/mine store "ann")]
            (is (= (map :token/uid [c b a]) (map :token/uid mine)))
            (is (= [:active :revoked :active] (map :token/status mine)))
            (is (= [false true false] (map (comp some? :token/revoked-at) mine)))
            (is (= #{:token/uid :token/prefix :token/display-name :token/access :token/status
                     :token/created-at :token/revoked-at :token/last-used-at}
                   (set (keys (first mine))))))))
      (testing "are refused to an account that was taken away"
        (remove! store "ann")
        (is (= :not-active (refused #(api-tokens/mine store "ann"))))))))


(deftest revoking-a-token
  (with-people
    (fn [store]
      (let [token (api-tokens/make! store "ann" {:access :read})
            other (api-tokens/make! store "ann" {:access :read})]
        (testing "not one of another account"
          (is (= :not-found (refused #(api-tokens/revoke! store "root" (:token/uid token)))))
          (is (some? (api-tokens/account-of store (:token/value token)))))
        (testing "stops your own at once, and only that one"
          (is (true? (api-tokens/revoke! store "ann" (:token/uid token))))
          (is (nil? (api-tokens/account-of store (:token/value token))))
          (is (some? (api-tokens/account-of store (:token/value other)))))
        (testing "refuses one that is unknown or revoked already"
          (is (= :not-found (refused #(api-tokens/revoke! store "ann" (:token/uid token)))))
          (is (= :not-found (refused #(api-tokens/revoke! store "ann" "nothing")))))
        (testing "refuses an account that was taken away"
          (remove! store "ann")
          (is (= :not-active (refused #(api-tokens/revoke! store "ann" (:token/uid other))))))))))


(deftest revoking-all-tokens
  (with-people
    (fn [store]
      (let [mine  (vec (repeatedly 5 #(:token/value (api-tokens/make! store "ann" {:access :read}))))
            roots (:token/value (api-tokens/make! store "root" {:access :read}))]
        (testing "is part of the transaction"
          (is (thrown? ExceptionInfo
                (jdbc/with-transaction [tx (:datasource store)]
                                       (api-tokens/revoke-all! tx "ann")
                                       (throw (ex-info "undo" {})))))
          (is (every? #(api-tokens/account-of store %) mine)))
        (testing "stops every token of the account, and no other"
          (is (nil? (jdbc/with-transaction [tx (:datasource store)]
                                           (api-tokens/revoke-all! tx "ann"))))
          (is (not-any? #(api-tokens/account-of store %) mine))
          (is (some? (api-tokens/account-of store roots))))))))


(deftest the-account-of-a-token
  (with-people
    (fn [store]
      (let [read  (:token/value (api-tokens/make! store "ann" {:access :read}))
            write (:token/value (api-tokens/make! store "ann" {:access :write}))]
        (testing "is the account, with what the token may do"
          (is (= (assoc (accounts/active store "ann") :token/access :read)
                 (api-tokens/account-of store read)))
          (is (= :write (:token/access (api-tokens/account-of store write)))))
        (testing "notes when the token was used, and not for the others"
          (let [other (:token/uid (api-tokens/make! store "ann" {:access :read}))
                used  (into {} (map (juxt :token/uid :token/last-used-at)) (api-tokens/mine store "ann"))]
            (is (= [other] (keys (filter (comp nil? val) used))))
            (is (every? #(< (abs (- (System/currentTimeMillis) (.toEpochMilli (Instant/parse %)))) 60000) (vals (dissoc used other))))
            (testing "to the minute, so that not every request writes"
              (api-tokens/account-of store read)
              (is (= used (into {} (map (juxt :token/uid :token/last-used-at)) (api-tokens/mine store "ann")))))
            (testing "again after a minute"
              (jdbc/execute! (:datasource store) ["UPDATE api_tokens SET last_used_at = '2026-01-31T12:00:00Z'"])
              (api-tokens/account-of store read)
              (is (= 1 (count (remove #{"2026-01-31T12:00:00Z"} (map :token/last-used-at (api-tokens/mine store "ann")))))))))
        (testing "is nil for what is no token"
          (doseq [token [nil "" "  " 7 "athens_pat_nothing" (subs read 0 20) (str read "x")]]
            (is (nil? (api-tokens/account-of store token)) (pr-str token))))
        (testing "is nil when the account was taken away, though the token was not revoked"
          (remove! store "ann")
          (is (nil? (api-tokens/account-of store read))))))))


(deftest lending-a-token
  (with-people
    (fn [store]
      (testing "gives a token of the account that can only read, and returns what the function returns"
        (is (= ["ann" :read "athens_pat_"]
               (api-tokens/lend store "ann" (fn [token]
                                              (let [account (api-tokens/account-of store token)]
                                                [(:user/uid account) (:token/access account) (subs token 0 11)]))))))
      (testing "stops the token when the function returns"
        (is (nil? (api-tokens/account-of store (api-tokens/lend store "ann" identity)))))
      (testing "stops it when the function throws"
        (let [lent (atom nil)]
          (is (thrown? ExceptionInfo (api-tokens/lend store "ann" #(do (reset! lent %) (throw (ex-info "no" {}))))))
          (is (nil? (api-tokens/account-of store @lent)))))
      (testing "leaves another lent token working"
        (api-tokens/lend store "ann" (fn [first-token]
                                       (is (not= first-token (api-tokens/lend store "ann" identity)))
                                       (is (= "ann" (:user/uid (api-tokens/account-of store first-token)))))))
      (testing "lists none"
        (api-tokens/lend store "ann" (fn [_] (is (= [] (api-tokens/mine store "ann"))))))
      (testing "gives one that works in this store only, and not for an account that is taken away"
        (api-tokens/lend store "ann" (fn [token]
                                       (with-people #(is (nil? (api-tokens/account-of % token))))
                                       (remove! store "ann")
                                       (is (nil? (api-tokens/account-of store token)))))))))
