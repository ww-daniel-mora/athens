(ns athens.self-hosted.components.config
  "Athens Self-Hosted Configuration management"
  (:require
    [athens.lib.logging.core    :as log]
    [clojure.edn                :as edn]
    [clojure.java.io            :as io]
    [clojure.string             :as str]
    [com.stuartsierra.component :as component]
    [config.core                :as cfg]))


(def ^:private settings
  "The keys of the configuration. What it is read from also has every environment
  variable of this process."
  [:http :encryption :fluree :embeddings :transcription :language-model :datascript :secure-store :assets :metrics :oidc :scim :ldap :nrepl
   :in-memory? :bootstrap-token :athens-debug])


(defn- load-settings
  []
  (let [default-config (-> "config.default.edn" io/resource slurp edn/read-string)
        _              (when (nil? default-config)
                         (throw (ex-info "Cannot load default-config" {})))
        config         (cfg/reload-env)
        merged-config  (cfg/merge-maps default-config config (:config-edn config))
        ;; :in-memory? starts with an empty graph each time - useful for dev/test
        ;; instances, but must never be silently reachable via CONFIG_EDN
        ;; alone in a real deployment, or persistence disappears with no
        ;; warning. Requires the operator to also opt into ATHENS_DEBUG.
        merged-config  (if (and (:in-memory? merged-config)
                                (not (:athens-debug config)))
                         (do
                           (log/warn "in-memory? was requested but ATHENS_DEBUG is not set; forcing in-memory? false")
                           (assoc merged-config :in-memory? false))
                         merged-config)
        ;; Snapshots belong to a log that is still there next time.
        merged-config  (cond-> merged-config
                         (:in-memory? merged-config) (assoc-in [:datascript :persist-base-path] nil))
        merged-config  (update merged-config :bootstrap-token
                               #(or % (not-empty (:athens-bootstrap-token config))))
        merged-config  (update-in merged-config [:fluree :token]
                                  #(or %
                                       (not-empty (:fluree-token config))
                                       (some-> (not-empty (:fluree-token-file config)) slurp not-empty)))
        ;; Only from a file, which a key service puts there: the key must not be in the
        ;; configuration, on the disk that it protects. An empty file is a wrong key, not a
        ;; wish for no encryption.
        merged-config  (assoc-in merged-config [:encryption :key]
                                 (some-> (not-empty (:athens-encryption-key-file config)) slurp str/trim))
        merged-config  (update-in merged-config [:transcription :key]
                                  #(or % (not-empty (:transcription-api-key config))))
        merged-config  (update-in merged-config [:embeddings :key]
                                  #(or % (not-empty (:embeddings-api-key config))))
        merged-config  (update-in merged-config [:language-model :key]
                                  #(or % (not-empty (:language-model-api-key config))))
        merged-config  (update-in merged-config [:scim :token]
                                  #(or % (not-empty (:scim-token config))))
        merged-config  (update-in merged-config [:ldap :password]
                                  #(or % (not-empty (:ldap-password config))))]
    (select-keys merged-config settings)))


(defrecord Configuration
  [config]

  component/Lifecycle

  (start
    [component]
    (if config
      component
      (do
        ;; Never log the configuration itself: it holds secrets.
        (log/info "Starting configuration component")
        (assoc component :config (load-settings)))))


  (stop
    [component]
    (log/info "Stopping configuration component")
    (assoc component :config nil)))


(defn new-config
  []
  (map->Configuration {}))
