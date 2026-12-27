(ns athens.self-hosted.components.op-log
  (:require
    [athens.athens-datoms       :refer [welcome-event]]
    [athens.common.logging      :as log]
    [athens.self-hosted.op-log  :as op-log]
    [athens.self-hosted.replay  :as replay]
    [com.stuartsierra.component :as component]))


(defrecord OpLog
  [config connection]

  component/Lifecycle

  (start
    [component]
    (let [{:keys [in-memory? fluree]} (:config config)
          _          (log/info "Opening the op log in the ledger" (:ledger fluree))
          fluree     (cond-> fluree
                       in-memory? (assoc :ledger (str "temporary-" (random-uuid))))
          connection (or (some-> (op-log/open fluree) op-log/check-format)
                         (op-log/create! fluree (constantly nil)))]
      (when in-memory?
        (log/warn "Athens starts with an empty graph of its own each time (:in-memory?)"))
      (when (zero? (op-log/last-seq connection))
        (log/info "An empty graph, adding the welcome page")
        (replay/load! connection [[(:event/id welcome-event) welcome-event]]))
      (log/info "Op log open at" (op-log/last-seq connection))
      (assoc component :connection connection)))


  (stop
    [component]
    (assoc component :connection nil)))


(defn new-op-log
  []
  (map->OpLog {}))
