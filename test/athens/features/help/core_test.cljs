(ns athens.features.help.core-test
  "What the help promises. Uses only its public functions."
  (:require
    [athens.features.help.core :as help]
    [cljs.test                 :refer-macros [deftest is testing]]
    [day8.re-frame.test        :refer-macros [run-test-sync]]
    [re-frame.core             :as rf]
    [re-frame.db               :as rf-db]
    [reagent.core              :as r]))


(defn- with-app-state
  "Runs `check` on this app state."
  [state check]
  (run-test-sync
    (reset! rf-db/app-db state)
    (rf/clear-subscription-cache!)
    (check)))


(deftest toggling-the-help
  (with-app-state
    {}
    (fn []
      (testing "opens a closed help"
        (help/toggle!)
        (is (true? (help/open?))))
      (testing "closes it when it is open"
        (help/toggle!)
        (is (false? (help/open?))))
      (testing "opens it again after that"
        (help/toggle!)
        (is (true? (help/open?)))))))


(deftest toggling-the-help-in-a-running-app
  (with-app-state
    {:athena/open true, :settings/open? false}
    (fn []
      (testing "opens and closes it as well"
        (help/toggle!)
        (is (true? (help/open?)))
        (help/toggle!)
        (is (false? (help/open?))))
      (testing "leaves the rest of the app state alone"
        (is (= {:athena/open true, :settings/open? false}
               (select-keys @rf-db/app-db [:athena/open :settings/open?])))))))


(deftest asking-whether-the-help-is-open
  (testing "says no for an empty app state"
    (with-app-state {} #(is (false? (help/open?)))))
  (testing "says no for an app state that has never heard of the help"
    (with-app-state {:athena/open true, :settings/open? true} #(is (false? (help/open?))))))


(deftest a-view-of-the-help
  (with-app-state
    {}
    (fn []
      (let [answers (atom [])
            view    (r/track! #(swap! answers conj (help/open?)))]
        (testing "follows it as it opens and closes"
          (help/toggle!)
          (r/flush)
          (help/toggle!)
          (r/flush)
          (is (= [false true false] @answers)))
        (testing "stays still when something else changes, closed or open"
          (swap! rf-db/app-db assoc :athena/open true)
          (r/flush)
          (is (= [false true false] @answers))
          (help/toggle!)
          (r/flush)
          (swap! rf-db/app-db assoc :athena/open false)
          (r/flush)
          (is (= [false true false true] @answers)))
        (r/dispose! view)))))
