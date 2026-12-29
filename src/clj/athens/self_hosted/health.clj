(ns athens.self-hosted.health
  "Whether every store answers, and how the AI services do. Shared by /health-check
  (components/web.clj) and the admin-only instance-status endpoint
  (web/api_v1/admin.clj) - a leaf namespace with no dependency on either,
  so both can require it without a circular require (components/web.clj
  already requires web/api_v1, so that direction can't run the other
  way)."
  (:require
    [athens.features.accounts.core :as accounts]
    [athens.lib.ai-service.core    :as ai-service]
    [athens.lib.logging.core       :as log]
    [athens.self-hosted.op-log     :as op-log]
    [datascript.core               :as d]))


(defn- answers?
  [store check]
  (try
    (check)
    true
    (catch Exception ex
      (log/error ex "health-check:" store "does not answer")
      false)))


(defn- secure-store-answers?
  "Writes nothing to the log."
  [store]
  (try
    (accounts/any? store)
    true
    (catch Exception _ false)))


(defn check
  "Asks every store a small question, which proves more than that a connection
  object exists."
  [datascript op-log secure-store]
  {:datascript   (answers? "DataScript" #(d/q '[:find ?e . :where [?e :block/uid _]] @(:conn datascript)))
   :op-log       (answers? "op log" #(op-log/last-seq (:connection op-log)))
   :secure-store (secure-store-answers? secure-store)})


(def ^:private ai-services
  "The keys of the configuration that hold the settings of an AI service."
  [:language-model :transcription :embeddings])


(defn ai-services-check
  "Returns a function that asks each AI service of these settings, all at the same time,
  and gives a map from its key in the settings to what `ai-service/state` says.

  Athens works without them, only with less, so they do not count for /health-check:
  an answer of 503 there takes all of Athens offline."
  [settings]
  (let [services (mapv (juxt identity #(ai-service/service (get settings %))) ai-services)]
    (fn []
      (->> services
           (mapv (fn [[key service]] [key (future (ai-service/state service))]))
           (into {} (map (fn [[key state]] [key @state])))))))
