(ns athens.features.instance-settings.core-test
  (:require
    [athens.features.instance-settings.core       :as instance-settings]
    [athens.features.membership.core              :as membership]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]])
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


(def ^:private all-off
  {:queries false :reactions false :notifications false
   :properties false :cover-photo false :comments false})


(deftest the-parts-of-a-new-athens
  (helpers/with-store
    (fn [store]
      (testing "are all off"
        (is (= all-off (instance-settings/parts store)))))))


(deftest switching-parts
  (helpers/with-store
    (fn [store]
      (let [uid (:user/uid (helpers/bootstrap-admin! store))]
        (testing "switches those that are named, and answers with all"
          (is (= (assoc all-off :reactions true :cover-photo true)
                 (instance-settings/switch! store uid {:reactions true :cover-photo true}))))
        (testing "leaves the others as they are"
          (is (= (assoc all-off :reactions true :cover-photo true :queries true)
                 (instance-settings/switch! store uid {:queries true})))
          (is (= (assoc all-off :reactions true :cover-photo true :queries true :comments true)
                 (instance-settings/switch! store uid {:comments true}))))
        (testing "switches each on by itself"
          (doseq [part (keys all-off)]
            (instance-settings/switch! store uid (zipmap (keys all-off) (repeat false)))
            (is (= (assoc all-off part true) (instance-settings/switch! store uid {part true})) part)
            (is (= (assoc all-off part true) (instance-settings/parts store)) part)))
        (testing "switches off with false"
          (instance-settings/switch! store uid {:queries true})
          (is (false? (:queries (instance-settings/switch! store uid {:queries false}))))
          (is (false? (:queries (instance-settings/parts store)))))
        (testing "ignores a name that is no part"
          (is (not (contains? (instance-settings/switch! store uid {:tasks true}) :tasks))))
        (is (= (instance-settings/parts store)
               (instance-settings/switch! store uid {})))))))


(deftest only-an-admin-switches-parts
  (helpers/with-store
    (fn [store]
      (let [admin  (helpers/bootstrap-admin! store)
            invite (membership/invite! store (:user/uid admin) {:kind :link :role :member :graph "first"})
            member (membership/accept!
                     store (:invite/token invite)
                     {:email "member@example.com" :display-name "Member"
                      :password "a sufficiently long password"})]
        (testing "a member is refused"
          (is (= :admin-required
                 (refusal #(instance-settings/switch! store (:user/uid member) {:queries true})))))
        (testing "so is someone who is nobody"
          (is (= :not-active
                 (refusal #(instance-settings/switch! store "unknown" {:queries true})))))
        (testing "and nothing is switched"
          (is (= all-off (instance-settings/parts store))))))))
