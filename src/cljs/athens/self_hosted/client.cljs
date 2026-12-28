(ns athens.self-hosted.client
  "Self-Hosted Mode connector."
  (:require
    [athens.common-events              :as common-events]
    [athens.common-events.schema       :as schema]
    [athens.lib.logging.core           :as log]
    [athens.subs                       :as subs]
    [com.stuartsierra.component        :as component]
    [re-frame.core                     :as rf]
    [re-frame.db                       :as rf-db]))


(defonce ^:private ws-connection (atom nil))


;; Edits are not queued here. They are kept (features.own-edits)
;; until the server has answered for them, and every connection starts with
;; sending those again: an edit that got through before is only answered.
(defonce ^:private accepting-edits? (atom false))


(def ^:private no-timers {:attempts 0 :reconnect nil :answer nil})


(defonce ^:private timers (atom no-timers))


(def ^:private answer-timeout-ms 10000)
(def ^:private max-reconnect-delay-ms 30000)


(declare open-handler)
(declare message-handler)
(declare close-handler)


(defn- connect-to-self-hosted!
  [url]
  (log/info "WSClient Connecting to:" (pr-str url))
  (reset! ws-connection
          (doto (js/WebSocket. url)
            (.addEventListener "open" open-handler)
            (.addEventListener "message" message-handler)
            (.addEventListener "close" close-handler))))


(defn- remove-listeners!
  [connection]
  (doto connection
    (.removeEventListener "close" close-handler)
    (.removeEventListener "message" message-handler)
    (.removeEventListener "open" open-handler)))


(defn- clear-timer!
  [k]
  (js/clearTimeout (k @timers))
  (swap! timers assoc k nil))


(defn- reconnect-now!
  [url]
  (clear-timer! :reconnect)
  (connect-to-self-hosted! url))


(defn reset-reconnect-delay!
  "For when the connection works: the next one that is lost is tried again soon."
  []
  (swap! timers assoc :attempts 0))


