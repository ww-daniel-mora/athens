(ns athens.telemetry
  "Client-side half of docs/adr/0006's self-hosted telemetry: two Telemere
  handlers (see athens.lib.logging.core, which every warn/error/debug/info
  call site in the codebase already funnels through via tel/log!) - one
  keeps a small rolling breadcrumb buffer, the other batches warn/error
  signals to the backend's own log stream. No third-party service.

  Anti-recursion invariant: every function in THIS namespace uses raw
  js/console.* for its own internal problems (a failed send, a
  stringification error, a rate-limit drop) - never athens.lib.logging.core
  or tel/log! - otherwise a telemetry-send failure would re-enter the
  exact handler pipeline it just failed in."
  (:require
    [athens.common.telemetry-limits :as limits]
    [athens.event-correlation :as event-correlation]
    [athens.router  :as router]
    [athens.util    :as util]
    [re-frame.core  :as rf]
    [re-frame.db    :as rf-db]
    [taoensso.telemere :as tel]))


;; Not ^:private - exercised directly by test/athens/telemetry_test.cljs.
(def breadcrumbs (atom []))


(def flush-delay-ms 250)
(def pending (atom []))
(def ^:private flush-timer (atom nil))


(defn safe-str
  "Never throws - a stringification failure must not itself become a
  second problem to report."
  [x]
  (try
    (if (string? x) x (pr-str x))
    (catch :default _ "<unstringifiable>")))


(defn- text
  "The message of a signal. athens.lib.logging.core keeps an exception apart from
  the message of its `:log` signal, and the text starts with it here."
  [{:keys [kind error msg_]}]
  (let [message (safe-str (force msg_))]
    (cond
      (not (and error (= :log kind))) message
      (= "" message)                  (safe-str error)
      :else                           (str (safe-str error) " " message))))


(defn signal->breadcrumb-line
  [{:keys [level id run-nsecs] :as signal}]
  (if run-nsecs
    (str (name level) ": " id " " (/ (js/Math.round (/ run-nsecs 1e5)) 10) "ms")
    (str (name level) ": " (text signal))))


(defn breadcrumb-handler
  "No :min-level override - inherits the global min-level, so this sees
  debug/info signals too (that's the point: a subsequent warn/error's
  entry reads this buffer for trailing context). Never sends anything
  over the network itself."
  [signal]
  (try
    (swap! breadcrumbs (fn [bs] (vec (take-last limits/max-breadcrumbs (conj bs (signal->breadcrumb-line signal))))))
    (catch :default e (js/console.warn "athens.telemetry: breadcrumb-handler failed" e))))


(defn- base-entry
  "Fields common to both a mirrored tel/log! signal and a raw
  window.onerror capture."
  []
  {:route        (try (some-> (router/current-route-name-value @rf-db/app-db) safe-str)
                      (catch :default _ nil))
   :app-version  (try (util/athens-version) (catch :default _ nil))
   :client-time  (.toISOString (js/Date.))
   :user-agent   (try js/navigator.userAgent (catch :default _ nil))
   :event-id     (try (some-> (event-correlation/current) str) (catch :default _ nil))
   :breadcrumbs  @breadcrumbs})


(defn- entry-from-signal
  [{:keys [level] :as signal}]
  (assoc (base-entry)
         :level   (name level)
         :message (text signal)))


(defn- flush-pending!
  []
  (reset! flush-timer nil)
  (let [entries @pending]
    (reset! pending [])
    (when (seq entries)
      (try
        (rf/dispatch [:telemetry/send! entries])
        (catch :default e (js/console.warn "athens.telemetry: failed to dispatch send!" e))))))


(defn- schedule-flush!
  []
  (when-not @flush-timer
    (reset! flush-timer (js/setTimeout flush-pending! flush-delay-ms))))


(defn http-telemetry-handler
  "Only warn/error signals reach this (see :min-level in init!'s
  add-handler! call) - accumulates into a small batch, flushed on a
  short timer so a burst of related signals becomes one request, not
  one per signal. Telemere's own :limit dispatch option is the actual
  rate-cap (see init!) - this handler doesn't reimplement one."
  [signal]
  (try
    (swap! pending (fn [p] (vec (take limits/max-entries (conj p (limits/fit (entry-from-signal signal)))))))
    (schedule-flush!)
    (catch :default e (js/console.warn "athens.telemetry: http-telemetry-handler failed" e))))


(defn report-uncaught!
  "Called directly from core.cljs's window.onerror handler, bypassing
  tel/log! - an uncaught exception isn't a logging call site, so
  it builds and queues an entry the same way http-telemetry-handler
  would, straight from the raw error."
  [message {:keys [source lineno colno]} stack]
  (try
    (let [entry (assoc (base-entry)
                       :level   "error"
                       :message (safe-str (str message " (" source ":" lineno ":" colno ")"))
                       :stack   stack)]
      (swap! pending (fn [p] (vec (take limits/max-entries (conj p (limits/fit entry)))))))
    (schedule-flush!)
    (catch :default e (js/console.warn "athens.telemetry: report-uncaught! failed" e))))


(defn init!
  "Registers both handlers - called once from core.cljs's init, matching
  how init-styles/etc. are all explicit, sequenced calls rather than
  namespace-load-time side effects (keeps this trivially disable-able
  in tests)."
  []
  (tel/add-handler! :athens/breadcrumbs breadcrumb-handler {:async nil})
  (tel/add-handler! :athens/http-telemetry http-telemetry-handler
                    {:async nil
                     :min-level :warn
                     :limit #{"20/10s" "200/1h"}}))
