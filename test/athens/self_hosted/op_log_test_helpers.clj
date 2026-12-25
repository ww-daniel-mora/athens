(ns athens.self-hosted.op-log-test-helpers
  (:require
    [athens.self-hosted.op-log :as op-log]))


(defn new-op-log
  "Stands in for the OpLog component: an empty log in a temporary file."
  []
  {:connection (op-log/open-temporary!)})


(defn events
  "Every event in the log, oldest first."
  [{:keys [connection]}]
  (into [] (map :event) (op-log/entries connection 0)))
