(ns athens.features.own-edits.core
  "The edits of this client that the server has not answered for.

  The graph in `conn` is the graph of the server with these edits on top, oldest first,
  so a person sees at once what they do. What the server says goes under them: they are
  taken back, the graph gets it, and they are made again.

  The edits are a value, and the functions here return the next one. They change `conn`
  in small steps, which costs as much as the edits, not as much as the graph."
  (:refer-clojure :exclude [find])
  (:require
    [athens.common-events.resolver.atomic :as resolver]
    [athens.features.records.core         :as records]
    [athens.lib.logging.core              :as log]
    [datascript.core                      :as d]))


(def none
  "No edits."
  [])


(defn unmade
  "Edits from before, that are not in any graph yet. `make-again!` puts them there."
  [events]
  (mapv #(hash-map :event % :written []) events))


(defn events
  "The events of the edits, oldest first."
  [edits]
  (mapv :event edits))


(defn find
  "The event with this id, or nil when it is not one of the edits."
  [edits id]
  (some (fn [{:keys [event]}] (when (= id (:event/id event)) event)) edits))


(defn with-graph-before
  "A pair for each edit, oldest first: the graph just before it, and its event."
  [edits]
  (mapv (juxt :before :event) edits))


(defn server-graph
  "The graph without the edits, when `db` is the graph with them."
  [edits db]
  (if-some [[oldest] (seq edits)] (:before oldest) db))


(defn make!
  "Makes an edit in the graph. Throws, having changed nothing, when it cannot be made."
  [edits conn event]
  (let [before @conn]
    (resolver/check-new-event before event)
    (conj edits {:event event :before before :written (resolver/resolve-transact! conn event)})))


(defn- take-back!
  [edits conn]
  (doseq [{:keys [written]} (rseq edits)
          :when             (seq written)]
    (d/transact! conn (mapv (fn [[e a v _ added?]] [(if added? :db/retract :db/add) e a v]) (rseq (vec written))))))


(defn make-again!
  "Makes the edits on another graph, that of the server, which `conn` has now. One that
  cannot be made any more has no effect, and waits for its answer."
  [edits conn]
  (mapv (fn [{:keys [event] :as edit}]
          (assoc edit
                 :before  @conn
                 :written (try
                            (resolver/resolve-transact! conn event)
                            (catch #?(:clj Exception :cljs :default) ex
                              ;; Not the message, which can have a text of the graph in it.
                              (log/warn "An own edit has no effect now:" (pr-str (:event/id event)) (pr-str (:reason (ex-data ex))))
                              []))))
        edits))


(defn- without
  [edits id]
  (filterv #(not= id (:event/id (:event %))) edits))


(defn forget!
  "Takes an edit away, and what it did. For one that the server refused, or that the
  graph of the server has already."
  [edits conn id]
  (if (find edits id)
    (do (take-back! edits conn)
        (make-again! (without edits id) conn))
    edits))


(defn- uids
  [{:keys [put remove]}]
  (into (set remove) (map #(or (:page/uid %) (:block/uid %))) put))


(defn- did-the-same?
  "Whether an edit did what a change of the server says, no less and no more. `db` is the
  graph after it. It does more when the graph here does not have something that the server
  has, which was left out as it is about another part: the edit made it again here."
  [{:keys [before written]} db {:keys [put remove] :as change}]
  (and (every? #(records/in? db %) put)
       ;; Not even its uid, which stays when the block was never here and only named.
       (not-any? #(d/entity db [:block/uid %]) remove)
       (every? (uids change) (uids (records/changed before db written)))))


(defn receive!
  "Gives the graph a change of the server: `:put` and `:remove`, see `records`, and the
  `:id` of the event that made it. When that is the oldest edit here and it did the same,
  the graph is right already and nothing in it is touched.

  `narrow` gets the graph of the server, without the edits, and the change. It returns
  what of that goes into the graph."
  [edits conn {:keys [id] :as change} narrow]
  (let [[oldest next] edits
        after-oldest  (if next (:before next) @conn)]
    (if (and oldest
             (= id (:event/id (:event oldest)))
             (did-the-same? oldest after-oldest change))
      (do (narrow after-oldest change)
          (into [] (rest edits)))
      (do (take-back! edits conn)
          (d/transact! conn (records/tx @conn (narrow @conn change)))
          (make-again! (without edits id) conn)))))
