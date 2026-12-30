(ns athens.self-hosted.clients
  "Client comms"
  (:require
    [athens.common-events                  :as common-events]
    [athens.common-events.schema           :as schema]
    [athens.lib.logging.core               :as log]
    [athens.self-hosted.components.metrics :as metrics]
    [org.httpkit.server                    :as http]))


;; Internal state
;; channel -> session info. `:graph` is the uid of the graph that the connection is to.
;; `:still-active?` says whether its account may still be there.
(defonce clients (atom {}))


;; Client management API

(defn get-client-session
  [channel]
  (get @clients channel))


(defn- in-graph
  "The entries of the clients that have this graph open."
  [graph]
  (filter #(= graph (:graph (val %))) @clients))


(defn get-client-sessions
  "Of the clients that have this graph open."
  [graph]
  (map val (in-graph graph)))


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
  "Sends the event to every client that has this graph open, and to nobody else."
  [graph {:event/keys [id] :as event}]
  (log/debug "Broadcasting event-id:" id "type:" (common-events/find-event-or-atomic-op-type event))
  (when-some [channels (seq (map key (in-graph graph)))]
    (when-let [serialized-event (serialize-valid event)]
      (doseq [channel channels]
        (send-serialized! channel event serialized-event)))))


(defn disconnect-graph!
  "Closes every connection to one graph."
  [graph]
  (run! (comp http/close key) (in-graph graph)))


(defn disconnect-ended!
  "Closes every connection of someone who may not be in its graph any more, because their
  session or what a group gave them came to its end. Nobody does anything at that moment, so
  this has to be called again and again."
  []
  (doseq [[channel {:keys [still-active?]}] @clients
          :when (and still-active? (not (still-active?)))]
    (http/close channel)))


(defn disconnect-user!
  "Closes every connection of an account, or only those to one graph."
  ([user-uid]
   (disconnect-user! user-uid nil))
  ([user-uid graph]
   (doseq [[channel session] @clients
           :when (and (= user-uid (:user/uid session))
                      (contains? #{nil (:graph session)} graph))]
     (http/close channel))))
