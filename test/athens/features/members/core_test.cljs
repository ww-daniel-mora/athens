(ns athens.features.members.core-test
  "What the members promise."
  (:require
    [athens.features.members.core :as members]
    [cljs.test                    :refer-macros [deftest is testing]]))


(deftest the-state-of-an-invite
  (let [hours  (fn [n] (.toISOString (js/Date. (+ (js/Date.now) (* n 3600000)))))
        state  (fn [invite] (members/invite-state (merge {:invite/expires-at (hours 24)} invite)))]
    (testing "is pending until it expires"
      (is (= :pending (state {})))
      (is (= :expired (state {:invite/expires-at (hours -1)}))))
    (testing "stays what became of it, also after that time"
      (doseq [expires-at [(hours 24) (hours -1)]]
        (is (= :consumed (state {:invite/consumed-at (hours -2) :invite/expires-at expires-at})))
        (is (= :revoked (state {:invite/revoked-at (hours -2) :invite/expires-at expires-at})))))))
