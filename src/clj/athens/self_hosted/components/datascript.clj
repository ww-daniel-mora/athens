(ns athens.self-hosted.components.datascript
  (:require
    [athens.common-db                      :as common-db]
    [athens.lib.logging.core               :as log]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.op-log             :as op-log]
    [athens.self-hosted.replay             :as replay]
    [athens.self-hosted.web.persistence    :as persistence]
    [com.stuartsierra.component            :as component]))


(defn- usable-snapshot
  "The db of the last snapshot with the sequence number it was made at, or nil.

  It can only be continued from an event that the log has. A log that was restored
  from a backup can lack it. What cannot be used is deleted, before a replay that
  fails could leave it for the next start."
  [log store]
  (let [[db id] (persistence/load store (op-log/id log))
        seq     (some->> id (op-log/seq-of log))]
    (if seq
      {:db db :seq seq}
      (persistence/clear! store))))


(defonce ^:private sizes (atom {}))


(defn- report-size!
  "Keeps the size metric at the size of all graphs together, from now on."
  [graph conn]
  (let [report! #(metrics/gauge-set! :athens/datascript-conn-datoms
                                     (reduce + (vals (swap! sizes assoc graph (count (:eavt %))))))]
    (add-watch conn ::size (fn [_ _ _ db] (report! db)))
    (report! @conn)))


(defn- forget-size!
  "Takes the graph out of the size metric."
  [graph conn]
  (remove-watch conn ::size)
  (metrics/gauge-set! :athens/datascript-conn-datoms (reduce + (vals (swap! sizes dissoc graph)))))


(defrecord Datascript
  [place op-log conn]

  component/Lifecycle

  (start
    [component]
    (let [log              (:connection op-log)
          store            (:snapshots place)
          {:keys [db seq]} (some->> store (usable-snapshot log))
          conn             (common-db/create-conn)]
      (some-> store persistence/clear-readable!)
      (when db
        (common-db/reset-conn! conn db)
        (log/info "Loaded the snapshot at" seq))
      (let [since   (or seq 0)
            last-id (atom nil)
            _       (op-log/follow! log since (fn [{:keys [id] :as entry}]
                                                (replay/apply-entry! conn entry)
                                                (reset! last-id id)))
            total   (- (op-log/position log) since)]
        (when (and store (< persistence/frequency total))
          (persistence/save! store (op-log/id log) @conn @last-id))
        (log/info "✅ Replayed" total "events."))
      ;; After the replay, which would report every step.
      (report-size! (:graph log) conn)
      (assoc component :conn conn)))


  (stop
    [component]
    (log/info "Stopping Datascript")
    (when conn
      (forget-size! (:graph (:connection op-log)) conn))
    (assoc component :conn nil)))


(defn new-datascript
  []
  (map->Datascript {}))
