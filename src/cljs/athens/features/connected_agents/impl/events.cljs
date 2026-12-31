(ns ^:no-doc athens.features.connected-agents.impl.events
  "Asking the server for the agents."
  (:require
    [athens.lib.problem.core :as problem]
    [athens.lib.wire.core    :as wire]
    [re-frame.core           :as rf]))


(rf/reg-sub ::agents (fn [db _] (::agents db)))
(rf/reg-sub ::error (fn [db _] (::error db)))


(rf/reg-event-fx
  ::fetch
  (fn [{:keys [db]} _]
    {:db  (dissoc db ::error)
     :api {:path       "/agents"
           :all?       true
           :read       (partial wire/internal "agent")
           :on-success [::fetched]
           :on-failure [::refused]}}))


(rf/reg-event-db
  ::fetched
  (fn [db [_ agents]]
    (assoc db ::agents agents)))


(rf/reg-event-db
  ::refused
  (fn [db [_ response]]
    (assoc db ::error (problem/detail response))))
