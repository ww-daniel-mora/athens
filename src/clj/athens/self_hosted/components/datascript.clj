(ns athens.self-hosted.components.datascript
  (:require
    [athens.common-db                     :as common-db]
    [athens.common.logging                :as log]
    [athens.self-hosted.history           :as history]
    [athens.self-hosted.op-log            :as op-log]
    [athens.self-hosted.web.persistence   :as persistence]
    [com.stuartsierra.component           :as component]
    [datascript.core                      :as d]))


(defn- holds-identity-data?
  "Whether a snapshot was written before accounts moved to the SecureStore.
  Every client is sent the whole graph, so such a snapshot would hand out
  password hashes and token hashes."
  [db]
  (boolean (some #(contains? #{"user" "api-token"} (namespace (:a %)))
                 (d/datoms db :eavt))))


(defn- usable-snapshot
  "The db of the last snapshot with the sequence number it was made at, or nil.

  A snapshot is a view of the log and can only be continued from an event that
  the log has. If the log was restored or replaced, the snapshot is of another
  graph."
  [log path]
  (when-some [[db id] (some-> path persistence/load)]
    (let [seq     (op-log/seq-of log id)
          problem (cond
                    (nil? seq)                "its last event is not in the op log"
                    (holds-identity-data? db) "it holds identity data")]
      (if-not problem
        {:db db :seq seq}
        (do
          (log/warn "Discarding the snapshot at" (pr-str id) "because" problem)
          ;; Before the replay, so that a replay that fails cannot leave it for
          ;; the next start.
          (persistence/clear! path)
          nil)))))


(defrecord Datascript
  [config op-log conn]

  component/Lifecycle

  (start
    [component]
    (let [log              (:connection op-log)
          path             (-> config :config :datascript :persist-base-path)
          {:keys [db seq]} (usable-snapshot log path)
          conn             (common-db/create-conn)]
      (when db
        (common-db/reset-conn! conn db)
        (log/info "Loaded the snapshot at" seq))
      (let [since   (or seq 0)
            last-id (atom nil)
            _       (op-log/follow! log since (fn [{:keys [id event]}]
                                                (d/reset-conn! conn (:db (history/replay @conn id event)))
                                                (reset! last-id id)))
            total   (- (op-log/position log) since)]
        (when (and path (< persistence/frequency total))
          (persistence/save! path @conn @last-id))
        (log/info "✅ Replayed" total "events."))
      (common-db/health-check conn)
      (assoc component :conn conn)))


  (stop
    [component]
    (log/info "Stopping Datascript")
    (dissoc component :conn)))


(defn new-datascript
  []
  (map->Datascript {}))
