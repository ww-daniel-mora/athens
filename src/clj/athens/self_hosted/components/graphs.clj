(ns athens.self-hosted.components.graphs
  "The graphs of this installation that are in memory. Each has its own log,
  its own DataScript database and its own search by meaning, so nothing that works on one
  of them can reach another."
  (:require
    [athens.features.graph-access.core        :as graph-access]
    [athens.lib.logging.core                  :as log]
    [athens.self-hosted.components.datascript :as datascript]
    [athens.self-hosted.components.meaning    :as meaning]
    [athens.self-hosted.components.op-log     :as op-log-component]
    [athens.self-hosted.op-log                :as op-log]
    [athens.self-hosted.web.persistence       :as persistence]
    [com.stuartsierra.component               :as component]
    [datascript.core                          :as d]))


(defn- place
  "All that a graph needs to know, taken from the settings of the installation once:

  - `:graph`, its uid.
  - `:fluree`, the server and the ledger that its log is in.
  - `:snapshots`, a store of `web.persistence`, or nil.
  - `:embeddings`, the service for its search by meaning.

  These are plain values. No part of a graph gets the settings themselves, which name the
  ledger of the first graph. `ledger` is nil for that one."
  [{:keys [in-memory? fluree datascript embeddings] :as settings} graph ledger]
  {:graph      graph
   :fluree     (assoc fluree :ledger (cond
                                       in-memory? (str "temporary-" (random-uuid))
                                       ledger     ledger
                                       :else      (:ledger fluree)))
   :snapshots  (persistence/store (cond-> settings
                                    (and ledger (:persist-base-path datascript))
                                    (update-in [:datascript :persist-base-path] str "/graph-" graph)))
   :embeddings embeddings})


(defn- start-graph
  "The only way to open a graph, for the first one as for the others."
  [{:keys [graph] :as place}]
  (log/info "Opening the graph" graph)
  (try
    (component/start (component/system-map
                       :place      place
                       :op-log     (component/using (op-log-component/new-op-log) [:place])
                       :datascript (component/using (datascript/new-datascript) [:place :op-log])
                       :meaning    (component/using (meaning/new-meaning) [:place :op-log :datascript])))
    (catch Exception ex
      (some-> (:system (ex-data ex)) component/stop)
      ;; Its data has the place, with every secret. The cause says what is wrong.
      (throw (or (ex-cause ex) ex)))))


(defn- use-or-stop
  "What `(use-graph system)` gives. A graph that cannot be used does not stay open unseen."
  [use-graph system]
  (try
    (use-graph system)
    (catch Exception ex
      (component/stop system)
      (throw ex))))


(defn- with-opening
  "`opened` with an opening for the graph, unless it has one. Refuses a ledger that
  another graph is open in: each of them would show what is written in the other."
  [opened {:keys [graph fluree] :as place} use-graph]
  (cond
    (contains? opened graph)
    opened

    (some #(= (:ledger fluree) (:ledger %)) (vals opened))
    (throw (ex-info "Another graph is open in this ledger" {:type :graphs/ledger-in-use}))

    :else
    (assoc opened graph {:ledger  (:ledger fluree)
                         :opening (delay (let [system (start-graph place)]
                                           {:system system :used (use-or-stop use-graph system)}))})))


(defn open!
  "What `(use-graph parts)` gives, where `parts` has the started `:op-log`, `:datascript`
  and `:meaning` of the graph that is kept in `ledger`. Both are made at the first call for
  a graph and kept until Athens stops. That first call takes as long as loading the graph.

  Throws `:graphs/ledger-in-use` when another graph is open in this ledger."
  [{:keys [opened config]} graph ledger use-graph]
  (let [{:keys [opening]} (or (get @opened graph)
                              (-> opened
                                  (swap! with-opening (place (:config config) graph ledger) use-graph)
                                  (get graph)))]
    (try
      (:used @opening)
      (catch Exception ex
        ;; A delay would give the same exception for ever.
        (swap! opened #(cond-> % (identical? opening (get-in % [graph :opening])) (dissoc graph)))
        (throw ex)))))


(defn count-blocks
  "How many blocks a DataScript database has. A page is not a block."
  [db]
  (count (d/datoms db :aevt :block/string)))


(defn blocks-in
  "How many blocks a graph has, without opening it. Nil when Fluree does not answer."
  [{:keys [opened config]} graph ledger]
  (let [opening (get-in @opened [graph :opening])]
    (try
      (if (and opening (realized? opening))
        (count-blocks @(get-in @opening [:system :datascript :conn]))
        (op-log/count-of (assoc (get-in config [:config :fluree]) :ledger ledger) :block/string))
      (catch Exception ex
        (log/warn "The size of a graph is not known:" (.getName (class ex)))
        nil))))


(defrecord Graphs
  [config metrics opened first-graph]

  component/Lifecycle

  (start
    [component]
    (when (-> config :config :in-memory?)
      (log/warn "Athens starts with empty graphs each time (:in-memory?)"))
    (let [component (assoc component :opened (atom {}))]
      (assoc component :first-graph (open! component graph-access/first-graph nil identity))))


  (stop
    [component]
    (doseq [{:keys [opening]} (some-> opened deref vals)
            :when             (realized? opening)]
      (try
        (component/stop (:system @opening))
        (catch Exception ex
          (log/warn "A graph did not stop:" (.getName (class ex))))))
    (assoc component :opened nil :first-graph nil)))


(defn new-graphs
  "The graphs of an installation. Once started, `:first-graph` has the parts of the first
  one, as `open!` gives them for the others. Its counts need `:metrics` started before it."
  []
  (map->Graphs {}))
