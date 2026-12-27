(ns athens.events.convergence-test
  "A browser shows its own edits at once and other people's as they arrive. Once
  every message is delivered it must show exactly what the server has, whatever
  the order was, whatever the server refused and however often the connection was
  lost."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.generators      :as generators]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events.remote                 :as remote]
    [athens.features.own-edits.core       :as own-edits]
    [athens.features.records.core         :as records]
    [athens.lib.undo.core                 :as undo]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is use-fixtures]]
    [clojure.test.check                   :as tc]
    [clojure.test.check.generators        :as gen]
    [clojure.test.check.properties        :as prop]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


(use-fixtures :each
  {:before #(reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db})
   :after  (fn []
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


(defn- told?
  "Whether a client is told of facts with this attribute. It gets who edited last with the
  record of a block or a page, and nothing of the edits before that."
  [attribute]
  (not (or (= :block/edits attribute) (#{"event" "time"} (namespace attribute)))))


(defn- content
  [db]
  (-> (generators/content db)
      (update :facts #(into {} (filter (comp told? key)) %))
      (assoc :records (set (records/all db)))))


(defn- step->event
  [db step]
  (common-events/build-atomic-event (generators/op db step)))


(defn- serve
  "Has the server handle event."
  [{:keys [db log] :as server} {:event/keys [id] :as event}]
  (if-let [logged (first (filter #(= id (:event/id %)) log))]
    {:server server :messages [[:remote/event-accepted logged]]}
    (try
      (let [{after :db :keys [tx-data]} (atomic-resolver/apply-event db event)
            seq    (inc (count log))
            logged (assoc event :event/seq seq)
            change (assoc (records/changed db after tx-data) :id id :seq seq)]
        {:server   (-> server
                       (assoc :db after)
                       (update :log conj logged)
                       (update :changes conj change))
         :messages [[:remote/apply-change change] [:remote/event-accepted logged]]})
      (catch :default e
        {:server   server
         :messages [[:remote/edit-refused
                     (common-events/build-event-rejected id (ex-message e) {})]]}))))


(defn- welcome
  "What the server sends to a browser that connects again."
  [{:keys [db log changes]} whole-graph?]
  (conj (if whole-graph?
          [[:remote/graph-received {:records (records/all db)
                                    :log-id "log"
                                    :seq    (count log)}]]
          (mapv #(vector :remote/apply-change %)
                (drop (get-in @rf-db/app-db [:remote/position :seq]) changes)))
        [:remote/connected]))


(defn- edit!
  "Makes an edit in the browser. Returns its event, or nil if it is not possible."
  [step]
  (let [event  (step->event @db/dsdb step)
        before @db/dsdb]
    (try
      (swap! rf-db/app-db #(-> (remote/make-edit! % event)
                               (undo/push-undo (:event/id event) [before event])))
      event
      (catch :default _
        nil))))


(defmulti ^:private act (fn [_state [action]] action))


(defmethod act :edit
  [{:keys [connected?] :as state} [_ step]]
  (let [event (edit! step)]
    (cond-> state (and event connected?) (update :to-server conj event))))


(defn- server-handles
  "Its answers go to the browser, except those meant for another person."
  [state event other-person?]
  (let [{:keys [server messages]} (serve (:server state) event)]
    (-> state
        (assoc :server server)
        (update :to-browser into (cond->> messages
                                   other-person? (filter (comp #{:remote/apply-change} first)))))))


(defmethod act :other-person
  [state [_ step]]
  (server-handles state (step->event (:db (:server state)) step) true))


(defmethod act :server-handles
  [{:keys [to-server] :as state} _]
  (if-let [event (peek to-server)]
    (server-handles (update state :to-server pop) event false)
    state))


(defmethod act :browser-receives
  [{:keys [to-browser] :as state} _]
  (if-let [[message-type :as message] (peek to-browser)]
    (do
      (rf/dispatch-sync message)
      (cond-> (update state :to-browser pop)
        (= :remote/connected message-type)
        (assoc :connected? true
               :to-server  (into #queue [] (own-edits/events (:remote/own-edits @rf-db/app-db))))))
    state))


;; Everything that was on its way is lost, and the browser connects again.
(defmethod act :connection-lost
  [state [_ whole-graph?]]
  (assoc state
         :connected? false
         :to-server  #queue []
         :to-browser (into #queue [] (welcome (:server state) whole-graph?))))


(defn- run
  "Returns the server after all actions, with every message delivered."
  [actions]
  (let [start @(common-db/create-conn)]
    (d/reset-conn! db/dsdb start)
    (reset! rf-db/app-db
            (undo/reset {:current-route   {:template "/home"}
                         :remote/position {:log-id "log" :seq 0}}))
    (loop [state (reduce act
                         {:server     {:db start :log [] :changes []}
                          :connected? true
                          :to-server  #queue []
                          :to-browser #queue []}
                         actions)]
      (if (and (empty? (:to-server state)) (empty? (:to-browser state)))
        (:server state)
        (recur (-> state (act [:server-handles]) (act [:browser-receives])))))))


(def ^:private actions
  (gen/vector (gen/frequency [[4 (gen/tuple (gen/return :edit) generators/step)]
                              [3 (gen/tuple (gen/return :other-person) generators/step)]
                              [3 (gen/return [:server-handles])]
                              [3 (gen/return [:browser-receives])]
                              [1 (gen/tuple (gen/return :connection-lost) gen/boolean)]])
              1 40))


(defn- known-before
  "By edit in the undo list, the graph that undo takes for the one before it."
  []
  (into {} (for [[before {:event/keys [id]}] (undo/recent-undos @rf-db/app-db 20)]
             [id (content before)])))


(defn- before
  "By edit in the log, the graph of the server just before it."
  [{:keys [log]}]
  (loop [db @(common-db/create-conn), found {}, [{:event/keys [id] :as event} & more] log]
    (if event
      (recur (:db (atomic-resolver/apply-event db event)) (assoc found id (content db)) more)
      found)))


(def ^:private delivered-in-any-order
  (prop/for-all [actions actions]
                (let [server (run actions)]
                  (and (= (content (:db server))
                          (content @db/dsdb))
                       ;; Someone who gets the whole graph can have an edit in it already,
                       ;; and then does not know where it was.
                       (or (some #{[:connection-lost true]} actions)
                           (let [before (before server)]
                             (every? (fn [[id content]] (= content (before id))) (known-before))))))))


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
           ((fn batch
              [n]
              (let [result (tc/quick-check 3 delivered-in-any-order :max-size (* 12 n))]
                (is (:pass? result) (pr-str (:shrunk result) (:seed result)))
                (if (and (:pass? result) (< n 10))
                  (js/setTimeout batch 0 (inc n))
                  (finish))))
            1))))
