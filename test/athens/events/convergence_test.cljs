(ns athens.events.convergence-test
  "A browser shows its own edits at once and other people's as they arrive. Once
  every message is delivered it must show exactly what the server has, whatever
  the order was, whatever the server refused and however often the connection was
  lost. It has all pages, and the blocks that someone looked at."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.generators      :as generators]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.features.graph.core           :as graph]
    [athens.features.own-edits.core       :as own-edits]
    [athens.features.records.core         :as records]
    [athens.features.sync.core            :as sync]
    [athens.lib.undo.core                 :as undo]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [clojure.test.check                   :as tc]
    [clojure.test.check.generators        :as gen]
    [clojure.test.check.properties        :as prop]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


;; What the browser asks for goes here, and not to a server. Nil without a connection.
(def ^:private asked (atom []))


(defn- ask!
  "Returns whether there is a connection. Does what the event and the effect for it do, as
  the browser also asks inside of an event."
  [question & [after]]
  (when @asked
    (let [id (random-uuid)]
      (swap! asked conj {:id id :question question :after after})
      (swap! rf-db/app-db assoc-in [:remote/reading id] question)
      true)))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db :restore (rf/make-restore-fn)})
             (graph/on-missing! ask!)
             ;; As the effect of the connection, but it goes on to ask with `ask!`.
             (rf/reg-fx :athens.features.sync.impl.effects/ask-for-parts! (fn [{:keys [missed?]}] (graph/connected! missed?)))
             ;; `:browser-receives` does it.
             (rf/reg-event-fx :athens.features.sync.impl.events/read-part (constantly nil))
             ;; There is no socket, and `ask!` above stands for what is asked of the server.
             (run! #(rf/reg-fx % (constantly nil))
                   [:athens.features.sync.impl.effects/accept-edits! :athens.features.sync.impl.effects/outage-over! :athens.features.sync.impl.effects/reconnect!]))
   :after  (fn []
             ((:restore @saved))
             (graph/forget!)
             (graph/on-missing! (constantly false))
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


(defn- known-records
  "The records of a graph that can be a part. Only the whole graph can count."
  [db]
  (into #{} (map #(dissoc % :page/holds :page/link-count :page/uses :block/holds :block/link-count)) (records/all db)))


(defn- step->event
  [db step]
  (common-events/build-atomic-event (generators/op db step)))


(defn- serve
  "Has the server handle event."
  [{:keys [db log] :as server} {:event/keys [id] :as event}]
  (if-let [logged (first (filter #(= id (:event/id %)) log))]
    {:server server :messages [[:athens.features.sync.impl.events/event-accepted logged]]}
    (try
      (let [{after :db :keys [tx-data]} (atomic-resolver/apply-event db event)
            seq    (inc (count log))
            logged (assoc event :event/seq seq)
            change (assoc (records/changed db after tx-data) :id id :seq seq)]
        {:server   (-> server
                       (assoc :db after)
                       (update :log conj logged)
                       (update :changes conj change))
         :messages [[:athens.features.sync.impl.events/apply-change change] [:athens.features.sync.impl.events/event-accepted logged]]})
      (catch :default e
        {:server   server
         :messages [[:athens.features.sync.impl.events/edit-refused
                     (common-events/build-event-rejected id (ex-message e) {})]]}))))


(def ^:private most-at-once
  "How many of the blocks that link to something are in one part of an answer."
  2)


(defn- answer
  "What the server sends for a question. `after` is the `:next` of the part before."
  [{:keys [db]} {:keys [id after] {:keys [near uids links-to links-to-block]} :question}]
  (let [above  (fn [uid] (take-while some? (iterate #(:block/parent (records/of db %)) uid)))
        linked (cond
                 links-to       [:node/title links-to]
                 links-to-block [:block/uid links-to-block])
        found  (if linked
                 (->> (:block/_refs (d/entity db linked))
                      (map :block/uid)
                      sort
                      (drop-while #(and after (<= (compare % after) 0))))
                 [near])
        blocks (take most-at-once found)]
    [:athens.features.sync.impl.events/part-received {:id      id
                                                      :next    (when (seq (drop most-at-once found)) (last blocks))
                                                      :records (into [] (comp (distinct) (keep #(records/of db %)))
                                                                     (or uids (mapcat #(concat (above %) (common-db/uids-below db %)) blocks)))}]))


(defn- welcome
  "What the server sends to a browser that connects again."
  [{:keys [db log changes]} missed-too-much?]
  (conj (if missed-too-much?
          [[:athens.features.sync.impl.events/graph-received {:records (records/pages db)
                                                              :log-id "log"
                                                              :seq    (count log)}]]
          (mapv #(vector :athens.features.sync.impl.events/apply-change %)
                (drop (get-in @rf-db/app-db [:remote/position :seq]) changes)))
        [:athens.features.sync.impl.events/connected]))


(defn- edit!
  "Makes an edit in the browser. Returns its event, or nil if it is not possible."
  [step]
  (let [event  (step->event @db/dsdb step)
        before @db/dsdb]
    (try
      (swap! rf-db/app-db #(-> (:db (sync/make-edit % event))
                               (undo/push-undo (:event/id event) [before event])))
      event
      (catch :default _
        nil))))


(defmulti ^:private act (fn [_state [action]] action))


(defn- taken?
  "Whether a new block would get the uid of one that is not here, but on the server. The
  uids of the app are random, so that does not happen."
  [{:keys [server]} step]
  (let [{:op/keys [type args]} (:event/op (step->event @db/dsdb step))
        uid                    (:block/uid args)]
    (and (= :block/new type)
         (common-db/known? (:db server) uid)
         (not (common-db/known? @db/dsdb uid)))))


(defmethod act :edit
  [{:keys [connected?] :as state} [_ step]]
  (let [event (when-not (taken? state step) (edit! step))]
    (cond-> state (and event connected?) (update :to-server conj event))))


(defn- server-handles
  "Its answers go to the browser, except those meant for another person."
  [state event other-person?]
  (let [{:keys [server messages]} (serve (:server state) event)]
    (-> state
        (assoc :server server)
        (update :to-browser into (cond->> messages
                                   other-person? (filter (comp #{:athens.features.sync.impl.events/apply-change} first)))))))


(defmethod act :other-person
  [state [_ step]]
  (server-handles state (step->event (:db (:server state)) step) true))


(defmethod act :server-handles
  [{:keys [to-server] :as state} _]
  (let [{:keys [question] :as event} (peek to-server)
        state                        (cond-> state event (update :to-server pop))]
    (cond
      (nil? event) state
      question     (update state :to-browser conj (answer (:server state) event))
      :else        (server-handles state event false))))


(defn- take-questions
  "Those that the browser asked just now are on their way, when there is a connection."
  [{:keys [connected?] :as state}]
  (let [[questions] (reset-vals! asked (when connected? []))]
    (cond-> state connected? (update :to-server into questions))))


(defn- blocks-here
  "The uids of the blocks that the browser has."
  []
  (sort (keep :block/uid (records/all @db/dsdb))))


;; Someone opens a page, or a list of what links to one, and the browser asks for what is
;; missing there.
(defmethod act :look
  [state [_ n links?]]
  (let [titles (graph/titles)]
    (when-some [title (when (seq titles) (nth titles (mod n (count titles))))]
      (graph/when-here! [(if links?
                           ;; Every second time to a block.
                           [:links-to (let [blocks (blocks-here)]
                                        (if (and (odd? n) (seq blocks))
                                          (nth blocks (mod n (count blocks)))
                                          (graph/page-uid title)))]
                           [:page title])]
                        (constantly nil)
                        (constantly nil)))
    (take-questions state)))


(defmethod act :browser-receives
  [{:keys [to-browser] :as state} _]
  (if-let [[message-type {:keys [id next]} :as message] (peek to-browser)]
    (let [question (when (= :athens.features.sync.impl.events/part-received message-type) (get-in @rf-db/app-db [:remote/reading id]))]
      (when (= :athens.features.sync.impl.events/connected message-type)
        (reset! asked []))
      (rf/dispatch-sync message)
      ;; An event that another dispatches would be handled later than this returns.
      (when-some [stale (when (= :athens.features.sync.impl.events/connected message-type) (:remote/stale @rf-db/app-db))]
        (ask! {:uids (vec stale)}))
      (when (and question next)
        (ask! question next))
      (cond-> (update state :to-browser pop)
        (= :athens.features.sync.impl.events/connected message-type)
        (assoc :connected? true
               :to-server  (into #queue [] (own-edits/events (:remote/own-edits @rf-db/app-db))))
        true
        take-questions))
    state))


;; Everything that was on its way is lost, and the browser connects again.
(defmethod act :connection-lost
  [state [_ missed-too-much?]]
  (reset! asked nil)
  (graph/connection-lost!)
  (assoc state
         :connected? false
         :to-server  #queue []
         :to-browser (into #queue [] (welcome (:server state) missed-too-much?))))


(defn- deliver
  "The state after every message has arrived."
  [state]
  (if (and (empty? (:to-server state)) (empty? (:to-browser state)))
    state
    (recur (-> state (act [:server-handles]) (act [:browser-receives])))))


(defn- shown
  "What is right on a page and what links to it, of each page of `db`, and what links to
  each block that the browser has. Only those for which `known?` says that it has that."
  [db known?]
  (let [links (fn [uid]
                (when (known? :links-to uid)
                  (set (map :block/uid (:block/_refs (d/entity db [:block/uid uid]))))))]
    (into {}
          (concat (for [title (graph/titles)
                        :let  [{:block/keys [uid children]} (d/entity db [:node/title title])]]
                    [title [(when (known? :page title) (set (map :block/uid children))) (links uid)]])
                  (for [uid (blocks-here)] [uid (links uid)])))))


(defn- known?
  [question arg]
  (not (graph/loading? question arg)))


(defn- all-delivered
  "The state after every message has arrived, with a connection. `:same?` says whether the
  browser has right what it says is complete."
  [state]
  (let [state (deliver (cond-> state (not (:connected? state)) (act [:connection-lost false])))]
    (assoc state :same? (= (shown (:db (:server state)) known?) (shown @db/dsdb known?)))))


(defn- look-at-all
  "The state after every page was opened with all that is on it, and what is missing has
  come."
  [state]
  (loop [state state, tries 0]
    (let [pages (mapv #(vector :tree (graph/page-uid %)) (graph/titles))]
      (if (or (graph/all-here? pages) (< 20 tries))
        state
        (do (graph/when-here! pages (constantly nil) (constantly nil))
            (recur (deliver (take-questions state)) (inc tries)))))))


;; Pages with blocks on them that link to one another. The browser starts with the pages.
(def ^:private start
  (reduce (fn [db step]
            (try
              (:db (atomic-resolver/apply-event db (step->event db step)))
              (catch :default _
                db)))
          @(common-db/create-conn)
          (concat (for [n (range 5)] [:page/new n n n])
                  (mapcat (fn [n] [[:block/new n n n] [:block/save n n n]]) (range 15)))))


(defn- run
  "Returns the state after all actions, with every message delivered and all pages opened."
  [actions]
  (let [pages {:put (records/pages start) :remove []}]
    (d/reset-conn! db/dsdb (records/graph (:put pages)))
    (reset! rf-db/app-db
            (undo/reset {:current-route   {:template "/home"}
                         :remote/position {:log-id "log" :seq 0}}))
    (graph/forget!)
    (graph/told! @db/dsdb pages pages)
    (reset! asked [])
    (look-at-all (all-delivered (reduce act
                                        {:server     {:db start :log [] :changes []}
                                         :connected? true
                                         :to-server  #queue []
                                         :to-browser #queue []}
                                        actions)))))


(def ^:private actions
  (gen/vector (gen/frequency [[4 (gen/tuple (gen/return :edit) generators/step)]
                              [3 (gen/tuple (gen/return :other-person) generators/step)]
                              [3 (gen/return [:server-handles])]
                              [3 (gen/return [:browser-receives])]
                              [4 (gen/tuple (gen/return :look) gen/nat gen/boolean)]
                              [1 (gen/tuple (gen/return :connection-lost) gen/boolean)]])
              1 40))


(defn- known-before
  "By edit in the undo list, what undo takes for the graph before it."
  []
  (into {} (for [[before {:event/keys [id]}] (undo/recent-undos @rf-db/app-db 20)]
             [id (known-records before)])))


(defn- before
  "By edit in the log, the graph of the server just before it."
  [{:keys [log]}]
  (loop [db start, found {}, [{:event/keys [id] :as event} & more] log]
    (if event
      (recur (:db (atomic-resolver/apply-event db event)) (assoc found id (known-records db)) more)
      found)))


(defn- end-up-the-same?
  [actions]
  (let [{:keys [server same?]} (run actions)]
    (and same?
         (= (content (:db server))
            (content @db/dsdb))
         ;; Someone who missed too much can have an edit in what comes
         ;; already, and then does not know where it was.
         (or (some? (some #{[:connection-lost true]} actions))
             (let [before (before server)]
               (every? (fn [[id known]] (every? #(contains? (before id) %) known)) (known-before)))))))


(def ^:private delivered-in-any-order
  (prop/for-all [actions actions]
                (end-up-the-same? actions)))


(deftest what-went-wrong-once
  (let [toast util/toast]
    (set! util/toast (constantly nil))
    (testing "own deletes take blocks along that were never here"
      (is (end-up-the-same? [[:look 0 false] [:edit [:page/remove 0 0 0]] [:edit [:page/remove 2 0 0]]])))
    (testing "the news of a refused edit is lost, and the next edit was accepted"
      ;; The page has the property already, which the browser does not know.
      (is (end-up-the-same? [[:look 0 false] [:server-handles] [:browser-receives]
                             [:edit [:block/move 0 4 4]] [:edit [:page/new 0 0 0]]
                             [:server-handles] [:server-handles] [:connection-lost false]])))
    (testing "a block comes to a page while the connection is lost"
      (is (end-up-the-same? [[:look 0 false] [:server-handles] [:other-person [:page/merge 1 0 0]]
                             [:browser-receives] [:connection-lost true] [:browser-receives]])))
    (set! util/toast toast)))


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
