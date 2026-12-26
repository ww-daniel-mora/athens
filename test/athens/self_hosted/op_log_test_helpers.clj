(ns athens.self-hosted.op-log-test-helpers
  "The tests need a Fluree server, at FLUREE_URL. `fluree server run --memory`
  is enough."
  (:require
    [athens.self-hosted.op-log :as op-log]))


(defn new-ledger
  "The configuration of a ledger that is not there yet."
  []
  {:url    (or (System/getenv "FLUREE_URL") "http://localhost:8090")
   :ledger (str "test-" (random-uuid))})


(defn new-op-log
  "Stands in for the OpLog component: an empty log."
  []
  {:connection (op-log/create! (new-ledger) (constantly nil))})


(defn events
  "Every event in the log, oldest first."
  [{:keys [connection]}]
  (into [] (map :event) (op-log/entries connection 0)))
