(ns athens.self-hosted.web.persistence
  "Snapshots of a graph, so that a start does not replay its whole log. A snapshot
  is of one log, after one of its events, and only the last one is kept.

  `store` says where: `:folder`, and `:key` when they are encrypted."
  (:refer-clojure :exclude [load])
  (:require
    [athens.lib.encryption.core :as encryption]
    [athens.lib.logging.core    :as log]
    [clojure.data.json          :as json]
    [clojure.java.io            :as io]
    [clojure.string             :as str]
    [datascript.core            :as d])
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


(defn store
  "The store of a server's configuration, or nil when it keeps no snapshots."
  [{:keys [datascript encryption]}]
  (when-some [folder (:persist-base-path datascript)]
    {:folder folder
     :key    (encryption/purpose-key (:key encryption) "snapshots")}))


(defn- partial-file
  ^File [folder]
  (io/file folder "partial"))


(defn- snapshots
  [folder]
  (filter #(str/ends-with? (.getName ^File %) extension) (.listFiles (io/file folder))))


(defn- prefix
  [log-id]
  (str log-id "."))


(defn clear!
  "Deletes every snapshot, and what is left of one that was not finished."
  [{:keys [folder]}]
  (run! io/delete-file (snapshots folder))
  (io/delete-file (partial-file folder) true))


(defn clear-readable!
  "Deletes the snapshots that are not encrypted, when there is a key. Those of the other
  graphs, in folders below this one, too: such a graph may not be opened for a long time."
  [{:keys [folder key]}]
  (when key
    (doseq [^File file (file-seq (io/file folder))
            :when (and (.isFile file)
                       (or (str/ends-with? (.getName file) extension) (= "partial" (.getName file)))
                       (not (with-open [in (io/input-stream file)]
                              (encryption/encrypted? (.readNBytes in 5)))))]
      (io/delete-file file))))


(defn save!
  "Writes db as the snapshot of the log after the event, in place of any other."
  [{:keys [folder key]} log-id db event-id]
  (let [target  (io/file folder (str (prefix log-id) event-id extension))
        partial (partial-file folder)
        text    (json/write-str (d/serializable db))]
    (io/make-parents target)
    (if key
      (io/copy (encryption/encrypt key (.getName target) (.getBytes text "UTF-8")) partial)
      (spit partial text))
    ;; In one step, so that Athens stopping halfway leaves no half of one.
    (Files/move (.toPath partial) (.toPath target)
                (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE StandardCopyOption/REPLACE_EXISTING]))
    (run! io/delete-file (remove #{target} (snapshots folder)))))


(defn load
  "The snapshot of the log as [db event-id], or nil when there is none that can be
  read: a power cut can leave an empty file, and the encryption can have changed."
  [{:keys [folder key]} log-id]
  (when-some [^File file (first (filter #(str/starts-with? (.getName ^File %) (prefix log-id)) (snapshots folder)))]
    (try
      [(d/from-serializable (json/read-str (if key
                                             (String. (encryption/decrypt key (.getName file) (Files/readAllBytes (.toPath file))) "UTF-8")
                                             (slurp file))))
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
  [store log-id conn {:event/keys [id]}]
  (when (>= (get (swap! counts update log-id (fnil inc 0)) log-id) frequency)
    ;; First, so that a save that fails is not tried again at every event.
    (swap! counts dissoc log-id)
    (save! store log-id @conn id)
    true))
