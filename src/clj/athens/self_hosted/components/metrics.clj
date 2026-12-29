(ns athens.self-hosted.components.metrics
  "Prometheus metrics registry. Prometheus scrapes it."
  (:require
    [athens.lib.logging.core    :as log]
    [athens.self-hosted.version :as version]
    [com.stuartsierra.component :as component]
    [iapetos.collector.jvm      :as jvm]
    [iapetos.collector.ring     :as ring]
    [iapetos.core               :as prometheus]))


(defonce
  ^{:doc "The current metrics registry, set by the :metrics component's
  start/stop. Read directly (rather than threaded as a function argument)
  from call sites across the backend that need to record a metric but aren't
  otherwise wired into the component graph (e.g. clients.clj's bare atom-
  based client tracking) - mirrors the existing precedent of shared
  cross-cutting state in this codebase rather than introducing dependency
  injection purely for metrics. nil when the component isn't started
  (e.g. in unit tests that never boot the full system), so every call site
  using this must be nil-safe."}
  registry-atom
  (atom nil))


(defn- build-registry
  []
  (-> (prometheus/collector-registry)
      jvm/initialize
      ring/initialize
      (prometheus/register
        (prometheus/gauge :athens/websocket-connections-active
                          {:description "Number of currently connected WebSocket clients"})
        (prometheus/counter :athens/websocket-messages-total
                            {:description "WebSocket messages sent/received, by event type and direction"
                             :labels      [:type :direction]})
        (prometheus/counter :athens/event-processed-total
                            {:description "Events processed through the single-writer pipeline, by outcome"
                             :labels      [:status]})
        (prometheus/histogram :athens/event-processing-duration-seconds
                              {:description "Time spent processing one event through the single-writer pipeline"})
        (prometheus/histogram :athens/op-log-append-duration-seconds
                              {:description "Time to write one event to the op log and have it confirmed"
                               :buckets     [0.0005 0.001 0.0025 0.005 0.01 0.025 0.05 0.1 0.5 1 5]})
        (prometheus/gauge :athens/datascript-conn-datoms
                          {:description "Number of datoms in the graph that the server holds"})
        (prometheus/gauge :athens/meaning-blocks-waiting
                          {:description "Blocks that the search by meaning has not looked at since they changed"})
        (prometheus/counter :athens/invitation-email-deliveries-total
                            {:description "Invitation email delivery outcomes by non-sensitive transport classification"
                             :labels      [:status :error]})
        (prometheus/counter :athens/invitation-email-retries-total
                            {:description "Retry attempts for classified transient invitation email failures"})
        (prometheus/counter :athens/pages-created-total
                            {:description "Pages created, derived from accepted single-writer events"})
        (prometheus/counter :athens/blocks-created-total
                            {:description "Blocks created, derived from accepted single-writer events"})
        (prometheus/counter :athens/refs-created-total
                            {:description "Page-link/hashtag/block-ref references added, derived from accepted single-writer events"})
        (prometheus/counter :athens/auth-outcomes-total
                            {:description "Authentication outcomes, by credential path and result - never by identity"
                             :labels      [:path :outcome]})
        (prometheus/gauge :athens/build-info
                          {:description "Static build metadata, value is always 1 - read the version label"
                           :labels      [:version]}))))


;; Nil-safe recording helpers - the registry is nil whenever the :metrics
;; component isn't running (e.g. most unit tests never boot the full
;; component system), so every call site needs this check; centralizing it
;; here means call sites just call e.g. (metrics/inc! :athens/foo-total).
;; Defined before the Metrics component below since its own start uses
;; gauge-set! to record build info.

(defn inc!
  ([metric-key] (inc! metric-key nil))
  ([metric-key labels]
   (when-let [r @registry-atom]
     (prometheus/inc (if labels (r metric-key labels) (r metric-key)))))
  ;; The 2-arity collector-first form above always increments by 1 -
  ;; iapetos's own inc dispatch only accepts an explicit amount through its
  ;; registry-based (not already-fetched-collector) arities, so this one
  ;; goes through the registry directly rather than pre-fetching the
  ;; collector like the arities above do.
  ([metric-key labels amount]
   (when-let [r @registry-atom]
     (prometheus/inc r metric-key (or labels {}) amount))))


(defn observe!
  ([metric-key value] (observe! metric-key nil value))
  ([metric-key labels value]
   (when-let [r @registry-atom]
     (prometheus/observe (if labels (r metric-key labels) (r metric-key)) value))))


(defn gauge-set!
  ([metric-key value] (gauge-set! metric-key nil value))
  ([metric-key labels value]
   (when-let [r @registry-atom]
     (prometheus/set (if labels (r metric-key labels) (r metric-key)) value))))


(defrecord Metrics
  [registry]

  component/Lifecycle

  (start
    [component]
    (if registry
      component
      (let [r (build-registry)]
        (log/info "Starting metrics component")
        (reset! registry-atom r)
        (gauge-set! :athens/build-info {:version (version/current)} 1)
        (assoc component :registry r))))


  (stop
    [component]
    (log/info "Stopping metrics component")
    (reset! registry-atom nil)
    (assoc component :registry nil)))


(defn new-metrics
  []
  (map->Metrics {}))
