(ns athens.core
  (:require
    ["@sentry/integrations" :as integrations]
    ["@sentry/react" :as Sentry]
    ["@sentry/tracing" :as tracing]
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
    [athens.views.pages.auth :as auth-views]
    [datalog-console.integrations.datascript :as datalog-console]
    [goog.dom :refer [getElement]]
    [re-frame.core :as rf]
    [reagent.dom :as r-dom]))


(goog-define SENTRY_DSN "")


(defn dev-setup
  []
  (when config/debug?
    (log/info "dev mode")))


(defn ^:dev/after-load mount-root
  [first-boot?]
  (rf/clear-subscription-cache!)
  (if (auth-views/standalone-auth-path?)
    (r-dom/render [auth-views/standalone-page] (getElement "app"))
    (do
      (when-not first-boot?
        (router/init-routes!))
      (r-dom/render [views/main]
                    (getElement "app")))))


(defn sentry-on?
  "Checks localStorage to see if sentry is on. Sentry is disabled/enabled in settings along with Posthog."
  []
  (not= "off" (js/localStorage.getItem "sentry")))


(defn init-sentry
  "Two checks for sentry: once on init and once on beforeSend."
  []
  (when (sentry-on?)
    (.init Sentry (clj->js {:dsn              SENTRY_DSN
                            :release          (str "athens@" (util/athens-version))
                            :integrations     [(tracing/Integrations.BrowserTracing.)
                                               (Sentry/Integrations.Breadcrumbs. (clj->js {:console false}))
                                               ;; NOTE This configuration is not working, we're not capturing these levels
                                               (integrations/CaptureConsole. (clj->js {:levels ["warn" "error" "assert"]}))
                                               (integrations/ReportingObserver. (clj->js {:types ["crash"]}))]
                            :environment      (if config/debug? "development" "production")
                            :beforeSend       #(when (sentry-on?) %)
                            :tracesSampleRate 1.0}))))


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
    (datalog-console/enable! {:conn dsdb}))
  (when-not (auth-views/standalone-auth-path?)
    (rf/dispatch-sync [:boot true]))
  (dev-setup)
  (mount-root true))
