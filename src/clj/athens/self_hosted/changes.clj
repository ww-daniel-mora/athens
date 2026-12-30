(ns athens.self-hosted.changes
  "What changed in the graph, for those who watch it: everyone is sent each change, and
  who was away for a while gets those that they missed.

  Call these in `op-log/alone`, so that no change comes in
  between."
  (:require
    [athens.common-events         :as common-events]
    [athens.features.records.core :as records]
    [athens.self-hosted.clients   :as clients]
    [athens.self-hosted.op-log    :as op-log])
  (:import
    (clojure.lang
      PersistentQueue)))


(def ^:private kept
  "How much is kept. Past this, the whole graph is quicker for a client."
  {:changes 1000 :records 20000})


;; For each graph the last changes of its log, without a gap, oldest first.
(defonce ^:private latest (atom {}))


(defn- size
  [change]
  (let [{:keys [put remove]} (:event/args change)]
    (+ (count put) (count remove))))


(defn- shorten
  [{:keys [changes records] :as latest}]
  (if (or (< (:changes kept) (count changes)) (< (:records kept) records))
    (recur (assoc latest :changes (pop changes) :records (- records (size (peek changes)))))
    latest))


(defn- add
  [{:keys [seq] :as latest} log-id change]
  (let [next (:seq (:event/args change))]
    (shorten (-> (if (and (= log-id (:log-id latest)) (= next (inc seq)))
                   latest
                   {:log-id log-id :changes PersistentQueue/EMPTY :records 0})
                 (assoc :seq next)
                 (update :changes conj change)
                 (update :records + (size change))))))


(defn publish!
  "Tells everyone in the graph what the event `id`, entry `seq` of the log, made of the graph."
  [log {:keys [id seq before after tx-data]}]
  (let [change (common-events/build-graph-changed-event id seq (records/changed before after tx-data))]
    (swap! latest update (:graph log) add (op-log/id log) change)
    (clients/broadcast! (:graph log) change)))


(defn forget!
  "Keeps nothing more of a graph that is deleted."
  [graph]
  (swap! latest dissoc graph)
  nil)


(defn since
  "What changed after `position`, oldest first, or nil when that is not known here: it
  is of another log, or too long ago, or from before this server started."
  [log {:keys [log-id seq]}]
  (let [here (op-log/position log)
        {:keys [changes] :as latest} (get @latest (:graph log))]
    (when (= log-id (op-log/id log))
      (cond
        (= seq here)
        []

        (and (= log-id (:log-id latest))
             (= here (:seq latest))
             (<= (- here (count changes)) seq here))
        (into [] (drop-while #(<= (:seq (:event/args %)) seq)) changes)))))
