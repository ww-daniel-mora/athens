(ns athens.self-hosted.components.secure-store
  "SQLite lifecycle for account, invitation, and credential state.

  Startup configures every connection for foreign keys, WAL, a bounded busy
  timeout, and IMMEDIATE transactions; Flyway validation/migration completes
  synchronously before this component can be injected into the web server."
  (:require
    [athens.common.logging      :as log]
    [clojure.string             :as str]
    [com.stuartsierra.component :as component]
    [next.jdbc                  :as jdbc])
  (:import
    (java.nio.file Files Path Paths)
    (javax.sql DataSource)
    (org.flywaydb.core Flyway)
    (org.sqlite SQLiteConfig SQLiteConfig$JournalMode
                SQLiteConfig$TransactionMode SQLiteDataSource)))


(defn- ensure-parent-directory!
  [database-path]
  (let [path   (Paths/get database-path (make-array String 0))
        parent (.getParent ^Path path)]
    (when parent
      (Files/createDirectories parent (make-array java.nio.file.attribute.FileAttribute 0)))))


(defn- validated-config
  [config]
  (let [{:keys [path busy-timeout-ms invite-ttl-days] :as secure-store}
        (-> config :config :secure-store)]
    (when-not (and (string? path) (not (str/blank? path)))
      (throw (ex-info ":secure-store :path must be a nonblank SQLite file path" {})))
    (when-not (and (integer? busy-timeout-ms) (pos? busy-timeout-ms))
      (throw (ex-info ":secure-store :busy-timeout-ms must be a positive integer" {})))
    (when-not (and (integer? invite-ttl-days) (pos? invite-ttl-days))
      (throw (ex-info ":secure-store :invite-ttl-days must be a positive integer" {})))
    secure-store))


(defn- make-datasource
  [database-path busy-timeout-ms]
  (ensure-parent-directory! database-path)
  (let [sqlite-config (doto (SQLiteConfig.)
                        (.enforceForeignKeys true)
                        (.setJournalMode SQLiteConfig$JournalMode/WAL)
                        (.setBusyTimeout (int busy-timeout-ms))
                        (.setTransactionMode SQLiteConfig$TransactionMode/IMMEDIATE))
        datasource    (SQLiteDataSource. sqlite-config)]
    (.setUrl datasource (str "jdbc:sqlite:" database-path))
    datasource))


(defn- migrate!
  [^DataSource datasource]
  (let [flyway (-> (Flyway/configure)
                   (.dataSource datasource)
                   (.locations (into-array String ["classpath:db/migration"]))
                   (.mixed false)
                   (.cleanDisabled true)
                   (.validateOnMigrate true)
                   (.load))]
    ;; validateOnMigrate checks all applied checksums before pending migrations
    ;; run. A separate pre-migrate validate rejects a correct fresh database in
    ;; Flyway 12 because every migration is necessarily pending.
    (.migrate flyway)
    (.validate flyway)))


(defrecord SecureStore
  [config datasource database-path invite-ttl-days]

  component/Lifecycle

  (start
    [component]
    (if datasource
      component
      (let [{:keys [path busy-timeout-ms invite-ttl-days]}
            (validated-config config)
            datasource (make-datasource path busy-timeout-ms)]
        (log/info "Starting SecureStore and applying validated Flyway migrations")
        (migrate! datasource)
        ;; Prove connection-level PRAGMAs are in effect on an ordinary domain
        ;; connection, not only Flyway's migration connection.
        (let [foreign-keys (-> (jdbc/execute-one! datasource ["PRAGMA foreign_keys"])
                               vals first)
              journal-mode (-> (jdbc/execute-one! datasource ["PRAGMA journal_mode"])
                               vals first str .toLowerCase)]
          (when-not (= 1 foreign-keys)
            (throw (ex-info "SecureStore foreign-key enforcement is disabled" {})))
          (when-not (= "wal" journal-mode)
            (throw (ex-info "SecureStore WAL mode is not active"
                            {:journal-mode journal-mode}))))
        (assoc component
               :datasource datasource
               :database-path path
               :invite-ttl-days invite-ttl-days))))

  (stop
    [component]
    ;; SQLiteDataSource opens short-lived connections and owns no pool to
    ;; close. Clearing the handle prevents use after component shutdown.
    (log/info "Stopping SecureStore")
    (assoc component :datasource nil :database-path nil)))


(defn new-secure-store [] (map->SecureStore {}))
