(ns athens.core
  (:require
    [athens.behavior-harness :as behavior-harness]
    [athens.boot]
    [athens.coeffects]
    [athens.components]
    [athens.config :as config]
    [athens.db :refer [dsdb]]
    [athens.effects]
    [athens.events]
    [athens.events.telemetry]
    [athens.features.graphs.core :as graphs]
    [athens.features.install.core :as install]
    ;; Required to be loaded: it registers its entries of the block menu.
    [athens.features.rewriting.core]
    [athens.features.themes.core :as themes]
    [athens.interceptors]
    [athens.lib.logging.core :as log]
    [athens.listeners :as listeners]
    [athens.router :as router]
    [athens.style :as style]
    [athens.subs]
    [athens.telemetry :as telemetry]
    [athens.util :as util]
    [athens.views :as views]
    [datalog-console.integrations.datascript :as datalog-console]
    [goog.dom :refer [getElement]]
    [re-frame.core :as rf]
    [reagent.dom.client :as r-dom]))


(defn dev-setup
  []
  (when config/debug?
    (log/info "dev mode")))


;; reagent.dom.client/create-root must only be called once per DOM node -
;; defonce so shadow-cljs hot-reload (which re-evaluates the whole ns,
;; re-triggering mount-root via :dev/after-load) reuses the same root
;; rather than creating a new one on every reload.
(defonce react-root (r-dom/create-root (getElement "app")))


(defn ^:dev/after-load mount-root
  [first-boot?]
  (rf/clear-subscription-cache!)
  (when-not first-boot?
    (router/init-routes!))
  (r-dom/render react-root [views/main]))


(defn set-global-error-handler!
  "Was a raw js/alert(...) dialog on every uncaught error - a debug-era
  leftover, disconnected from any real error reporting. Ships the error
  via athens.telemetry instead (see docs/adr/0006) and logs-and-continues
  silently; a full in-app crash-reporting UI is out of scope for v1.
  Returning false lets the browser's own default console error reporting
  continue - https://developer.mozilla.org/en-US/docs/Web/API/GlobalEventHandlers/onerror"
  []
  (set! js/window.onerror
        (fn [message source lineno colno error]
          (try
            (telemetry/report-uncaught! message {:source source :lineno lineno :colno colno}
                                        (some-> error .-stack))
            (catch :default _ nil))
          false)))


(defn init-styles
  []
  (util/add-body-classes (util/app-classes {:os (util/get-os)})))


(defn- start!
  []
  (when config/debug?
    (datalog-console/enable! {:conn dsdb})
    (behavior-harness/init!))
  (rf/dispatch-sync [:boot true])
  (dev-setup)
  (mount-root true))


(defn init
  []
  (set-global-error-handler!)
  (telemetry/init!)
  (style/init)
  (init-styles)
  (themes/start!)
  (listeners/init)
  (install/start!)
  (when-not (graphs/go-to-last!)
    (start!)))
