(ns athens.events.telemetry
  "The one re-frame event athens.telemetry's handlers dispatch through -
  see docs/adr/0006. Mirrors events/auth.cljs's exact :http convention
  (relative URL, :with-credentials? true, :json-params); the :http fx
  itself already adds the X-Requested-With CSRF safe-header at its own
  single choke point (effects.cljs), so nothing extra is needed here for
  that. Failure is silent by design - telemetry failing must never
  itself become visible or throw back into the logging pipeline that
  produced it (see athens.telemetry's own anti-recursion note)."
  (:require
    [re-frame.core :as rf]))


(rf/reg-event-fx
  :telemetry/send!
  (fn [_ [_ entries]]
    {:http {:url        "/api/v1/telemetry"
            :method     :post
            :opts       {:with-credentials? true :json-params {:entries entries}}
            :on-success [:telemetry/send-succeeded!]
            :on-failure [:telemetry/send-failed!]}}))


(rf/reg-event-db :telemetry/send-succeeded! (fn [db _] db))
(rf/reg-event-db :telemetry/send-failed!    (fn [db _] db))
