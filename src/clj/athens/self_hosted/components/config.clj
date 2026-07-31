(ns athens.self-hosted.components.config
  "Athens Self-Hosted Configuration management"
  (:require
    [athens.common.logging      :as log]
    [clojure.edn                :as edn]
    [clojure.java.io            :as io]
    [clojure.pprint             :as pp]
    [com.stuartsierra.component :as component]
    [config.core                :as cfg]))


(defrecord Configuration
  []

  component/Lifecycle

  (start
    [component]
    (let [default-config (-> "config.default.edn" io/resource slurp edn/read-string)
          _              (when (nil? default-config)
                           (throw (ex-info "Cannot load default-config" {})))
          config         (cfg/reload-env)
          merged-config  (cfg/merge-maps default-config config (:config-edn config))
          ;; :in-memory? skips Fluree entirely - useful for fast dev/test
          ;; instances, but must never be silently reachable via CONFIG_EDN
          ;; alone in a real deployment, or persistence disappears with no
          ;; warning. Requires the operator to also opt into ATHENS_DEBUG.
          merged-config  (if (and (:in-memory? merged-config)
                                  (not (:athens-debug config)))
                           (do
                             (log/warn "in-memory? was requested but ATHENS_DEBUG is not set; forcing in-memory? false")
                             (assoc merged-config :in-memory? false))
                           merged-config)]
      (log/info "Starting configuration component")
      (log/debug "Merged configuration:" (with-out-str
                                           (pp/pprint merged-config)))
      (assoc component :config merged-config)))


  (stop
    [component]
    (log/info "Stopping configuration component")
    (assoc component :config nil)))


(defn new-config
  []
  (map->Configuration {}))

