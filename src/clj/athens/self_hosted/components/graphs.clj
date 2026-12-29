(ns athens.self-hosted.components.graphs
  "The graphs of this installation that are in memory. Each has its own log,
  its own DataScript database, its own search by meaning and its own files, so nothing that
  works on one of them can reach another, and nothing of one is left when it is erased."
  (:require
    [athens.features.graph-access.core        :as graph-access]
    [athens.lib.logging.core                  :as log]
    [athens.self-hosted.changes               :as changes]
    [athens.self-hosted.components.datascript :as datascript]
    [athens.self-hosted.components.meaning    :as meaning]
    [athens.self-hosted.components.op-log     :as op-log-component]
    [athens.self-hosted.fluree                :as fluree]
    [athens.self-hosted.op-log                :as op-log]
    [athens.self-hosted.web.assets            :as web.assets]
    [athens.self-hosted.web.persistence       :as persistence]
    [com.stuartsierra.component               :as component]
    [datascript.core                          :as d]))


(defn- folder-of
  "The name of the folders of a graph. The first one has none: it was there before others."
  [graph]
  (when-not (= graph-access/first-graph graph)
    (str "graph-" graph)))


(defn- place
  "All that a graph needs to know, taken from the settings of the installation once:

  - `:graph`, its uid.
  - `:fluree`, the server and the ledger that its log is in.
  - `:snapshots`, a store of `web.persistence`, or nil.
  - `:files`, a store of `web.assets`.
  - `:embeddings`, the service for its search by meaning.

  These are plain values. No part of a graph gets the settings themselves, which name the
  ledger of the first graph. `ledger` is nil for that one."
  [{:keys [in-memory? fluree datascript assets encryption embeddings] :as settings} graph ledger]
  {:graph      graph
   :fluree     (assoc fluree :ledger (cond
                                       in-memory? (str "temporary-" (random-uuid))
                                       ledger     ledger
                                       :else      (:ledger fluree)))
   :snapshots  (persistence/store (cond-> settings
                                    (and ledger (:persist-base-path datascript))
                                    (update-in [:datascript :persist-base-path] str "/" (folder-of graph))))
   :files      (web.assets/make-store assets (:key encryption) (folder-of graph))
   :embeddings embeddings})


(defn- start-graph
  "The only way to open a graph, for the first one as for the others."
  [{:keys [graph files] :as place}]
  (log/info "Opening the graph" graph)
  (try
    (component/start (component/system-map
                       :place      place
                       :files      files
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
    (= :erased (get opened graph))
    (throw (ex-info "This graph is deleted" {:type :graphs/erased}))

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
  and `:meaning` of the graph that is kept in `ledger`, and its `:files`. Both are made at the first call for
  a graph and kept until Athens stops. That first call takes as long as loading the graph.

  Throws `:graphs/ledger-in-use` when another graph is open in this ledger, and
  `:graphs/erased` after `erase!`: a request can have been let in just before."
  [{:keys [opened config]} graph ledger use-graph]
  (let [{:keys [opening]} (or (when-some [known (get @opened graph)]
                                (when-not (= :erased known) known))
                              (-> opened
                                  (swap! with-opening (place (:config config) graph ledger) use-graph)
                                  (get graph)))]
    (try
      (:used @opening)
      (catch Exception ex
        ;; A delay would give the same exception for ever.
        (swap! opened #(cond-> % (identical? opening (get-in % [graph :opening])) (dissoc graph)))
        (throw ex)))))


(defn- stop-opened!
  "Stops the parts of a graph that was opened, and returns its log, or nil when it could
  not be opened. One that is being opened now is waited for."
  [{:keys [opening]}]
  (when-some [system (try (:system @opening) (catch Exception _ nil))]
    (component/stop system)
    (get-in system [:op-log :connection])))


(defn erase!
  "Closes a graph and deletes all that this installation keeps of it: its log, its vectors,
  its snapshots and its files. It cannot be opened again. Can be called again when it was
  not finished, and then does the rest.

  Throws `:fluree/unanswered` when Fluree does not answer, and what the file system or the
  S3 service throws. Refuses the first graph, with whose folders those of the others are."
  [{:keys [opened config]} graph ledger]
  (when (or (= graph-access/first-graph graph) (nil? ledger))
    (throw (ex-info "The first graph cannot be deleted" {:type :graphs/first})))
  (let [[before] (swap-vals! opened assoc graph :erased)
        known    (get before graph)
        place    (place (:config config) graph ledger)
        ;; In memory a graph has a ledger that no name leads to.
        fluree   (cond-> (:fluree place)
                   (:ledger known) (assoc :ledger (:ledger known)))
        delete!  (fn []
                   (doseq [connection (map #(fluree/connect (assoc fluree :ledger %))
                                           [(:ledger fluree) (meaning/ledger (:ledger fluree))])
                           :when      (fluree/ledger? connection)]
                     (fluree/drop-ledger! connection))
                   (some-> (:snapshots place) persistence/clear!)
                   (web.assets/delete-all! (:files place))
                   (changes/forget! graph))]
    (if-some [log (when (:ledger known) (stop-opened! known))]
      ;; Whoever is writing now is waited for, as they leave a snapshot after it. Whoever
      ;; comes after this finds no log.
      (op-log/alone log delete!)
      (delete!)))
  (log/info "Erased the graph" graph))


(defn count-blocks
  "How many blocks a DataScript database has. A page is not a block."
  [db]
  (count (d/datoms db :aevt :block/string)))


(defn blocks-in
  "How many blocks a graph has, without opening it. Nil when Fluree does not answer."
  [{:keys [opened config]} graph ledger]
  (let [{:keys [opening]} (get @opened graph)]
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
    (doseq [{:keys [opening]} (remove #{:erased} (some-> opened deref vals))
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
