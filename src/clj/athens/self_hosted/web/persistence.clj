(ns athens.self-hosted.web.persistence
  "Snapshots of a graph, so that a start does not replay its whole log. A snapshot
  is of one log, after one of its events, and only the last one is kept."
  (:refer-clojure :exclude [load])
  (:require
    [athens.lib.logging.core :as log]
    [clojure.data.json     :as json]
    [clojure.java.io       :as io]
    [clojure.string        :as str]
    [datascript.core       :as d])
  (:import
    (java.io
      File)
    (java.nio.file
      CopyOption
      Files
      StandardCopyOption)
    (java.util
      UUID)))


(def ^:private extension ".json")


(defn- snapshots
  [folder]
  (filter #(str/ends-with? (.getName ^File %) extension) (.listFiles (io/file folder))))


(defn- prefix
  [log-id]
  (str log-id "."))


(defn clear!
  "Deletes every snapshot in folder."
  [folder]
  (run! io/delete-file (snapshots folder)))


(defn save!
  "Writes db as the snapshot of the log after the event, in place of any other."
  [folder log-id db event-id]
  (let [target  (io/file folder (str (prefix log-id) event-id extension))
        partial (io/file folder "partial")]
    (io/make-parents target)
    (spit partial (json/write-str (d/serializable db)))
    ;; In one step, so that Athens stopping halfway leaves no half of one.
    (Files/move (.toPath partial) (.toPath target)
                (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE StandardCopyOption/REPLACE_EXISTING]))
    (run! io/delete-file (remove #{target} (snapshots folder)))))


(defn load
  "The snapshot of the log as [db event-id], or nil when there is none that can be
  read: a power cut can leave an empty file."
  [folder log-id]
  (when-some [^File file (first (filter #(str/starts-with? (.getName ^File %) (prefix log-id)) (snapshots folder)))]
    (try
      [(d/from-serializable (json/read-str (slurp file)))
       (UUID/fromString (subs (.getName file)
                              (count (prefix log-id))
                              (- (count (.getName file)) (count extension))))]
      (catch Exception ex
        ;; Not the message, which can quote the file.
        (log/warn "Cannot read the snapshot, replaying the log instead:" (.getName (class ex)))
        nil))))


(def frequency
  "Events between two snapshots."
  100)


;; How many events each log had since its last snapshot.
(defonce ^:private counts (atom {}))


(defn throttled-save!
  "Saves at every `frequency`th call for a log. Returns whether it did."
  [folder log-id conn {:event/keys [id]}]
  (when (>= (get (swap! counts update log-id (fnil inc 0)) log-id) frequency)
    ;; First, so that a save that fails is not tried again at every event.
    (swap! counts dissoc log-id)
    (save! folder log-id @conn id)
    true))
