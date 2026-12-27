(ns athens.events.telemetry
  "Sends what `athens.telemetry` collected. That fails in silence: a failure to log
  that is logged would go round for ever."
  (:require
    [re-frame.core :as rf]))


(rf/reg-event-fx
  :telemetry/send!
  (fn [_ [_ entries]]
    {:api {:method     :post
           :path       "/telemetry"
           :body       {:entries entries}
           :on-success [:telemetry/send-succeeded!]
           :on-failure [:telemetry/send-failed!]}}))


(rf/reg-event-db :telemetry/send-succeeded! (fn [db _] db))
(rf/reg-event-db :telemetry/send-failed!    (fn [db _] db))
