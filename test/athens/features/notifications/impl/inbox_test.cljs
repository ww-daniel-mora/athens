(ns athens.features.notifications.impl.inbox-test
  "Which arrivals may make a toast or a browser notification. Delivery is not
  reachable through the front door."
  (:require
    [athens.features.notifications.impl.inbox :as inbox]
    [cljs.test :refer-macros [deftest is testing]]))


(def ^:private arrival
  {:type :mention :read? false :archived? false})


(deftest a-loud-arrival
  (testing "is one in the inbox, of a type that is not muted"
    (is (true? (inbox/loud? arrival {}))))
  (testing "is never an archived one"
    (is (false? (inbox/loud? (assoc arrival :archived? true) {}))))
  (testing "is never one of a type not known here"
    (is (false? (inbox/loud? (assoc arrival :type nil) {}))))
  (testing "is never one of a muted type"
    (is (false? (inbox/loud? arrival {:notifications {:types {:mentions false}}})))))
