(ns ^:no-doc athens.features.server-settings.impl.events
  "Switching a part on or off, asking the server for its status, and changing its setup."
  (:require
    [athens.features.session.core :as session]
    [athens.lib.problem.core      :as problem]
    [athens.lib.saving.core       :as saving]
    [re-frame.core                :as rf]))


;; The card of the parts

(rf/reg-sub ::parts-error (fn [db _] (::parts-error db)))


(rf/reg-event-fx
  ::switch-part
  (fn [{:keys [db]} [_ part on?]]
    (saving/save (dissoc db ::parts-error)
                 {:method     :patch
                  :path       "/admin/features"
                  :body       {part on?}
                  :on-success [::parts-switched]
                  :on-failure [::switch-refused]})))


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


;; The setup. A change is `{service {setting value}}`, and nil is the value of the
;; configuration.

(rf/reg-sub
  ::setup-error
  (fn [db [_ service]]
    (let [{:keys [detail] refused :service} (::setup-error db)]
      (when (= service refused) detail))))


(rf/reg-event-fx
  ::change-setup
  (fn [{:keys [db]} [_ service settings]]
    (saving/save (dissoc db ::setup-error)
                 {:method     :patch
                  :path       "/admin/instance/setup"
                  :body       {service settings}
                  :on-success [::setup-changed]
                  :on-failure [::setup-refused service]})))


(rf/reg-event-fx
  ::setup-changed
  (fn [{:keys [db]} [_ setup]]
    {:db         (assoc-in db [::status :setup] setup)
     ;; Whether the services answer now, and what this browser can offer now.
     :dispatch-n [[::fetch-status] [::fetch-session]]}))


(rf/reg-event-db
  ::setup-refused
  (fn [db [_ service response]]
    (assoc db ::setup-error {:service service :detail (problem/detail response)})))


(rf/reg-event-fx
  ::fetch-session
  (fn [_ _]
    {:api {:path       "/auth/session"
           :read       session/read-answer
           :on-success [::session-fetched]
           :on-failure [::status-refused]}}))


(rf/reg-event-db
  ::session-fetched
  (fn [db [_ answer]]
    (session/signed-in db answer)))
