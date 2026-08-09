(ns athens.self-hosted.components.metrics
  "Prometheus metrics registry. See docs/OBSERVABILITY.md for the metric
  design and the staged implementation plan this component is part of."
  (:require
    [athens.common.logging      :as log]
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
        (prometheus/histogram :athens/fluree-operation-duration-seconds
                              {:description "Time spent on a Fluree transact or query call"
                               :labels      [:op]})
        (prometheus/counter :athens/fluree-write-retries-total
                            {:description "Number of times a Fluree write was retried after a timeout"})
        (prometheus/gauge :athens/datascript-conn-datoms
                          {:description "Number of datoms in the DataScript connection, sampled periodically"})
        (prometheus/counter :athens/invitation-email-deliveries-total
                            {:description "Invitation email delivery outcomes by non-sensitive transport classification"
                             :labels      [:status :error]})
        (prometheus/counter :athens/invitation-email-retries-total
                            {:description "Retry attempts for classified transient invitation email failures"}))))


(defrecord Metrics
  [registry]

  component/Lifecycle

  (start
    [component]
    (log/info "Starting metrics component")
    (let [r (build-registry)]
      (reset! registry-atom r)
      (assoc component :registry r)))


  (stop
    [component]
    (log/info "Stopping metrics component")
    (reset! registry-atom nil)
    (assoc component :registry nil)))


(defn new-metrics
  []
  (map->Metrics {}))


;; Nil-safe recording helpers - the registry is nil whenever the :metrics
;; component isn't running (e.g. most unit tests never boot the full
;; component system), so every call site needs this check; centralizing it
;; here means call sites just call e.g. (metrics/inc! :athens/foo-total).

(defn inc!
  ([metric-key] (inc! metric-key nil))
  ([metric-key labels]
   (when-let [r @registry-atom]
     (prometheus/inc (if labels (r metric-key labels) (r metric-key))))))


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
