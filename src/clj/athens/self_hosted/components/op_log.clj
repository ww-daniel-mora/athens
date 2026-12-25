(ns athens.self-hosted.components.op-log
  (:require
    [athens.athens-datoms       :as datoms]
    [athens.common.logging      :as log]
    [athens.self-hosted.op-log  :as op-log]
    [com.stuartsierra.component :as component]))


(defrecord OpLog
  [config connection]

  component/Lifecycle

  (start
    [component]
    (let [{:keys [in-memory? op-log]} (:config config)
          connection (if in-memory?
                       (op-log/open-temporary!)
                       (op-log/open! (:path op-log)))]
      (when in-memory?
        (log/warn "Athens is configured to run in memory: this graph is gone when the process ends"))
      (when (zero? (op-log/last-seq connection))
        (log/info "New op log, adding the welcome page")
        (op-log/append-all! connection datoms/welcome-events))
      (log/info "Op log open at" (op-log/last-seq connection))
      (assoc component :connection connection)))


  (stop
    [component]
    (log/info "Closing the op log")
    (some-> connection op-log/close!)
    (assoc component :connection nil)))


(defn new-op-log
  []
  (map->OpLog {}))
