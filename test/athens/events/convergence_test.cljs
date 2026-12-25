(ns athens.events.convergence-test
  "A browser shows its own edits at once and other people's as they arrive. Once
  every message is delivered it must show exactly what the server has, whatever
  the order was and whatever the server refused."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.generators      :as generators]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events.remote                 :as remote]
    [athens.undo                          :as undo]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is use-fixtures]]
    [clojure.test.check                   :as tc]
    [clojure.test.check.generators        :as gen]
    [clojure.test.check.properties        :as prop]
    [datascript.core                      :as d]
    [event-sync.core                      :as event-sync]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


(use-fixtures :each
  {:before #(reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db})
   :after  (fn []
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


(defn- step->event
  [db step]
  (common-events/build-atomic-event (generators/op db step)))


(defn- serve
  "Has the server handle event. Returns its new db and what it sends back."
  [db event]
  (try
    {:db (:db (atomic-resolver/apply-event db event)) :message [:remote/apply-forwarded-event event]}
    (catch :default e
      {:db      db
       :message [:remote/reject-forwarded-event
                 (common-events/build-event-rejected (:event/id event) (ex-message e) {})]})))


(defn- edit!
  "Makes an edit in the browser. Returns its event, or nil if it is not possible."
  [step]
  (let [event (step->event @db/dsdb step)]
    (try
      (swap! rf-db/app-db #(-> (remote/add-memory-event! [% db/dsdb] event)
                               first
                               (undo/push-undo (:event/id event) [@db/dsdb event])))
      event
      (catch :default _
        nil))))


(defmulti ^:private act (fn [_state [action]] action))


(defmethod act :edit
  [state [_ step]]
  (let [event (edit! step)]
    (cond-> state event (update :to-server conj event))))


(defmethod act :other-person
  [{:keys [server] :as state} [_ step]]
  (let [{:keys [db message]} (serve server (step->event server step))]
    (cond-> (assoc state :server db)
      (= :remote/apply-forwarded-event (first message)) (update :to-browser conj message))))


(defmethod act :server-handles
  [{:keys [server to-server] :as state} _]
  (if-let [event (peek to-server)]
    (let [{:keys [db message]} (serve server event)]
      (-> state
          (assoc :server db)
          (update :to-server pop)
          (update :to-browser conj message)))
    state))


(defmethod act :browser-receives
  [{:keys [to-browser] :as state} _]
  (if-let [message (peek to-browser)]
    (do
      (rf/dispatch-sync message)
      (update state :to-browser pop))
    state))


(defn- run
  "Returns the server's db after all actions, with every message delivered."
  [actions]
  (let [start @(common-db/create-conn)]
    (d/reset-conn! db/dsdb start)
    (reset! rf-db/app-db
            (undo/reset {:current-route           {:template "/home"}
                         :remote/event-sync       (event-sync/create-state :athens [:memory :server])
                         :remote/rollback-tx-data {}}))
    (loop [state (reduce act
                         {:server start :to-server #queue [] :to-browser #queue []}
                         actions)]
      (if (and (empty? (:to-server state)) (empty? (:to-browser state)))
        (:server state)
        (recur (-> state (act [:server-handles]) (act [:browser-receives])))))))


(def ^:private actions
  (gen/vector (gen/frequency [[4 (gen/tuple (gen/return :edit) generators/step)]
                              [3 (gen/tuple (gen/return :other-person) generators/step)]
                              [3 (gen/return [:server-handles])]
                              [3 (gen/return [:browser-receives])]])
              1 40))


(def ^:private delivered-in-any-order
  (prop/for-all [actions actions]
    (= (generators/content (run actions))
       (generators/content @db/dsdb))))


(deftest browser-and-server-end-up-with-the-same-graph
  (async done
    (let [original-toast util/toast
          start          (js/Date.now)
          finish         (fn []
                           (set! util/toast original-toast)
                           (println "convergence:" (- (js/Date.now) start) "ms")
                           (done))]
      (set! util/toast (constantly nil))
      ;; In batches, so that the browser can answer the test runner in between.
      ((fn batch [n]
         (let [result (tc/quick-check 3 delivered-in-any-order :max-size (* 12 n))]
           (is (:pass? result) (pr-str (:shrunk result) (:seed result)))
           (if (and (:pass? result) (< n 10))
             (js/setTimeout batch 0 (inc n))
             (finish))))
       1))))
