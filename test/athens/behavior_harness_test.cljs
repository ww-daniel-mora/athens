(ns athens.behavior-harness-test
  (:require
    [athens.behavior-harness :as harness]
    [cljs.test :refer [async deftest is]]
    [re-frame.core :as rf]))


(deftest an-edit-that-waits-in-the-queue-is-not-synced
  (async done
         (rf/reg-event-fx ::edit (fn [_ _] {}))
         (rf/reg-event-fx ::after (fn [_ _] (js/setTimeout #(do (is (harness/synced?)) (done)) 0) {}))
         (rf/dispatch [::edit])
         (is (not (harness/synced?)))
         (rf/dispatch [::after])))
