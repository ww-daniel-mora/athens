(ns athens.self-hosted.sqlite
  "Opening and migrating SQLite files, the same way for every one of them."
  (:import
    (java.io
      File)
    (javax.sql
      DataSource)
    (org.flywaydb.core
      Flyway)
    (org.sqlite
      SQLiteConfig
      SQLiteConfig$JournalMode
      SQLiteConfig$SynchronousMode
      SQLiteConfig$TransactionMode
      SQLiteDataSource)))


(defn datasource
  "A datasource for the file at path, whose directory is created if need be.
  A commit is on disk before it returns."
  ^DataSource [path busy-timeout-ms]
  (some-> (File. ^String path) .getAbsoluteFile .getParentFile .mkdirs)
  (doto (SQLiteDataSource. (doto (SQLiteConfig.)
                             (.enforceForeignKeys true)
                             (.setJournalMode SQLiteConfig$JournalMode/WAL)
                             (.setSynchronous SQLiteConfig$SynchronousMode/FULL)
                             (.setBusyTimeout (int busy-timeout-ms))
                             (.setTransactionMode SQLiteConfig$TransactionMode/IMMEDIATE)))
    (.setUrl (str "jdbc:sqlite:" path))))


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
