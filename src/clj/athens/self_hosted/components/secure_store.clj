(ns athens.self-hosted.components.secure-store
  "SQLite lifecycle for account, invitation, and credential state.

  Startup configures every connection for foreign keys, WAL, a bounded busy
  timeout, and IMMEDIATE transactions; Flyway validation/migration completes
  synchronously before this component can be injected into the web server."
  (:require
    [athens.lib.encryption.core :as encryption]
    [athens.lib.logging.core    :as log]
    [athens.self-hosted.sqlite  :as sqlite]
    [clojure.string             :as str]
    [com.stuartsierra.component :as component]
    [next.jdbc                  :as jdbc]))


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


(defrecord SecureStore
  [config datasource database-path invite-ttl-days]

  component/Lifecycle

  (start
    [component]
    (if datasource
      component
      (let [{:keys [path busy-timeout-ms invite-ttl-days]}
            (validated-config config)
            key        (encryption/purpose-key (-> config :config :encryption :key) "accounts")
            _          (when key
                         (sqlite/encrypt! path busy-timeout-ms key))
            datasource (sqlite/datasource path busy-timeout-ms key)]
        (sqlite/check-key datasource key)
        (log/info "Starting SecureStore and applying validated Flyway migrations")
        (sqlite/migrate! datasource "db/migration")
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


(defn new-secure-store
  []
  (map->SecureStore {}))
