(ns athens.self-hosted.components.datascript
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.resolver.atomic :as atomic]
    [athens.common.logging                :as log]
    [athens.self-hosted.event-log         :as event-log]
    [athens.self-hosted.web.persistence   :as persistence]
    [clojure.pprint                       :as pp]
    [com.stuartsierra.component           :as component]
    [datascript.core                      :as d])
  (:import
    (clojure.lang
      ExceptionInfo)))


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


(defn- replay-source
  "Selects the graph state and event stream from one consistent log lineage.

  A persisted DataScript database is a disposable materialized view. Its event
  id is valid only while that id still exists in the authoritative event log.
  If the log was restored or replaced, discard the view and replay that log
  from its beginning instead of combining state from two lineages."
  [fluree persisted-db persisted-id]
  (cond
    (not (and persisted-db persisted-id))
    {:events (event-log/events fluree)}

    (holds-identity-data? persisted-db)
    (do
      (log/warn "Persisted DataScript checkpoint holds identity data; rebuilding the materialized view"
                (pr-str persisted-id))
      {:discarded-checkpoint persisted-id
       :events               (event-log/events fluree)})

    :else
    (try
      {:db     persisted-db
       :events (event-log/events fluree :since-event-id persisted-id)}
      (catch ExceptionInfo exception
        (if (event-log/missing-starting-id? exception)
          (do
            (log/warn "Persisted DataScript checkpoint is absent from the event log; rebuilding the materialized view"
                      (pr-str persisted-id))
            {:discarded-checkpoint persisted-id
             :events               (event-log/events fluree)})
          (throw exception))))))


(defrecord Datascript
  [config fluree conn]

  component/Lifecycle

  (start
    [component]
    (let [in-memory? (-> config :config :in-memory?)
          conn      (common-db/create-conn)
          persist-base-path (-> config :config :datascript :persist-base-path)
          [persisted-db persisted-id] (when persist-base-path
                                        (persistence/load persist-base-path))
          {:keys [db events discarded-checkpoint]}
          (if in-memory?
            {:events event-log/initial-events}
            (replay-source fluree persisted-db persisted-id))]
      (when discarded-checkpoint
        ;; Remove the invalid view before rebuilding so a failed replay cannot
        ;; make the next process trust the same incompatible checkpoint.
        (persistence/clear! persist-base-path))
      (when db
        (common-db/reset-conn! conn db)
        (log/info "Loaded persisted DataScript db as of event id" persisted-id))
      (log/info "Lazily replaying events into DataScript conn...")
      (let [total   (atom 0)
            last-id (atom nil)]
        ;; NB: don't hold a ref to the lazy event seq, otherwise they
        ;; can't be GC'd as we go and are all kept in memory at once.
        (doseq [[id data] events]
          (let [op-type (common-events/find-event-or-atomic-op-type data)]
            (log/info "Processing" (pr-str id) "with" op-type)
            (try
              ;; Identity and credentials now live exclusively in SQLite, so
              ;; replay must advance past prototype auth events without
              ;; recreating their entities in the application graph. Current
              ;; submissions remain strict: these types are absent from the
              ;; graph schema and are not accepted by the write API.
              (if (contains? legacy-identity-op-types op-type)
                (log/info "Skipping legacy identity event" (pr-str id))
                (atomic/resolve-transact! conn data))
              (swap! total inc)
              (reset! last-id id)
              (when (persistence/throttled-save! persist-base-path conn data)
                (log/info "Persisted DataScript db as of event id" id))
              (catch Error err
                (log/warn "Event that we've failed to process was:"
                          (with-out-str
                            (pp/pprint data)))
                (log/error err "Error during processing" (pr-str id)))
              (catch ExceptionInfo ex
                (log/warn "Event that we've failed to process was:"
                          (with-out-str
                            (pp/pprint data)))
                (log/error ex "Exception during processing" (pr-str id))))))
        (when (and discarded-checkpoint @last-id)
          ;; The normal checkpoint cadence may not be reached by a small log.
          ;; Persist the completed rebuild so future starts resume normally.
          (persistence/save! persist-base-path @conn @last-id)
          (log/info "Persisted rebuilt DataScript db as of event id" @last-id))
        (log/info "✅ Replayed" @total "events.")
        (common-db/health-check conn))
      (assoc component :conn conn)))


  (stop
    [component]
    (log/info "Stopping Datascript")
    (dissoc component :conn)))


(defn new-datascript
  []
  (map->Datascript {}))
