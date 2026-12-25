(ns athens.self-hosted.components.datascript
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.resolver.atomic :as atomic]
    [athens.common.logging                :as log]
    [athens.self-hosted.op-log            :as op-log]
    [athens.self-hosted.web.persistence   :as persistence]
    [com.stuartsierra.component           :as component]
    [datascript.core                      :as d]))


(def ^:private legacy-identity-op-types
  "Graph event types emitted by the pre-SecureStore auth prototype."
  #{:user/invite
    :user/complete-invite
    :user/update-role
    :user/revoke
    :api-token/create
    :api-token/revoke})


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


(defn- replay!
  "Applies one log entry to conn."
  [conn {:keys [id event]}]
  (let [op-type (common-events/find-event-or-atomic-op-type event)]
    (try
      ;; Identity and credentials now live exclusively in SQLite, so
      ;; replay must advance past prototype auth events without
      ;; recreating their entities in the application graph. Current
      ;; submissions remain strict: these types are absent from the
      ;; graph schema and are not accepted by the write API.
      (when-not (contains? legacy-identity-op-types op-type)
        (atomic/resolve-transact! conn event))
      ;; Not the event, nor the message: both can hold graph text.
      (catch Exception ex
        (log/error "Skipped event" (pr-str id) op-type
                   "error:" (.getName (class ex)) (pr-str (select-keys (ex-data ex) [:type :reason]))
                   "at:" (str (first (.getStackTrace ex))))))))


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
      (let [{:keys [total last-id]}
            (reduce (fn [{:keys [total]} {:keys [id] :as entry}]
                      (replay! conn entry)
                      {:total (inc total) :last-id id})
                    {:total 0}
                    (op-log/entries log (or seq 0)))]
        (when (and path (< persistence/frequency total))
          (persistence/save! path @conn last-id))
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
