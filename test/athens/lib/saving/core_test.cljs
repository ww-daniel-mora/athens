(ns athens.lib.saving.core-test
  "What saving promises."
  (:require
    [athens.lib.saving.core :as saving]
    [cljs.test              :refer-macros [async deftest is testing use-fixtures]]
    [re-frame.core          :as rf]
    [re-frame.db            :as rf-db]
    [reagent.core           :as r]))


(def ^:private asked (atom []))
(def ^:private answers (atom []))


(use-fixtures :each
  {:before (fn []
             (reset! rf-db/app-db {:other "stays"})
             (reset! asked [])
             (reset! answers []))
   :after  #(reset! rf-db/app-db {})})


(rf/reg-event-fx ::done (fn [_ event] (swap! answers conj event) {}))
(rf/reg-event-fx ::refused (fn [_ event] (swap! answers conj event) {}))


(defn- save!
  "Sends a change with this path, as an event would."
  [path]
  (let [{:keys [db api]} (saving/save @rf-db/app-db {:method     :patch
                                                     :path       path
                                                     :on-success [::done path]
                                                     :on-failure [::refused path]})]
    (reset! rf-db/app-db db)
    (swap! asked conj api)))


(defn- answer!
  "Answers the change with this number."
  [n kind answer]
  (rf/dispatch-sync (conj (kind (nth @asked n)) answer)))


(deftest a-change
  (testing "goes out as it is"
    (save! "/a")
    (is (= {:method :patch :path "/a"} (select-keys (first @asked) [:method :path]))))
  (testing "is on its way until there is an answer"
    (is (= :saving (saving/outcome))))
  (testing "is then saved"
    (answer! 0 :on-success {:name "A"})
    (is (= :saved (saving/outcome))))
  (testing "or refused"
    (save! "/b")
    (is (= :saving (saving/outcome)))
    (answer! 1 :on-failure {:status 403})
    (is (= :failed (saving/outcome))))
  (testing "makes the next one start anew"
    (save! "/c")
    (answer! 2 :on-success {})
    (is (= :saved (saving/outcome))))
  (testing "leaves the rest of the state alone"
    (is (= "stays" (:other @rf-db/app-db)))))


(deftest two-changes-at-once
  (doseq [kinds [[:on-failure :on-success] [:on-success :on-failure]]]
    (reset! asked [])
    (save! "/a")
    (save! "/b")
    (testing "are on their way until both have an answer"
      (answer! 0 (first kinds) {})
      (is (= :saving (saving/outcome))))
    (testing "have failed when one of them did"
      (answer! 1 (second kinds) {})
      (is (= :failed (saving/outcome))))))


(deftest forgetting
  (testing "is right before any change"
    (is (nil? (saving/outcome)))
    (is (= {:other "stays"} (saving/forget {:other "stays"}))))
  (testing "takes away what became of a change"
    (save! "/a")
    (answer! 0 :on-failure {})
    (swap! rf-db/app-db saving/forget)
    (is (nil? (saving/outcome)))
    (is (= "stays" (:other @rf-db/app-db))))
  (testing "keeps what is on its way"
    (save! "/b")
    (swap! rf-db/app-db saving/forget)
    (is (= :saving (saving/outcome)))
    (answer! 1 :on-success {})
    (is (= :saved (saving/outcome)))))


(deftest a-view
  (let [seen  (atom [])
        track (r/track! #(swap! seen conj (saving/outcome)))]
    (r/flush)
    (testing "follows the outcome, and stays still when something else changes"
      (save! "/a")
      (r/flush)
      (swap! rf-db/app-db assoc :other "new")
      (r/flush)
      (answer! 0 :on-success {})
      (r/flush)
      (is (= [nil :saving :saved] @seen)))
    (r/dispose! track)))


(deftest the-answers
  (async done
         (save! "/mine")
         (save! "/yours")
         (answer! 0 :on-success {:name "A"})
         (answer! 1 :on-failure {:status 403})
         (js/setTimeout
           (fn []
             (testing "go to whoever asked"
               (is (= [[::done "/mine" {:name "A"}] [::refused "/yours" {:status 403}]]
                      ;; Those of the tests before can still come in.
                      (filterv (comp #{"/mine" "/yours"} second) @answers))))
             (done))
           60)))
