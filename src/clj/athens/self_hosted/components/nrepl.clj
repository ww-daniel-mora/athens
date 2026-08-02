(ns athens.self-hosted.components.nrepl
  (:require
    [athens.common.logging      :as log]
    [com.stuartsierra.component :as component]
    [nrepl.server               :as nrepl]))


(defn- cider-handler
  "Resolve CIDER lazily so loading this component does not require the
  interactive-only dependency until the configured server actually starts."
  []
  @(requiring-resolve 'cider.nrepl/cider-nrepl-handler))


(defrecord nReplServer
  [config server]

  component/Lifecycle

  (start
    [component]
    (if-let [nrepl-conf (get-in config [:config :nrepl])]
      (let [port    (:port nrepl-conf)
            handler (cider-handler)]
        (log/info "Starting NREPL server with config:" (pr-str nrepl-conf))
        (assoc component :server (nrepl/start-server :port port :handler handler)))
      component))


  (stop
    [component]
    (when server
      (log/info "Stopping NREPL server.")
      (nrepl/stop-server server))
    (dissoc component :server)))


(defn new-nrepl-server
  []
  (map->nReplServer {}))
