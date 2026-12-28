(ns ^:no-doc athens.features.sync.impl.effects
  "What the events of the brick do to the connection."
  (:require
    [athens.async                     :as async]
    [athens.features.graph.core       :as graph]
    [athens.features.sync.impl.client :as client]
    [athens.features.sync.impl.events :as-alias events]
    [athens.features.sync.impl.hooks  :as hooks]
    [athens.lib.logging.core          :as log]
    [athens.types.user-types.db       :as types-db]
    [cljs.core.async                  :refer [go <!]]
    [cljs.core.async.interop          :refer [<p!]]
    [com.stuartsierra.component       :as component]
    [re-frame.core                    :as rf]))


;; TODO: temporary, and limits to one client opened.
(def ^:private self-hosted-client (atom nil))


;; One more at each call that starts or ends a connection. A health check does nothing
;; when the number is another one by the time that the server answers.
(defonce ^:private attempt (atom 0))


(defn- health-check
  [http-url success-cb failure-cb]
  (go (let [ch  (go (<p! (.. (js/fetch (str http-url "/health-check"))
                             (then (fn [response]
                                     (if (.-ok response)
                                       :success
                                       :failure)))
                             (catch (fn [_] :failure)))))]
        (condp = (<! (async/with-timeout ch 5000 :timed-out))
          :success   (success-cb)
          :timed-out (failure-cb)
          :failure   (failure-cb)))))


(rf/reg-fx
  ::connect!
  (fn [{:keys [url http-url ws-url]}]
    (log/debug "Connecting to" (pr-str url))
    (when @self-hosted-client
      (log/info "Already connected, restarting")
      (component/stop @self-hosted-client))
    (log/info "Health check")
    (let [this     (swap! attempt inc)
          if-still (fn [f] #(when (= this @attempt) (f)))]
      (health-check
        http-url
        (if-still (fn []
                    (log/info "Health check succeeded, connecting")
                    (reset! self-hosted-client (-> ws-url
                                                   client/new-ws-client
                                                   component/start))))
        (if-still (fn []
                    (log/warn "Health check failed")
                    (run! rf/dispatch (hooks/changed :unreachable {:then [::events/connection-failed]}))))))))


(rf/reg-fx
  ::disconnect!
  (fn []
    (log/debug "Disconnecting")
    (swap! attempt inc)
    (when @self-hosted-client
      (component/stop @self-hosted-client)
      (reset! self-hosted-client nil))))


(defn- refuse!
  "For an edit that can never be sent."
  [event]
  (rf/dispatch [::events/edit-refused event]))


;; events: those the server has not answered for, oldest first.
(rf/reg-fx
  ::accept-edits!
  (fn [events]
    (run! refuse! (client/accept-edits! events))))


(rf/reg-fx
  ::outage-over!
  (fn [_]
    (client/reset-reconnect-delay!)))


(def ^:private blocks-at-once 500)


(rf/reg-fx
  ::read-part!
  (fn [{:keys [question after]}]
    (when-some [id (client/read-part! question (max blocks-at-once (count (:uids question))) after)]
      (rf/dispatch [::events/reading id question]))))


;; From now on, what a view misses in the graph is asked of the server.
(rf/reg-fx
  ::ask-for-parts!
  (fn [{:keys [missed?]}]
    (graph/on-missing! (fn [question]
                         (when (client/ready?)
                           (rf/dispatch [::events/read-part question])
                           true)))
    (graph/connected! missed?)
    ;; The menu for "/" has them, and shows at the first key.
    (types-db/when-types-here! (constantly nil))))


(rf/reg-fx
  ::reconnect!
  (fn [_]
    (client/reconnect!)))


(rf/reg-fx
  ::send!
  (fn [event]
    (when (= :rejected (:result (client/send-edit! event)))
      (refuse! event))))
