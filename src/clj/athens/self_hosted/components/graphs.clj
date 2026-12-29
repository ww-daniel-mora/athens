(ns athens.self-hosted.components.graphs
  "The graphs of this installation that are in memory, besides the first one. Each has
  its own log, its own DataScript database and its own search by meaning, so nothing that
  works on one of them can reach another."
  (:require
    [athens.lib.logging.core                  :as log]
    [athens.self-hosted.components.datascript :as datascript]
    [athens.self-hosted.components.meaning    :as meaning]
    [athens.self-hosted.components.op-log     :as op-log-component]
    [athens.self-hosted.op-log                :as op-log]
    [com.stuartsierra.component               :as component]
    [datascript.core                          :as d]))


(defn components
  "What every graph has, for a system that has `:config` and `:metrics` too."
  [graph]
  {:op-log     (component/using (op-log-component/new-op-log graph)
                                [:config])
   :datascript (component/using (datascript/new-datascript)
                                [:config :op-log :metrics])
   :meaning    (component/using (meaning/new-meaning)
                                [:config :op-log :datascript])})


(defn- config-of
  "The configuration for one graph: that of the installation, with its own ledger and its
  own folder for snapshots."
  [config graph ledger]
  (-> config
      (assoc-in [:config :fluree :ledger] ledger)
      (update-in [:config :datascript :persist-base-path] #(some-> % (str "/graph-" graph)))))


(defn- start-graph
  [{:keys [config metrics]} graph ledger]
  (log/info "Opening the graph" graph)
  (try
    (component/start (component/map->SystemMap (assoc (components graph)
                                                      :config (config-of config graph ledger)
                                                      :metrics metrics)))
    (catch Exception ex
      ;; Its data has the configuration, with every secret. The cause says what is wrong.
      (throw (or (ex-cause ex) ex)))))


(defn open!
  "What `(use-graph system)` gives, where `system` has the started `components` of the
  graph. Both are made at the first call for a graph and kept until Athens stops. That
  first call takes as long as loading the graph."
  [{:keys [opened] :as graphs} graph ledger use-graph]
  (let [opening (-> opened
                    (swap! update graph #(or % (delay (let [system (start-graph graphs graph ledger)]
                                                        {:system system :used (use-graph system)}))))
                    (get graph))]
    (try
      (:used @opening)
      (catch Exception ex
        ;; A delay would give the same exception for ever.
        (swap! opened #(cond-> % (identical? opening (get % graph)) (dissoc graph)))
        (throw ex)))))


(defn count-blocks
  "How many blocks a DataScript database has. A page is not a block."
  [db]
  (count (d/datoms db :aevt :block/string)))


(defn blocks-in
  "How many blocks a graph has, without opening it. Nil when Fluree does not answer."
  [{:keys [opened config]} graph ledger]
  (let [opening (get @opened graph)]
    (try
      (if (and opening (realized? opening))
        (count-blocks @(get-in @opening [:system :datascript :conn]))
        (op-log/count-of (assoc (get-in config [:config :fluree]) :ledger ledger) :block/string))
      (catch Exception ex
        (log/warn "The size of a graph is not known:" (.getName (class ex)))
        nil))))


(defrecord Graphs
  [config metrics opened]

  component/Lifecycle

  (start
    [component]
    (assoc component :opened (atom {})))


  (stop
    [component]
    (doseq [opening (some-> opened deref vals)
            :when   (realized? opening)]
      (try
        (component/stop (:system @opening))
        (catch Exception ex
          (log/warn "A graph did not stop:" (.getName (class ex))))))
    (assoc component :opened nil)))


(defn new-graphs
  []
  (map->Graphs {}))
