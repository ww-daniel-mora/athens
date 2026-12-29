(ns athens.self-hosted.secure-store-test
  (:require
    [athens.features.membership.core              :as membership]
    [athens.self-hosted.secure-store              :as secure-store]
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
            invite (membership/invite! store (:user/uid admin) {:kind :link :role :member})
            member (membership/accept!
                     store (:invite/token invite)
                     {:email "member@example.com" :display-name "Member"
                      :password "a sufficiently long password"})]
        (is (= :admin-required
               (refusal #(secure-store/update-instance-features!
                           store (:user/uid member) {:queries true}))))
        (is (false? (:queries (secure-store/instance-features store))))))))
