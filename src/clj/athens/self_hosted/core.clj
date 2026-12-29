(ns athens.self-hosted.core
  "Athens Self Hosted Backend entry point."
  (:gen-class)
  (:require
    [athens.lib.logging.core                  :as log]
    [athens.self-hosted.components.config     :as cfg]
    [athens.self-hosted.components.graphs     :as graphs]
    [athens.self-hosted.components.invitation-mailer :as invitation-mailer]
    [athens.self-hosted.components.metrics    :as metrics]
    [athens.self-hosted.components.nrepl      :as nrepl]
    [athens.self-hosted.components.oidc       :as oidc]
    [athens.self-hosted.components.secure-store :as secure-store]
    [athens.self-hosted.components.web        :as web]
    [athens.self-hosted.secure-store          :as secure-store-domain]
    [clojure.string                           :as string]
    [com.stuartsierra.component               :as component]))


(defn new-system
  "Creates new system map"
  []
  (log/debug "Building new system map")
  (let [first-graph (graphs/components secure-store-domain/first-graph)]
    (component/system-map
      :config     (cfg/new-config)
      :metrics    (metrics/new-metrics)
      :invitation-mailer (component/using (invitation-mailer/new-invitation-mailer)
                                          [:metrics])
      :oidc       (component/using (oidc/new-oidc)
                                   [:config])
      :secure-store (component/using (secure-store/new-secure-store)
                                     [:config])
      :op-log     (:op-log first-graph)
      :datascript (:datascript first-graph)
      :meaning    (:meaning first-graph)
      :graphs     (component/using (graphs/new-graphs)
                                   [:config :metrics])
      :webserver  (component/using (web/new-web-server)
                                   [:config :datascript :op-log :meaning :graphs :metrics :oidc :secure-store :invitation-mailer])
      :nrepl      (component/using (nrepl/new-nrepl-server)
                                   [:config]))))


(def system (new-system))


(defn- why
  "What to say about a component that did not start. Its exception holds the whole
  configuration, and so every secret: Java would print that."
  [ex]
  (let [cause   (or (ex-cause ex) ex)
        ;; What a library says can quote what it was given.
        athens? (some-> (first (.getStackTrace ^Throwable cause)) .getClassName (string/starts-with? "athens."))]
    (str (name (:system-key (ex-data ex) :unknown)) ": " (.getName (class cause))
         (when athens? (str ", " (ex-message cause))))))


(defn -main
  [& _args]
  (log/info "Athens Self-Hosted Starting")
  (try
    (alter-var-root #'system component/start)
    (log/info "Athens Self-Hosted ready to do thy bidding")
    (catch Exception ex
      (log/error "Athens cannot start." (why ex))
      (System/exit 1))))
