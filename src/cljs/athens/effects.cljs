(ns athens.effects
  (:require
    [athens.async                :as async]
    [athens.autosize             :as autosize]
    [athens.common-db            :as common-db]
    [athens.common-events.schema :as schema]
    [athens.common.logging       :as log]
    [athens.common.sentry        :refer-macros [wrap-span-no-new-tx]]
    [athens.db                   :as db]
    [athens.reactive             :as reactive]
    [athens.self-hosted.client   :as client]
    [cljs-http.client            :as http]
    [cljs.core.async             :refer [go <!]]
    [cljs.core.async.interop     :refer [<p!]]
    [com.stuartsierra.component  :as component]
    [day8.re-frame.async-flow-fx]
    [goog.dom.selection          :refer [setCursorPosition]]
    [malli.core                  :as m]
    [malli.error                 :as me]
    [re-frame.core               :as rf]))


;; Effects

(rf/reg-fx
  :reset-conn!
  (fn [[new-db skip-health-check?]]
    ;; Remove the reactive watchers will resetting the conn to prevent
    ;; the watchers from processing a massive tx-report.
    (reactive/unwatch!)
    (wrap-span-no-new-tx "ds/reset-conn"
                         (common-db/reset-conn! db/dsdb new-db))
    (when-not skip-health-check?
      (wrap-span-no-new-tx "db/health-check"
                           (common-db/health-check db/dsdb)))
    (reactive/watch!)
    (rf/dispatch [:success-reset-conn])))


(rf/reg-fx
  :http
  (fn [{:keys [url method opts on-success on-failure]}]
    (go
      (let [http-fn (case method
                      :post http/post :get http/get
                      :put http/put :delete http/delete
                      :patch http/patch)
            ;; Proves this came from same-origin JS, not a cross-site form
            ;; POST - see components/web.clj's wrap-anti-forgery-except
            ;; -bearer. Merged once, here, at the single choke point every
            ;; state-changing call already funnels through - not at each
            ;; of the many individual :http dispatch call sites.
            opts    (update opts :headers merge {"X-Requested-With" "XMLHttpRequest"})
            res     (<! (http-fn url opts))
            {:keys [success body] :as all} res]
        (if success
          (rf/dispatch (conj on-success body))
          (rf/dispatch (conj on-failure all)))))))


