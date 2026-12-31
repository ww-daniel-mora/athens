(ns athens.features.connected-agents.core-test
  (:require
    [athens.features.connected-agents.core        :as connected-agents]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]])
  (:import
    (java.time
      Duration
      Instant)))


(def ^:private start "2026-01-31T12:00:00Z")


(defn- with-people
  "Calls `f` with a store that has `ann` and `bob`, and a function that lets this many seconds pass."
  [f]
  (helpers/with-store
    (fn [store]
      (doseq [uid ["ann" "bob"]]
        (helpers/insert-account! store {:uid uid :email (str uid "@example.com") :display-name uid}))
      (let [time (atom (Instant/parse start))]
        (with-redefs [connected-agents/now (fn [] @time)]
          (f store #(swap! time (fn [^Instant now] (.plus now (Duration/ofSeconds %))))))))))


(deftest an-agent-that-used-athens
  (with-people
    (fn [store pass!]
      (testing "is nobody at first"
        (is (= [] (connected-agents/mine store "ann"))))
      (testing "is listed with its name, what it may do and when"
        (is (nil? (connected-agents/saw! store "ann" {:client "c-1" :access :read :name "Claude"})))
        (is (= [{:agent/client "c-1" :agent/name "Claude" :agent/access :read :agent/last-used-at start}]
               (connected-agents/mine store "ann"))))
      (testing "is not listed for anyone else"
        (is (= [] (connected-agents/mine store "bob"))))
      (testing "keeps its time for a minute, and has the new one after that"
        (pass! 59)
        (connected-agents/saw! store "ann" {:client "c-1" :access :read})
        (is (= [start] (map :agent/last-used-at (connected-agents/mine store "ann"))))
        (pass! 2)
        (connected-agents/saw! store "ann" {:client "c-1" :access :read})
        (is (= ["2026-01-31T12:01:01Z"] (map :agent/last-used-at (connected-agents/mine store "ann")))))
      (testing "keeps its name when it does not say it again, and has a new one or a new access at once"
        (doseq [silent [nil "" " \n "]]
          (connected-agents/saw! store "ann" {:client "c-1" :access :read :name silent})
          (is (= ["Claude"] (map :agent/name (connected-agents/mine store "ann")))))
        (connected-agents/saw! store "ann" {:client "c-1" :access :write :name "Claude 2"})
        (is (= [["Claude 2" :write]] (map (juxt :agent/name :agent/access) (connected-agents/mine store "ann")))))
      (testing "stands below one that used Athens later"
        (pass! 1)
        (connected-agents/saw! store "ann" {:client "a-2" :access :read})
        (pass! 1)
        (connected-agents/saw! store "ann" {:client "b-3" :access :read})
        (is (= [["b-3" nil] ["a-2" nil] ["c-1" "Claude 2"]]
               (map (juxt :agent/client :agent/name) (connected-agents/mine store "ann")))))
      (testing "leaves the list after 30 days, and comes back when it returns"
        (pass! (* 30 24 3600))
        (is (= ["b-3"] (map :agent/client (connected-agents/mine store "ann"))))
        (pass! 1)
        (is (= [] (connected-agents/mine store "ann")))
        (connected-agents/saw! store "ann" {:client "c-1" :access :read})
        (is (= [["c-1" "Claude 2"]] (map (juxt :agent/client :agent/name) (connected-agents/mine store "ann"))))))))


(deftest the-name-of-an-agent
  (with-people
    (fn [store _pass!]
      (testing "is one line of 100 characters at most"
        (doseq [[given shown] {" Two\n\u0007 lines " "Two lines"
                               (apply str (repeat 101 "ä")) (apply str (repeat 100 "ä"))}]
          (connected-agents/saw! store "ann" {:client "c-1" :access :read :name given})
          (is (= [shown] (map :agent/name (connected-agents/mine store "ann")))))))))
