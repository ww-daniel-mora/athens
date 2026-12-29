(ns athens.self-hosted.components.meaning
  "The search by meaning of a graph. `:meaning` is nil when `:embeddings` of its place
  has no `:url`: the search is off then, and nothing is sent anywhere."
  (:require
    [athens.features.meaning.core  :as meaning]
    [athens.lib.logging.core         :as log]
    [com.stuartsierra.component    :as component]))


(defn ledger
  "The name of the ledger for the vectors of the graph that is kept in this one."
  [graph-ledger]
  (str graph-ledger "-meaning"))


(defrecord Meaning
  [place op-log datascript meaning]

  component/Lifecycle

  (start
    [component]
    (let [{:keys [embeddings fluree]} place
          ledger  (ledger (:ledger fluree))
          meaning (meaning/follow! embeddings (assoc fluree :ledger ledger) (:conn datascript))]
      (when meaning
        (log/info "The search by meaning keeps its vectors in the ledger" ledger))
      (assoc component :meaning meaning)))


  (stop
    [component]
    (some-> meaning meaning/stop!)
    (assoc component :meaning nil)))


(defn new-meaning
  []
  (map->Meaning {}))