(defn- reconnect-later!
  "Tries again after a second, and then twice as long after every failure. Never
  gives up: a phone can be without a network for hours."
  [url]
  (let [{:keys [attempts]} @timers
        delay-ms           (min max-reconnect-delay-ms (* 1000 (js/Math.pow 2 attempts)))]
    (log/info "WSClient scheduling reconnect in" delay-ms "ms to" (pr-str url))
    (clear-timer! :reconnect)
    (swap! timers assoc
           :attempts  (inc attempts)
           :reconnect (js/setTimeout #(reconnect-now! url) delay-ms))))


(defn- abandon!
  "Stops using connection, and starts over with another."
  [connection]
  (clear-timer! :answer)
  (reset! accepting-edits? false)
  (remove-listeners! connection)
  (.close connection)
  (rf/dispatch [:remote/connection-lost])
  (reconnect-later! (.-url connection)))


(defn- close-handler
  [event]
  (log/info "WSClient Disconnected unexpectedly")
  (abandon! (.-target event)))


(defn reconnect!
  "Drops the connection for a new one, which brings the graph up to date."
  []
  (when-let [connection @ws-connection]
    (abandon! connection)))


(defn- expect-answer!
  "The server answers everything it is sent. If nothing comes at all, the network
  went away without telling the browser."
  [connection]
  (when-not (:answer @timers)
    (swap! timers assoc :answer
           (js/setTimeout (fn []
                            (log/warn "WSClient got no answer, reconnecting")
                            (abandon! connection))
                          answer-timeout-ms))))


(defn open?
  "Checks if `connection` is open.
  If no args version called, `ws-connection` connection is checked.

  To close the connection stop the component."

  ([]
   (open? @ws-connection))

  ([connection]
   (and (not (nil? connection))
        (= (.-OPEN js/WebSocket)
           (.-readyState connection)))))


(defn close-for-behavior-harness!
  "Close the live socket without removing its close listener, exercising the
  same reconnect path as an unexpected network disconnect. Only exposed to
  the development-build behavior harness."
  []
  (when-let [connection @ws-connection]
    (.close connection)))


(defn send!
  "Sends an event to the server. Returns {:result :sent}, {:result :not-connected}
  or, when it can never be sent, {:result :rejected}."
  [data]
  (let [connection @ws-connection
        serialized (delay (common-events/serialize data))
        rejected   (fn [problem]
                     (log/warn "Not sending invalid event-id:" (pr-str (:event/id data))
                               ", type:" (pr-str (:event/type data)) (pr-str problem))
                     {:result :rejected
                      :reason :invalid-event-schema})]
    (cond
      (not (schema/valid-event? data))
      (rejected (schema/explain-event data))

      (common-events/validate-serialized-event @serialized)
      (rejected (common-events/validate-serialized-event @serialized))

      (not (open? connection))
      {:result :not-connected}

      :else
      (do
        (log/debug "event-id:" (pr-str (:event/id data)) ", type:" (pr-str (:event/type data)) "WSClient sending to server")
        (.send connection @serialized)
        (expect-answer! connection)
        {:result :sent}))))


(defn ready?
  "Whether the server has all that was edited before, and takes edits and questions."
  []
  (and @accepting-edits? (open?)))


(defn send-edit!
  "Like send!, but only once the server has every edit that was made before."
  [event]
  (if @accepting-edits?
    (send! event)
    {:result :not-connected}))


(defn read-part!
  "Asks for up to `limit` blocks that answer a question, from the start or `after` the
  part before. Returns the id that the answer has, or nil when there is no connection."
  [question limit after]
  (let [event (common-events/build-graph-read-event question limit after)]
    (when (= :sent (:result (send-edit! event)))
      (:event/id event))))


(defn accept-edits!
  "Sends the edits the server has not answered for, oldest first. From then on
  edits are sent as they are made. Returns those that can never be sent."
  [events]
  (log/info "WSClient sending" (count events) "unanswered edits")
  (reset! accepting-edits? true)
  (filterv #(= :rejected (:result (send! %))) events))


(defn- check-connection!
  "Called when the network or the user comes back, which is when a connection is
  likely to be dead or a reconnect worth trying at once."
  []
  (when-let [connection (when (= "visible" (.-visibilityState js/document))
                          @ws-connection)]
    (cond
      (:reconnect @timers) (reconnect-now! (.-url connection))
      @accepting-edits?    (send! (common-events/build-presence-update-event
                                    (get-in @rf-db/app-db [:presence :session-id]) {})))))


(def ^:private await-open-event-id (atom nil))


(defn- open-handler
  [_event]
  (log/info "WSClient Connected")
  ;; A plain, one-off deref, not rf/subscribe - this is a WebSocket "open"
  ;; event listener, never a Reagent render pass, so there's no reaction
  ;; for subscribe to attach to. See
  ;; athens.views.blocks.textarea-keydown/textarea-key-down's own
  ;; docstring for the full reasoning (first fixed there).
  (let [app-db                 @rf-db/app-db
        session-intro          {:username (subs/username-value app-db)
                                :color    (subs/color-value app-db)}
        {event-id :event/id
         :as      hello-event} (common-events/build-presence-hello-event session-intro (:remote/position app-db) :pages-only? true)]
    (reset! await-open-event-id event-id)
    (send! hello-event)))


(defn- finished-open-handler
  [{:event/keys [status] :reject/keys [data] :as event}]
  (reset! await-open-event-id nil)
  (if (= :accepted status)
    (do
      (log/info "Successfully connected to Lan-Party.")
      (rf/dispatch [:remote/connected]))

    (do
      (log/warn "Server rejected the connection handshake:" (pr-str event))

      (clear-timer! :answer)
      (remove-listeners! @ws-connection)
      (.close @ws-connection)
      (reset! ws-connection nil)

      ;; This is a session problem, not a generic connectivity one - the
      ;; server is reachable (it answered and rejected), just no
      ;; resolvable account on the session right now. Redirect
      ;; cleanly to the login page the same way a failed HTTP session
      ;; check already does, instead of alerting - "kicked to the login
      ;; page like every other app", not a dialog to dismiss.
      (rf/dispatch (if (= :other-version (:protocol-error data))
                     [:remote/other-version]
                     [:auth/session-invalid])))))


(defn- awaited-response-handler
  [{:event/keys [id status] :as packet}]
  (log/debug "event-id:" (pr-str id)
             "WSClient: response status:" (pr-str status))
  (cond
    (= @await-open-event-id id) (finished-open-handler packet)
    (= :rejected status)        (rf/dispatch [:remote/edit-refused packet])
    ;; Only logged events have a number, presence updates do not.
    (:event/seq packet)         (rf/dispatch [:remote/event-accepted packet])))


(defn- graph-loaded-handler
  [args]
  (log/debug "Received the graph")
  (rf/dispatch [:remote/graph-received args]))


(defn- graph-changed-handler
  [{:event/keys [id args]}]
  (rf/dispatch [:remote/apply-change (assoc args :id id)]))


(defn- presence-session-id-handler
  [{:keys [session-id]}]
  (log/info "Session id:" (pr-str session-id))
  (rf/dispatch [:presence/add-session-id session-id]))


(defn- presence-online-handler
  [args]
  (let [username (:username args)]
    (log/info "User online:" (pr-str username))
    (rf/dispatch [:presence/add-user args])))


(defn- presence-all-online-handler
  "args is a vector of users, e.g. [{:username \"Zeus\"}] "
  [args]
  (rf/dispatch [:presence/all-online args]))


(defn- presence-offline-handler
  [args]
  (let [username (:username args)]
    (log/info "User offine:" (pr-str username))
    (rf/dispatch [:presence/remove-user args])))


(defn- presence-update
  [args]
  (log/debug "User update:" (pr-str args))
  (rf/dispatch [:presence/update args]))


(defn- users-directory-updated-handler
  "The server sends the whole directory when someone joins."
  [{:keys [users]}]
  (rf/dispatch [:users/directory-fetched users]))


(defn- server-event-handler
  [{:event/keys [id type args] :as packet}]
  (log/debug "WSClient received from server."
             "event-id:" (pr-str id) ", type:" (pr-str type))
  (if (schema/valid-server-event? packet)

    (condp contains? type
      #{:graph/loaded}        (graph-loaded-handler args)
      #{:graph/changed}       (graph-changed-handler packet)
      #{:graph/part}          (rf/dispatch [:remote/part-received (assoc args :id id)])
      #{:presence/session-id} (presence-session-id-handler args)
      #{:presence/online}     (presence-online-handler args)
      #{:presence/all-online} (presence-all-online-handler args)
      #{:presence/offline}    (presence-offline-handler args)
      #{:presence/update}     (presence-update args)
      #{:users/directory-updated} (users-directory-updated-handler args))

    (log/warn "event-id:" (pr-str id)
              ", type:" (pr-str type)
              "WSClient Received invalid server event, explanation:" (pr-str (schema/explain-server-event packet)))))


(defn- message-handler
  [event]
  (clear-timer! :answer)
  (let [serialized-event (.-data event)
        data             (common-events/deserialize serialized-event)
        errors           (when-not (common-events/ignore-serialized-event-validation? data)
                           (common-events/validate-serialized-event serialized-event))]
    (cond
      errors                              (log/warn "Received invalid serialized event:" (pr-str errors))
      (schema/valid-event-response? data) (awaited-response-handler data)
      :else                               (server-event-handler data))))


(defrecord WSClient
  [url]

  component/Lifecycle

  (start
    [component]
    (log/info "WSClient starting with url:" url)
    (.addEventListener js/window "online" check-connection!)
    (.addEventListener js/document "visibilitychange" check-connection!)
    (connect-to-self-hosted! url)
    component)


  (stop
    [component]
    (log/info "WSClient stopping for url:" url)
    (.removeEventListener js/window "online" check-connection!)
    (.removeEventListener js/document "visibilitychange" check-connection!)
    (when-let [connection @ws-connection]
      (run! clear-timer! [:reconnect :answer])
      (reset! timers no-timers)
      (reset! accepting-edits? false)
      (remove-listeners! connection)
      (.close connection)
      (log/info "WSClient closed connection")
      (reset! ws-connection nil)
      (rf/dispatch [:conn-status :disconnected])
      component)))


(defn new-ws-client
  [url]
  (map->WSClient {:url url}))
