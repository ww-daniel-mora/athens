(ns athens.self-hosted.secure-store-test-helpers
  (:require
    [athens.features.accounts.core              :as accounts]
    [athens.features.graph-access.core          :as graph-access]
    [athens.features.membership.core            :as membership]
    [athens.lib.secrets.core                    :as secrets]
    [athens.self-hosted.components.secure-store :as secure-store-component]
    [com.stuartsierra.component                 :as component]
    [next.jdbc                                  :as jdbc])
  (:import
    (java.nio.file
      Files
      Path)
    (java.nio.file.attribute
      FileAttribute)
    (java.time
      Instant)))


(defn test-config
  [database-path]
  {:config {:in-memory? true
            :secure-store {:path database-path
                           :busy-timeout-ms 2000
                           :invite-ttl-days 7}}})


(defn with-store
  [f]
  (let [directory (Files/createTempDirectory
                    "athens-secure-store-test"
                    (make-array FileAttribute 0))
        database  (.resolve ^Path directory "secure-store.sqlite")
        store     (component/start
                    (assoc (secure-store-component/new-secure-store)
                           :config (test-config (str database))))]
    (try
      (f store)
      (finally
        (component/stop store)
        (doseq [path [database
                      (.resolve directory "secure-store.sqlite-shm")
                      (.resolve directory "secure-store.sqlite-wal")]]
          (Files/deleteIfExists ^Path path))
        (Files/deleteIfExists directory)))))


(defn bootstrap-admin!
  [store]
  (membership/first-admin!
    store {:email "admin@example.com"
           :display-name "Admin"
           :password "correct horse battery staple"}))


(defn insert-account!
  "Test-only deterministic account, in the first graph like any other."
  [store {:keys [uid email display-name role status]
          :or {role :member status :active}}]
  (let [timestamp (str (Instant/now))
        revoked-at (when (= status :revoked) timestamp)]
    (jdbc/execute-one!
      (:datasource store)
      ["INSERT INTO accounts
          (user_uid, email, email_normalized, display_name, role, status,
           auth_method, password_hash, oidc_issuer, oidc_subject,
           created_at, updated_at, revoked_at)
        VALUES (?, ?, ?, ?, ?, ?, 'password', ?, NULL, NULL, ?, ?, ?)"
       uid email (accounts/normalize-email email) display-name
       (name role) (name status) (secrets/hash-password "test-only-password")
       timestamp timestamp revoked-at])
    (jdbc/execute-one!
      (:datasource store)
      ["INSERT INTO graph_members (graph_uid, user_uid, role, added_at) VALUES (?, ?, ?, ?)"
       graph-access/first-graph uid (if (= :admin role) "owner" "member") timestamp])
    (accounts/active store uid)))
