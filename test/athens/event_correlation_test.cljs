(ns athens.event-correlation-test
  (:require
    [athens.event-correlation :as event-correlation]
    [cljs.test                :refer-macros [deftest is testing use-fixtures]]))


(defn- reset-state!
  []
  (reset! event-correlation/in-flight []))


(use-fixtures :each {:before reset-state! :after reset-state!})


(deftest current-is-nil-when-nothing-in-flight-test
  (testing "no tracked events - current is nil, not an exception"
    (is (nil? (event-correlation/current)))))


(deftest track-and-untrack-round-trip-test
  (testing "tracking then untracking the only in-flight id returns to empty"
    (event-correlation/track! "event-1")
    (is (= "event-1" (event-correlation/current)))
    (event-correlation/untrack! "event-1")
    (is (nil? (event-correlation/current)))))


(deftest current-is-most-recently-started-still-in-flight-test
  (testing "multiple concurrent in-flight events - current is the most
            recently started one still in flight, not necessarily the
            last one tracked overall (an earlier one may still be
            in flight after a later one completes)"
    (event-correlation/track! "event-1")
    (event-correlation/track! "event-2")
    (is (= "event-2" (event-correlation/current))
        "event-2 started after event-1 and is still in flight")
    (event-correlation/untrack! "event-2")
    (is (= "event-1" (event-correlation/current))
        "event-2 completed - event-1 is the only one left in flight")))


(deftest untrack-of-a-non-topmost-id-does-not-disturb-current-test
  (testing "untracking an id that isn't the most recent leaves current pointed
            at whichever id is still most-recently-started - covers the
            genuinely-concurrent case where events don't resolve in the
            order they started"
    (event-correlation/track! "event-1")
    (event-correlation/track! "event-2")
    (event-correlation/track! "event-3")
    (event-correlation/untrack! "event-1")
    (is (= "event-3" (event-correlation/current))
        "event-1 (not the most recent) completed first - event-3 is still current")
    (event-correlation/untrack! "event-3")
    (is (= "event-2" (event-correlation/current)))))


(deftest untrack-of-an-untracked-id-is-a-no-op-test
  (testing "untracking an id that was never tracked doesn't throw or disturb state"
    (event-correlation/track! "event-1")
    (event-correlation/untrack! "never-tracked")
    (is (= "event-1" (event-correlation/current)))))
