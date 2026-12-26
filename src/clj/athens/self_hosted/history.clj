(ns athens.self-hosted.history
  "What the events of a graph make when they are applied again, in order."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.resolver.atomic :as atomic]
    [athens.common.logging                :as log]
    [athens.self-hosted.op-log            :as op-log]
    [athens.self-hosted.triples           :as triples]
    [clojure.set                          :as set])
  (:import
    (clojure.lang
      ExceptionInfo)))


(def ^:private identity-op-types
  "Events about accounts, which some old logs hold. Accounts live in the
  SecureStore and have no place in the graph."
  #{:user/invite
    :user/complete-invite
    :user/update-role
    :user/revoke
    :api-token/create
    :api-token/revoke})


(defn replay
  "What the event that was accepted as `id` makes of `db`, as {:db :tx-data}. An
  event that does not apply changes nothing, so that one bad event does not keep
  a graph from starting."
  [db id event]
  (let [op-type (common-events/find-event-or-atomic-op-type event)
        nothing {:db db :tx-data []}]
    (try
      (if (identity-op-types op-type)
        nothing
        (atomic/apply-event db event))
      ;; Not the event, nor the message: both can hold graph text.
      (catch Exception ex
        (log/error "Skipped event" (pr-str id) op-type
                   "error:" (.getName (class ex)) (pr-str (select-keys (ex-data ex) [:type :reason]))
                   "at:" (str (first (.getStackTrace ex))))
        nothing))))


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


(defn load!
  "Fills an empty log with [id event] pairs, one entry each. Returns the graph
  that they make. Writes nothing when one of them cannot be stored."
  [log pairs]
  (let [steps (vec (steps pairs))]
    (run! (fn [{:keys [id event changes]}] (op-log/append! log id event changes)) steps)
    (:db (peek steps))))


(defn differences
  "How many triples are only in `db`, and only in the ledger of `log`."
  [log db]
  (let [here  (set (triples/all db))
        there (set (triples/in-ledger log))]
    {:only-in-graph  (count (set/difference here there))
     :only-in-ledger (count (set/difference there here))}))
