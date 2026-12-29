(ns athens.self-hosted.replay
  "What the events of a graph make when they are applied again, in order: which
  events are of the graph, how a log is filled with them, and whether a ledger holds
  what they make."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.resolver.atomic :as atomic]
    [athens.lib.logging.core              :as log]
    [athens.self-hosted.op-log            :as op-log]
    [athens.self-hosted.triples           :as triples]
    [clojure.set                          :as set]
    [datascript.core                      :as d])
  (:import
    (clojure.lang
      ExceptionInfo)))


(def ^:private identity-op-types
  "Events about accounts, which some logs from older versions hold."
  #{:user/invite
    :user/complete-invite
    :user/update-role
    :user/revoke
    :api-token/create
    :api-token/revoke})


(defn of-the-graph?
  "Whether event is one of the graph. Accounts live in the SecureStore, and events
  about them hold hashes that must not get into Fluree."
  [event]
  (not (identity-op-types (common-events/find-event-or-atomic-op-type event))))


(defn- replay
  "What the event that was accepted as `id` makes of `db`, as {:db :tx-data}. An
  event that does not apply changes nothing, so that one bad event does not keep
  a graph from starting."
  [db id event]
  (let [nothing {:db db :tx-data []}]
    (try
      (atomic/apply-event db event)
      ;; Not the event, nor the message: both can hold graph text.
      (catch Exception ex
        (log/error "Skipped event" (pr-str id) (common-events/find-event-or-atomic-op-type event)
                   "error:" (.getName (class ex)) (pr-str (select-keys (ex-data ex) [:type :reason]))
                   "at:" (str (first (.getStackTrace ex))))
        nothing))))


(defn apply-entry!
  "Brings the graph in conn up to date with an entry of the log. Returns every datom
  that changed on the way."
  [conn {:keys [id event]}]
  (let [{:keys [db tx-data]} (replay @conn id event)]
    (d/reset-conn! conn db)
    tx-data))


(defn- steps
  "What each of the [id event] pairs does, one after another: its `:changes` and the
  `:db` after it."
  [pairs]
  (rest (reductions (fn [{before :db} [id event]]
                      (let [{:keys [db tx-data]} (replay before id event)]
                        {:id id :event event :db db
                         :changes (try
                                    (triples/changes before db tx-data)
                                    (catch ExceptionInfo ex
                                      (throw (ex-info (str "Event " id " makes something that cannot be stored")
                                                      (ex-data ex) ex))))}))
                    {:db @(common-db/create-conn)}
                    pairs)))


;; A server that starts passes over a bad event, because the rest of its graph is worth
;; more. Whoever brings a file can still correct it, so there it has to be said.
(defn refused
  "The events among the [id event] pairs that the server would not accept from someone
  who edits, as `{:number :id :type :reason}`. `:number` counts from 1. Each is judged in
  the graph that the accepted ones before it make."
  [pairs]
  (:refused
    (reduce (fn [{:keys [db] :as state} [number [id event]]]
              (try
                (atomic/check-new-event db event)
                (assoc state :db (:db (atomic/apply-event db event)))
                (catch Exception ex
                  (update state :refused conj {:number number
                                               :id     id
                                               :type   (let [type (common-events/find-event-or-atomic-op-type event)]
                                                         (if (keyword? type) type :several-changes))
                                               :reason (or (:reason (ex-data ex)) :not-possible)}))))
            {:db @(common-db/create-conn) :refused []}
            (map-indexed (fn [i pair] [(inc i) pair]) pairs))))


(defn load!
  "Fills an empty log with [id event] pairs, one entry each, of the graph only.
  Returns the graph that they make. Writes nothing when one of them cannot be stored."
  [log pairs]
  (let [steps (vec (steps pairs))]
    (when (or (empty? steps) (not-every? (comp of-the-graph? :event) steps))
      (throw (ex-info "There are no events, or some are not of the graph" {:type :replay/not-a-graph})))
    (run! (fn [{:keys [id event changes]}] (op-log/append! log id event changes)) steps)
    (:db (peek steps))))


(defn differences
  "How many triples are only in `db`, and only in the ledger of `log`."
  [log db]
  (let [here  (set (triples/all db))
        there (into #{} (map triples/of-row) (op-log/facts log))]
    {:only-in-graph  (count (set/difference here there))
     :only-in-ledger (count (set/difference there here))}))
