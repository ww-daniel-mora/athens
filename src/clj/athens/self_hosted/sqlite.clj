(ns athens.self-hosted.sqlite
  "Opening, encrypting and migrating SQLite files, the same way for every one of them.

  An encrypted file is in the format of SQLCipher 4, with a key and no password."
  (:require
    [clojure.java.io :as io]
    [next.jdbc       :as jdbc])
  (:import
    (java.io
      File)
    (java.nio.channels
      FileChannel)
    (java.nio.file
      CopyOption
      Files
      OpenOption
      StandardCopyOption
      StandardOpenOption)
    (javax.sql
      DataSource)
    (org.flywaydb.core
      Flyway)
    (org.sqlite
      SQLiteConfig
      SQLiteConfig$JournalMode
      SQLiteConfig$SynchronousMode
      SQLiteConfig$TransactionMode
      SQLiteDataSource
      SQLiteErrorCode
      SQLiteException)
    (org.sqlite.mc
      SQLiteMCSqlCipherConfig)))


(defn datasource
  "A datasource for the file at path, whose directory is created if need be.
  A commit is on disk before it returns. `key`, 32 bytes or nil, encrypts the file."
  ^DataSource [path busy-timeout-ms ^bytes key]
  (some-> (File. ^String path) .getAbsoluteFile .getParentFile .mkdirs)
  (doto (SQLiteDataSource. (doto (if key
                                   (.build (.withRawUnsaltedKey (SQLiteMCSqlCipherConfig/getV4Defaults) key))
                                   (SQLiteConfig.))
                             (.enforceForeignKeys true)
                             (.setJournalMode SQLiteConfig$JournalMode/WAL)
                             (.setSynchronous SQLiteConfig$SynchronousMode/FULL)
                             (.setBusyTimeout (int busy-timeout-ms))
                             (.setTransactionMode SQLiteConfig$TransactionMode/IMMEDIATE)))
    (.setUrl (str "jdbc:sqlite:" path))))


(defn- plain?
  "Whether the file is a database that is not encrypted."
  [^File file]
  (and (.exists file)
       (with-open [in (io/input-stream file)]
         (= "SQLite format 3" (String. (.readNBytes in 15) "UTF-8")))))


(defn encrypt!
  "Encrypts the database at path with `key`, 32 bytes, if it is there and not encrypted.
  It is replaced in one step, and only by a complete one. Nothing else may use it."
  [^String path busy-timeout-ms ^bytes key]
  (let [file    (.getAbsoluteFile (File. path))
        partial (File. (str file ".partial"))]
    (when (plain? file)
      (.delete partial)
      (jdbc/execute! (datasource path busy-timeout-ms nil)
                     ["VACUUM INTO ?" (str (.toURI partial) "?cipher=sqlcipher&legacy=4&key=raw:"
                                           (apply str (map #(format "%02x" %) key)))])
      (when-not (= "ok" (-> (jdbc/execute-one! (datasource (str partial) busy-timeout-ms key) ["PRAGMA integrity_check"])
                            vals first))
        (throw (ex-info "The encrypted copy of the accounts is damaged. The accounts are as they were" {})))
      ;; On the disk before the move, which SQLite does not see to here.
      (with-open [channel (FileChannel/open (.toPath partial) (into-array OpenOption [StandardOpenOption/WRITE]))]
        (.force channel true))
      ;; What the last connection left there belongs to the file that goes.
      (run! #(.delete (File. (str file %))) ["-wal" "-shm"])
      (run! #(.delete (File. (str partial %))) ["-wal" "-shm"])
      (Files/move (.toPath partial) (.toPath file)
                  (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE StandardCopyOption/REPLACE_EXISTING])))))


(defn check-key
  "Throws when the database cannot be read with the key that the datasource has, or
  without one."
  [^DataSource datasource key]
  (try
    (jdbc/execute-one! datasource ["SELECT count(*) FROM sqlite_schema"])
    (catch SQLiteException ex
      (throw (if (= SQLiteErrorCode/SQLITE_NOTADB (.getResultCode ex))
               (ex-info (if key
                          "The accounts were encrypted with another key, or are damaged. Athens needs the key that they were encrypted with"
                          "The accounts are encrypted, and there is no key. Set ATHENS_ENCRYPTION_KEY_FILE to the file with the key that they were encrypted with")
                        {:type :sqlite/key})
               ex)))))


(defn migrate!
  "Applies the migrations at location, a classpath directory, that the database
  does not have yet. Fails if one it does have was edited since."
  [^DataSource datasource location]
  (let [flyway (-> (Flyway/configure)
                   (.dataSource datasource)
                   (.locations (into-array String [(str "classpath:" location)]))
                   (.mixed false)
                   (.cleanDisabled true)
                   (.validateOnMigrate true)
                   (.load))]
    ;; validateOnMigrate checks all applied checksums before pending migrations
    ;; run. A separate pre-migrate validate rejects a correct fresh database in
    ;; Flyway 12 because every migration is necessarily pending.
    (.migrate flyway)
    (.validate flyway)))
