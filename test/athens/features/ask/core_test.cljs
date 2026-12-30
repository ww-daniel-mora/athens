(ns athens.features.ask.core-test
  "What asking about the notes promises. This file plays the server."
  (:require
    [athens.features.ask.core     :as ask]
    [athens.features.graphs.core  :as graphs]
    [athens.features.session.core :as session]
    [cljs.test                    :refer-macros [deftest is testing]]
    [day8.re-frame.test           :as rf-test]
    [re-frame.core                :as rf]))


(def ^:private asked (atom []))


(rf/reg-event-db
  ::start
  (fn [_ [_ services]]
    (session/signed-in {} (session/read-answer (merge {:user {:uid "me" :displayName "Daniel"}} services)))))


(defn- answer!
  "The server answers a request."
  [{:keys [read all? on-success]} json]
  (rf/dispatch (conj on-success (cond all? (mapv read json) read (read json) :else json))))


(defn- fail!
  [{:keys [on-failure]} error]
  (rf/dispatch (conj on-failure error)))


(defn- sent
  "The requests with this path, the oldest first."
  [path]
  (filterv #(= path (:path %)) @asked))


(def ^:private last-question #(peek (sent "/answers")))


(defn- at-once
  "Calls `f` without the pause in which find waits for someone who types."
  [f]
  (let [wait js/setTimeout]
    (set! js/setTimeout (fn [g] (g)))
    (try (f) (finally (set! js/setTimeout wait)))))


(defn- with-ask
  "Calls `f` with someone signed in. `agents` is what agents may do in the graph."
  [{:keys [services agents] :or {services {:ask {:model "Small" :host "models.test"} :searchByMeaningEnabled true} agents "read"}} f]
  (rf-test/run-test-sync
    (reset! asked [])
    (rf/reg-fx :api #(swap! asked conj %))
    (rf/reg-fx :toast (fn [_]))
    (rf/dispatch [::start services])
    (rf/dispatch (graphs/load))
    (answer! (peek @asked) [{:uid "first" :name "Notes" :color "blue" :role "owner"
                             :address "/"
                             :agentAccess agents :people []}])
    (f)))


(def ^:private block
  {:uid "b1" :string "The boiler cost 240 euros." :page {:uid "p1" :title "Boiler"} :path []})


(def ^:private answered
  {:text "It cost 240 euros [1]." :blocks [block]})


(deftest where-someone-can-ask
  (testing "is a server with a model, and a graph that is open to agents"
    (with-ask {} #(is (true? (ask/enabled?))))
    (with-ask {:agents "write"} #(is (true? (ask/enabled?)))))
  (testing "is not a graph that is closed to them, or a server without a model"
    (doseq [without [{:agents "none"} {:services {:ask nil}} {:services {}}]]
      (with-ask without
        (fn []
          (is (false? (ask/enabled?)))
          (ask/ask! "What did the boiler cost?")
          (is (nil? (ask/question)))
          (is (empty? (sent "/answers"))))))))


(deftest a-question
  (testing "is sent without the space around it, with the day of today"
    (with-ask {}
      (fn []
        (ask/ask! "  What did the boiler cost? ")
        (is (= "What did the boiler cost?" (:question (:body (last-question)))))
        (is (re-find #"^\w+ \d\d, \d{4}$" (:today (:body (last-question)))))
        (is (= {:text "What did the boiler cost?" :stage :working}
               (select-keys (ask/question) [:text :stage :found :answer]))))))
  (testing "that is blank is none"
    (with-ask {} (fn [] (ask/ask! "  ") (is (nil? (ask/question))))))
  (testing "shows what fits while the model reads, and then the answer with its blocks"
    (with-ask {}
      (fn []
        (at-once #(ask/ask! "What did the boiler cost?"))
        (let [{:keys [read on-success]} (peek (sent "/blocks"))]
          (rf/dispatch (conj on-success (read {:data [block]}))))
        (is (= [["b1" "Boiler"]] (map (juxt :block/open (comp :node/title :block/page)) (:found (ask/question)))))
        (is (= :working (:stage (ask/question))))
        (answer! (last-question) answered)
        (is (= {:stage  :answered
                :answer {:text   "It cost 240 euros [1]."
                         :blocks [{:uid "b1" :string "The boiler cost 240 euros." :page "Boiler"}]}}
               (select-keys (ask/question) [:stage :answer]))))))
  (testing "that no note fits has an answer without a text"
    (with-ask {}
      (fn []
        (ask/ask! "Who is the king?")
        (answer! (last-question) {:text nil :blocks []})
        (is (= [:answered {:text nil :blocks []}] ((juxt :stage :answer) (ask/question))))
        (ask/look-further!)
        (is (= 1 (count (sent "/answers"))) "and there is nothing to look further from")))))


(deftest a-failure
  (testing "has the words of the server, and the question can be asked again"
    (with-ask {}
      (fn []
        (ask/ask! "What did the boiler cost?")
        (fail! (last-question) {:status 503 :body {:detail "The language model did not answer."}})
        (is (= [:failed "The language model did not answer."] ((juxt :stage :problem) (ask/question))))
        (ask/ask! "What did the boiler cost?")
        (is (= [:working nil] ((juxt :stage :problem) (ask/question))))))))


(deftest looking-further
  (testing "sends the first answer along, which stays until the fuller one is there"
    (with-ask {}
      (fn []
        (ask/ask! "What did the boiler cost?")
        (answer! (last-question) answered)
        (ask/look-further!)
        (is (= {:text "It cost 240 euros [1]." :blocks ["b1"]} (:before (:body (last-question)))))
        (is (= [:answered :working "It cost 240 euros [1]."]
               ((juxt :stage :further (comp :text :answer)) (ask/question))))
        (ask/look-further!)
        (is (= 2 (count (sent "/answers"))) "once at a time")
        (answer! (last-question) {:text "240 euros, and 60 for the man." :blocks []})
        (is (= [:answered :done "240 euros, and 60 for the man."]
               ((juxt :stage :further (comp :text :answer)) (ask/question)))))))
  (testing "that fails leaves the first answer"
    (with-ask {}
      (fn []
        (ask/ask! "What did the boiler cost?")
        (answer! (last-question) answered)
        (ask/look-further!)
        (fail! (last-question) {:status 0})
        (is (= [:answered :failed "It cost 240 euros [1]."]
               ((juxt :stage :further (comp :text :answer)) (ask/question))))))))


(deftest stopping
  (testing "drops a question without an answer, and what comes for it later"
    (with-ask {}
      (fn []
        (ask/ask! "What did the boiler cost?")
        (ask/stop!)
        (is (nil? (ask/question)))
        (answer! (last-question) answered)
        (is (nil? (ask/question))))))
  (testing "leaves the first answer when the model looks further"
    (with-ask {}
      (fn []
        (ask/ask! "What did the boiler cost?")
        (answer! (last-question) answered)
        (let [first-answer (ask/question)]
          (ask/look-further!)
          (ask/stop!)
          (answer! (last-question) {:text "Something else." :blocks []})
          (is (= (dissoc first-answer :id) (dissoc (ask/question) :id)))
          (ask/stop!)
          (is (= (dissoc first-answer :id) (dissoc (ask/question) :id)))))))
  (testing "is also what a new question does to the one before"
    (with-ask {}
      (fn []
        (ask/ask! "What did the boiler cost?")
        (let [before (last-question)]
          (ask/ask! "Who mends it?")
          (answer! before answered)
          (is (= ["Who mends it?" :working] ((juxt :text :stage) (ask/question)))))))))
