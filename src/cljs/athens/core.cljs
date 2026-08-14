(ns athens.core
  (:require
    ["@sentry/react" :as Sentry]
    [athens.behavior-harness :as behavior-harness]
    [athens.boot]
    [athens.coeffects]
    [athens.common.logging :as log]
    [athens.components]
    [athens.config :as config]
    [athens.db :refer [dsdb]]
    [athens.effects]
    [athens.events]
    [athens.interceptors]
    [athens.listeners :as listeners]
    [athens.router :as router]
    [athens.style :as style]
    [athens.subs]
    [athens.util :as util]
    [athens.views :as views]
    [datalog-console.integrations.datascript :as datalog-console]
    [goog.dom :refer [getElement]]
    [re-frame.core :as rf]
    [reagent.dom.client :as r-dom]))


(goog-define SENTRY_DSN "")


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


(defn init-sentry
  "Configuring SENTRY_DSN (a deployment choice, not a browser preference) is
  the only gate - the Sentry SDK itself no-ops when the dsn is empty, so
  there's no separate on/off check to make here."
  []
  (.init Sentry (clj->js {:dsn              SENTRY_DSN
                          :release          (str "athens@" (util/athens-version))
                          :integrations     [(Sentry/browserTracingIntegration)
                                             (Sentry/breadcrumbsIntegration (clj->js {:console false}))
                                             ;; NOTE This configuration is not working, we're not capturing these levels
                                             (Sentry/captureConsoleIntegration (clj->js {:levels ["warn" "error" "assert"]}))
                                             (Sentry/reportingObserverIntegration (clj->js {:types ["crash"]}))]
                          :environment      (if config/debug? "development" "production")
                          :tracesSampleRate 1.0})))


(defn set-global-alert!
  "Alerts user if there's an uncaught error.
  https://developer.mozilla.org/en-US/docs/Web/API/GlobalEventHandlers/onerror "
  []
  (set! js/window.onerror (fn [message, source, lineno, colno, error]
                            (js/alert (str "message=" message "\nsource=" source "\nlineno=" lineno "\ncolno=" colno "\nerror=" error)))))


(defn init-styles
  []
  (util/add-body-classes (util/app-classes {:os (util/get-os)})))


(defn init
  []
  (set-global-alert!)
  (init-sentry)
  (style/init)
  (init-styles)
  (listeners/init)
  (when config/debug?
    (datalog-console/enable! {:conn dsdb})
    (behavior-harness/init!))
  (rf/dispatch-sync [:boot true])
  (dev-setup)
  (mount-root true))
