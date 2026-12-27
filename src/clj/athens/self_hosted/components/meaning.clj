(ns athens.self-hosted.components.meaning
  "The search by meaning of this installation. `:meaning` is nil when `:embeddings` in the
  configuration has no `:url`: the search is off then, and nothing is sent anywhere."
  (:require
    [athens.features.meaning.core  :as meaning]
    [athens.lib.logging.core         :as log]
    [com.stuartsierra.component    :as component]))


(defrecord Meaning
  [config op-log datascript meaning]

  component/Lifecycle

  (start
    [component]
    (let [{:keys [embeddings fluree]} (:config config)
          ;; Beside the ledger that is really used: a graph in memory has one of its own.
          ledger  (str (-> op-log :connection :ledger) "-meaning")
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
