(ns athens.self-hosted.clients
  "Client comms"
  (:require
    [athens.common-events                  :as common-events]
    [athens.common-events.schema           :as schema]
    [athens.common.logging                 :as log]
    [athens.self-hosted.components.metrics :as metrics]
    [org.httpkit.server                    :as http]))


;; Internal state
;; channel -> session info
(defonce clients (atom {}))


;; Client management API

(defn get-client-session
  [channel]
  (get @clients channel))


(defn get-client-sessions
  []
  (vals @clients))


(defn get-client-username
  [channel]
  (or (:username (get-client-session channel))
      "<unknown>"))


(defn remove-client!
  [channel]
  (log/debug "remove-client! username:" (get-client-username channel))
  (swap! clients dissoc channel)
  (metrics/gauge-set! :athens/websocket-connections-active (count @clients)))


(defn add-client!
  "Throws when the channel is closed: a client can leave before its first message is
  handled, and nothing would remove it."
  [channel session]
  (log/debug "add-client! username:" (:username session))
  (swap! clients assoc channel session)
  (metrics/gauge-set! :athens/websocket-connections-active (count @clients))
  ;; Asked last. Whoever leaves after this is found by `remove-client!`.
  (when-not (http/open? channel)
    (remove-client! channel)
    (throw (ex-info "This client has left" {:type :client-left}))))


;; Public send API

(defn- serialize-valid
  "The event as sent to clients, or nil when it is not valid: that is logged."
  [data]
  (let [type (common-events/find-event-or-atomic-op-type data)]
    (if (or (schema/valid-event-response? data)
            (schema/valid-server-event? data))
      (let [serialized-event (common-events/serialize data)
            errors           (when-not (common-events/ignore-serialized-event-validation? data)
                               (common-events/validate-serialized-event serialized-event))]
        (if errors
          (log/error "Not sending event-id:" (:event/id data) ", type:" type
                     ", invalid serialized event:" (str errors))
          serialized-event))
      ;; Not the explanation: it quotes the event.
      (log/error "Not sending event-id:" (:event/id data) ", type:" type ", invalid schema"))))


(defn check-sendable
  "Throws when event cannot be sent to clients. A change that is saved has to reach
  everyone, so this comes first."
  [event]
  (when-not (try
              (common-events/valid-serialized-event? (common-events/serialize event))
              ;; Transit goes 1000 levels deep.
              (catch RuntimeException _ false))
    (throw (ex-info "This change is too large" {:type :too-large}))))


(defn- send-serialized!
  [channel data serialized-event]
  (let [type (common-events/find-event-or-atomic-op-type data)]
    (metrics/inc! :athens/websocket-messages-total {:type (str (or type "response")) :direction "out"})
    (http/send! channel serialized-event)))


(defn send!
  "Send data to a client via `channel`"
  [channel data]
  (when-let [serialized-event (serialize-valid data)]
    (send-serialized! channel data serialized-event)))


(defn broadcast!
  "Broadcasts event to all connected clients"
  [{:event/keys [id] :as event}]
  (log/debug "Broadcasting event-id:" id "type:" (common-events/find-event-or-atomic-op-type event))
  (when (seq @clients)
    (when-let [serialized-event (serialize-valid event)]
      (doseq [channel (keys @clients)]
        (send-serialized! channel event serialized-event)))))


(defn disconnect-user!
  "Closes every connection of an account."
  [user-uid]
  (doseq [[channel session] @clients
          :when (= user-uid (:user/uid session))]
    (http/close channel)))
