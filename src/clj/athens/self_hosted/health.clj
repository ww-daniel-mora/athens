(ns athens.self-hosted.health
  "Cheap, read-only liveness checks shared by /health-check
  (components/web.clj) and the admin-only instance-status endpoint
  (web/api_v1/admin.clj) - a leaf namespace with no dependency on either,
  so both can require it without a circular require (components/web.clj
  already requires web/api_v1, so that direction can't run the other
  way)."
  (:require
    [athens.common.logging           :as log]
    [athens.self-hosted.op-log       :as op-log]
    [athens.self-hosted.secure-store :as secure-store-domain]
    [datascript.core                 :as d]))


(defn- answers?
  [store check]
  (try
    (check)
    true
    (catch Exception ex
      (log/error ex "health-check:" store "does not answer")
      false)))


(defn check
  "Asks every store a small question, which proves more than that a connection
  object exists."
  [datascript op-log secure-store]
  {:datascript   (answers? "DataScript" #(d/q '[:find ?e . :where [?e :block/uid _]] @(:conn datascript)))
   :op-log       (answers? "op log" #(op-log/last-seq (:connection op-log)))
   :secure-store (secure-store-domain/healthy? secure-store)})
