(ns athens.features.connected-agents.view-test
  "What the card of your connected agents draws and asks for."
  (:require
    [athens.card-stage                     :as stage]
    [athens.features.connected-agents.view :as view]
    [cljs.test                             :refer-macros [async deftest is testing]]))


(deftest the-card
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (stage/drawn
               [view/card]
               (fn [el]
                 (testing "asks for your agents when it appears, and draws nothing before"
                   (is (= [[:get "/agents" nil]] (stage/request)))
                   (is (= "" (stage/text el))))
                 (-> (stage/answer! "/agents" [])
                     (.then (fn []
                              (testing "draws nothing when there are none"
                                (is (= "" (stage/text el))))
                              (stage/answer! "/agents" [{:agent/client "c-1" :agent/name "Claude" :agent/last-used-at "2020-01-31T12:00:00Z"}
                                                        {:agent/client "c-2" :agent/last-used-at "2020-01-30T12:00:00Z"}
                                                        {:agent/client "" :agent/last-used-at "2020-01-29T12:00:00Z"}])))
                     (.then (fn []
                              (testing "draws each with its name, or what the provider calls it, and when it was here"
                                (is (= ["ClaudeLast used: 31. January 2020" "c-2Last used: 30. January 2020" "An agentLast used: 29. January 2020"]
                                       (map #(second (re-find #"^(.*?2020)" (.-textContent %))) (stage/all el "li")))))
                              (testing "says how to disconnect one"
                                (is (= 1 (count (stage/named el "a" "How to disconnect")))))
                              (stage/refuse! "/agents" "Not now.")))
                     (.then #(testing "says why the server refused"
                               (is (re-find #"Not now\." (stage/text el))))))))))))