(rf/reg-fx
  :timeout
  (let [timers (atom {})]
    (fn [{:keys [action id event wait]}]
      (case action
        :start (swap! timers assoc id (js/setTimeout #(rf/dispatch event) wait))
        :clear (do (js/clearTimeout (get @timers id))
                   (swap! timers dissoc id))))))


;; Focus the target block's textarea.
;; There can actually be multiple elements with the same #editable-uid-UID HTML id -
;; the same unique datascript block can be rendered multiple times: node-page, right
;; sidebar, linked/unlinked references. athens.autosize's node registry (last-mounted
;; wins per id) resolves this the same way document.querySelector('#id') effectively
;; did before (both just pick one candidate, neither actually implements "closest
;; ancestor to the currently active element" despite an earlier version of this
;; comment describing that as the intent - it was never actually built).

;; If an index is passed, set cursor to that index.

;; Previously found the target via a raw document.querySelector wrapped in a blind
;; 100ms setTimeout, to paper over the target's textarea sometimes not existing yet
;; (e.g. right after Enter creates a new block) - this stopped being reliable under
;; React 19/Reagent 2.0 (the *previous* editing block's textarea was observed staying
;; stuck in the DOM instead of reverting - see DEPENDENCY_MODERNIZATION_PLAN.md Phase
;; F), since a fixed delay is either too short (race) or an arbitrary tax on every
;; keystroke navigation. Now looks the target up in athens.autosize's registry
;; (populated synchronously by each textarea's own :ref callback) and, only if it
;; genuinely isn't mounted yet, retries on the next animation frame instead of
;; guessing a delay - resolves as soon as React actually commits the target, never
;; later.

;; TODO: some issues
;; - auto-focus on textarea
;; - uid sometimes nil

(defn- editing-target-node
  [uid]
  (let [[uid embed-id] (db/uid-and-embed-id uid)
        html-id        (str "editable-uid-" uid)]
    (if embed-id
      (or
        ;; find exact embed block
        (autosize/registered-node (str html-id "-embed-" embed-id))
        ;; find embedded that starts with current html id (embed id changed due to re-render)
        (autosize/registered-node-with-prefix (str html-id "-embed-")))
      ;; take default
      (autosize/registered-node html-id))))


(defn- focus-editing-target!
  [uid index attempts-left]
  (if-let [el (editing-target-node uid)]
    (do
      (.focus el)
      (when index
        (setCursorPosition el index)))
    (when (pos? attempts-left)
      (js/requestAnimationFrame #(focus-editing-target! uid index (dec attempts-left))))))


(rf/reg-fx
  :editing/focus
  (fn [[uid index]]
    ;; NOTE: Using 99999999999 is a hack, if the previous block has less character than mentioned then the default
    ;;       caret position will be last position. Otherwise, we would have to calculate the no. of characters in the
    ;;       block we are moving to, this calculation would be done on client side and, I am not sure if the calculation
    ;;       would be correct because between calculation on client side and block data on server can change.]
    (let [editing-index (if (= :end index)
                          999999999
                          index)]
      (if (nil? uid)
        (when-let [active-el (.-activeElement js/document)]
          (.blur active-el))
        ;; 10 animation frames (~166ms at 60fps) - a similar total budget to the old
        ;; 100ms setTimeout, but polled and resolved as soon as the target mounts.
        (focus-editing-target! uid editing-index 10)))))


;; todo(abhinav)
;; think of this + up/down + editing/focus for common up down press
;; and cursor goes to apt position rather than last visited point in the block(current)
;; inspirations - intelli-j's up/down
(rf/reg-fx
  :set-cursor-position
  (fn [[uid start end]]
    (js/setTimeout (fn []
                     (when-let [target (js/document.querySelector (str "#editable-uid-" uid))]
                       (.focus target)
                       (set! (.-selectionStart target) start)
                       (set! (.-selectionEnd target) end)))
                   100)))


(rf/reg-fx
  :alert/js!
  (fn [message]
    (js/alert message)))


(rf/reg-fx
  :confirm/js!
  (fn [[message true-cb false-cb]]
    (if (js/window.confirm message)
      (true-cb)
      (false-cb))))


(rf/reg-fx
  :right-sidebar/scroll-top
  (fn []
    (let [right-sidebar (js/document.querySelector ".right-sidebar-content")]
      (when right-sidebar
        (set! (.. right-sidebar -scrollTop) 0)))))


;; TODO: temporary, and limits to one client opened.
(def self-hosted-client (atom nil))


(defn self-hosted-health-check
  [http-url success-cb failure-cb]
  (go (let [ch  (go (<p! (.. (js/fetch (str http-url "/health-check"))
                             (then (fn [response]
                                     (if (.-ok response)
                                       :success
                                       :failure)))
                             (catch (fn [_] :failure)))))]
        (condp = (<! (athens.async/with-timeout ch 5000 :timed-out))
          :success   (success-cb)
          :timed-out (failure-cb)
          :failure   (failure-cb)))))


(rf/reg-fx
  :remote/client-connect!
  (fn [{:keys [url http-url ws-url]}]
    (log/debug ":remote/client-connect!" (pr-str url))
    (when @self-hosted-client
      (log/info ":remote/client-connect! already connected, restarting")
      (component/stop @self-hosted-client))
    (log/info ":remote/client-connect! health-check")
    (self-hosted-health-check
      http-url
      (fn []
        (log/info ":remote/client-connect! health-check success")
        (log/info ":remote/client-connect! connecting")
        (reset! self-hosted-client (-> ws-url
                                       client/new-ws-client
                                       component/start)))
      (fn []
        (log/warn ":remote/client-connect! health-check failure")
        ;; Same guard as the reconnect-loop's give-up path (see
        ;; athens.self-hosted.client/delayed-reconnect!) - one place
        ;; decides whether a connection failure is really an invalidated
        ;; session, not a re-implementation of that check at every site
        ;; that happens to notice a connection problem.
        (rf/dispatch [:auth/verify-session-or-redirect [:remote/connection-failed]])
        (rf/dispatch [:stage/fail-db-load])))))


(rf/reg-fx
  :remote/client-disconnect!
  (fn []
    (log/debug ":remote/client-disconnect!")
    (when @self-hosted-client
      (component/stop @self-hosted-client)
      (reset! self-hosted-client nil))))


(rf/reg-fx
  :remote/send-event-fx!
  (fn [event]
    (if (schema/valid-event? event)
      ;; valid event let's send it
      (do
        (log/debug "Sending event:" (pr-str event))
        (let [ret (client/send! event)]
          (when (= :rejected (:result ret))
            (rf/dispatch [:remote/reject-forwarded-event event])
            (log/warn "Tried to send invalid event. Error:" (pr-str (:reason ret))))))
      (let [explanation (-> schema/event
                            (m/explain event)
                            (me/humanize))]
        (log/warn "Tried to send invalid event. Error:" (pr-str explanation))))))


(rf/reg-fx
  :invoke-callback
  (fn [callback]
    (log/debug "Invoking callback")
    (callback)))
