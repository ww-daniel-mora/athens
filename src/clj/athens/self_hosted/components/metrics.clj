(ns athens.self-hosted.components.metrics
  "Prometheus metrics registry. See docs/OBSERVABILITY.md for the metric
  design and the staged implementation plan this component is part of."
  (:require
    [athens.common.logging      :as log]
    [com.stuartsierra.component :as component]
    [iapetos.collector.jvm      :as jvm]
    [iapetos.collector.ring     :as ring]
    [iapetos.core               :as prometheus]))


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
                          {:description "Number of datoms in the DataScript connection, sampled periodically"}))))


(defrecord Metrics
  [registry]

  component/Lifecycle

  (start
    [component]
    (log/info "Starting metrics component")
    (assoc component :registry (build-registry)))


  (stop
    [component]
    (log/info "Stopping metrics component")
    (assoc component :registry nil)))


(defn new-metrics
  []
  (map->Metrics {}))
