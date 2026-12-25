(ns athens.self-hosted.op-log
  "The ordered record of every change to a graph: one SQLite file per graph.

  An entry is an event as the server accepted it, under a sequence number that
  only grows. Entries are never changed or removed; the database refuses.

  Never holds accounts, credentials or roles, which live in the SecureStore."
  (:require
    [athens.self-hosted.sqlite :as sqlite]
    [clojure.edn               :as edn]
    [next.jdbc                 :as jdbc]
    [next.jdbc.result-set      :as result-set])
  (:import
    (java.io
      File)
    (java.sql
      Connection)
    (java.util
      UUID)))


(defn open!
  "Opens the log at path, creating it if it is not there. The log is one
  connection, because one process writes it, one op at a time."
  ^Connection [path]
  (let [datasource (sqlite/datasource path 5000)]
    (sqlite/migrate! datasource "db/op-log")
    (jdbc/get-connection datasource)))


(defn open-temporary!
  "A log that is gone when the process ends."
  ^Connection []
  (let [file (doto (File/createTempFile "athens-ops" ".sqlite") .deleteOnExit)]
    (open! (.getPath file))))


(defn close!
  [^Connection log]
  (.close log))


(defn append!
  "Records event under id and returns its sequence number. Throws if id is
  already there."
  [log ^UUID id event]
  (:seq (jdbc/execute-one! log
                           ["INSERT INTO ops (id, data) VALUES (?, ?) RETURNING seq" (str id) (pr-str event)]
                           {:builder-fn result-set/as-unqualified-maps})))


(defn append-all!
  "Records [id event] pairs in order: all of them, or none."
  [log entries]
  (jdbc/with-transaction [tx log]
                         (doseq [[id event] entries]
                           (append! tx id event))))


(defn seq-of
  "Sequence number of the event with id, or nil."
  [log id]
  (:seq (jdbc/execute-one! log
                           ["SELECT seq FROM ops WHERE id = ?" (str id)]
                           {:builder-fn result-set/as-unqualified-maps})))


(defn last-seq
  "Sequence number of the newest entry, or 0 when there is none."
  [log]
  (:seq (jdbc/execute-one! log
                           ["SELECT coalesce(max(seq), 0) AS seq FROM ops"]
                           {:builder-fn result-set/as-unqualified-maps})))


(defn entries
  "The {:seq :id :event} after sequence number since, oldest first. Reducible,
  not a seq: entries are read as they are used, so a long log is never in memory."
  [log since]
  (eduction (map (fn [{:keys [seq id data]}]
                   {:seq   seq
                    :id    (UUID/fromString id)
                    :event (edn/read-string data)}))
            (jdbc/plan log
                       ["SELECT seq, id, data FROM ops WHERE seq > ? ORDER BY seq" since]
                       {:fetch-size 100})))
