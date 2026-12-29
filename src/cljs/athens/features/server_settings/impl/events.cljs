(ns ^:no-doc athens.features.server-settings.impl.events
  "Switching a part on or off, and asking the server for its status."
  (:require
    [athens.features.session.core :as session]
    [athens.lib.problem.core      :as problem]
    [re-frame.core                :as rf]))


;; The card of the parts

(rf/reg-sub ::parts-error (fn [db _] (::parts-error db)))


(rf/reg-event-fx
  ::switch-part
  (fn [{:keys [db]} [_ part on?]]
    {:db  (dissoc db ::parts-error)
     :api {:method     :patch
           :path       "/admin/features"
           :body       {part on?}
           :on-success [::parts-switched]
           :on-failure [::switch-refused]}}))


(rf/reg-event-db
  ::parts-switched
  (fn [db [_ parts]]
    (session/parts-changed db parts)))


(rf/reg-event-db
  ::switch-refused
  (fn [db [_ response]]
    (assoc db ::parts-error (problem/detail response))))


;; The card of the status. It asks when it appears, not at each start: only an admin who
;; looks at it needs the answer.

(rf/reg-sub ::status (fn [db _] (::status db)))
(rf/reg-sub ::status-error (fn [db _] (::status-error db)))


(rf/reg-event-fx
  ::fetch-status
  (fn [{:keys [db]} _]
    {:db  (dissoc db ::status-error)
     :api {:path       "/admin/instance"
           :on-success [::status-fetched]
           :on-failure [::status-refused]}}))


(rf/reg-event-db
  ::status-fetched
  (fn [db [_ status]]
    (assoc db ::status status)))


(rf/reg-event-db
  ::status-refused
  (fn [db [_ response]]
    (assoc db ::status-error (problem/detail response))))
