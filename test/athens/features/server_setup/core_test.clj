(ns athens.features.server-setup.core-test
  (:require
    [athens.features.server-setup.core            :as server-setup]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]])
  (:import
    (clojure.lang
      ExceptionInfo)))


(def ^:private configured
  {:language-model {:address "http://a/v1" :model "small" :key "key of a" :text-cleanup true :ask false}
   :email          {:address "smtp://a:25" :sender "a@example.com" :username "a" :password "password of a"}})


(defn- with-admin
  "Calls `(f store change!)`, where `change!` changes a setup as an admin."
  [f]
  (helpers/with-store
    (fn [store]
      (let [uid (:user/uid (helpers/bootstrap-admin! store))]
        (f store #(server-setup/change! store uid configured %))))))


(deftest changing-the-setup
  (with-admin
    (fn [store change!]
      (testing "starts with no change"
        (is (= {} (server-setup/changes store))))
      (testing "keeps what is named, and answers with all changes"
        (is (= {:language-model {:model "big" :ask true}} (change! {:language-model {:model "big" :ask true}})))
        (is (= {:language-model {:model "big" :ask true :text-cleanup false} :transcription {:model "ears"}}
               (change! {:language-model {:text-cleanup false} :transcription {:model "ears"}})))
        (is (= {:language-model {:model "big" :ask true :text-cleanup false} :transcription {:model "ears"}}
               (server-setup/changes store))))
      (testing "replaces an earlier change"
        (is (= "bigger" (get-in (change! {:language-model {:model "bigger"}}) [:language-model :model]))))
      (testing "takes a change back with nil, and with the value of the configuration"
        (is (= {:language-model {:ask true}}
               (change! {:language-model {:model "small" :text-cleanup nil} :transcription {:model nil}})))
        (is (= {} (change! {:language-model {:ask false}}))))
      (testing "ignores a name that is no setting"
        (is (= {} (change! {:language-model {:colour "red"} :fluree {:address "http://b"} :transcription {:sender "b"}})))))))


(deftest a-key-is-for-one-address
  (with-admin
    (fn [_ change!]
      (testing "so a new address takes an earlier change to it away"
        (change! {:language-model {:address "http://b/v1" :key "key of b"}})
        (is (= {:language-model {:address "http://c/v1"}} (change! {:language-model {:address "http://c/v1"}}))))
      (testing "but not one that comes with the address"
        (is (= {:language-model {:address "http://d/v1" :key "key of d"}}
               (change! {:language-model {:address "http://d/v1" :key "key of d"}}))))
      (testing "and the same address leaves it"
        (is (= "key of d" (get-in (change! {:language-model {:address "http://d/v1"}}) [:language-model :key]))))
      (testing "and it goes with the way back to the address of the configuration"
        (is (= {} (change! {:language-model {:address nil}})))
        (change! {:language-model {:address "http://b/v1" :key "key of b"}})
        (is (= {} (change! {:language-model {:address "http://a/v1"}}))))
      (testing "and one that is the same as in the configuration is kept, for the other address"
        (is (= {:address "http://b/v1" :key "key of a"}
               (:language-model (change! {:language-model {:address "http://b/v1" :key "key of a"}})))))
      (testing "and so are a username and a password"
        (change! {:email {:address "smtp://b:25" :sender "b@example.com" :username "b" :password "password of b"}})
        (is (= {:address "smtp://c:25" :sender "b@example.com"} (:email (change! {:email {:address "smtp://c:25"}}))))))))


(deftest the-setup-in-force
  (testing "is the configuration when nothing is changed"
    (is (= configured (server-setup/in-force configured {}))))
  (testing "has the changes over it"
    (is (= (assoc-in (assoc configured :transcription {:model "ears"}) [:language-model :model] "big")
           (server-setup/in-force configured {:language-model {:model "big"} :transcription {:model "ears"}}))))
  (testing "keeps a false"
    (is (false? (get-in (server-setup/in-force configured {:language-model {:text-cleanup false}}) [:language-model :text-cleanup]))))
  (testing "has no key, username or password of the configuration at another address"
    (is (= {:language-model {:address "http://b/v1" :model "small" :text-cleanup true :ask false}
            :email          {:address "smtp://b:25" :sender "a@example.com" :username "b"}}
           (server-setup/in-force configured {:language-model {:address "http://b/v1"} :email {:address "smtp://b:25" :username "b"}})))))


(deftest only-an-admin-changes-the-setup
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (let [refusal #(try (server-setup/change! store % configured {:language-model {:model "big"}}) nil
                          (catch ExceptionInfo ex (:refused (ex-data ex))))]
        (testing "a member is refused"
          (is (= :admin-required (refusal "ann"))))
        (testing "so is someone who is nobody"
          (is (= :not-active (refusal "unknown"))))
        (testing "and nothing is changed"
          (is (= {} (server-setup/changes store))))))))
