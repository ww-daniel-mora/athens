(ns athens.self-hosted.components.op-log
  (:require
    [athens.athens-datoms       :as datoms]
    [athens.common.logging      :as log]
    [athens.self-hosted.history :as history]
    [athens.self-hosted.op-log  :as op-log]
    [com.stuartsierra.component :as component]))


(defrecord OpLog
  [config connection]

  component/Lifecycle

  (start
    [component]
    (let [{:keys [in-memory? fluree]} (:config config)
          _          (log/info "Opening the op log at" (:url fluree))
          connection (op-log/open! (cond-> fluree
                                     in-memory? (assoc :ledger (str "temporary-" (random-uuid)))))]
      (when in-memory?
        (log/warn "Athens starts with an empty graph of its own each time (:in-memory?)"))
      (when (zero? (op-log/last-seq connection))
        (log/info "New op log, adding the welcome page")
        (history/load! connection datoms/welcome-events))
      (log/info "Op log open at" (op-log/last-seq connection))
      (assoc component :connection connection)))


  (stop
    [component]
    (assoc component :connection nil)))


(defn new-op-log
  []
  (map->OpLog {}))
