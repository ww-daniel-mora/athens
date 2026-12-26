(ns ^:no-doc athens.features.page-history.impl.subs
  (:require
    [athens.features.page-history.impl.events :as events]
    [athens.features.page-history.impl.state :as state]
    [re-frame.core :as rf]))


(rf/reg-sub ::history (fn [db _] (::events/history db)))


(rf/reg-sub ::status :<- [::history] :-> :status)
(rf/reg-sub ::versions :<- [::history] :-> :versions)
(rf/reg-sub ::position :<- [::history] :-> #(if % (state/position %) 0))
(rf/reg-sub ::playing? :<- [::history] :-> (comp boolean :playing?))
(rf/reg-sub ::speed :<- [::history] :-> #(:speed % 1))
(rf/reg-sub ::typed :<- [::history] :-> #(some-> (:typed %) int))


;; Without :typed, so that a change is worked out once and not for every letter.
(rf/reg-sub ::pages :<- [::history] :-> #(some-> % (select-keys [:pages :shown :change :at])))
(rf/reg-sub ::scene :<- [::pages] :-> #(some-> % state/scene))


(rf/reg-sub
  ::title
  :<- [::history]
  ;; An address has the uid of a page or its name.
  :<- [:current-route/uid-compat]
  (fn [[{:keys [title uid]} here] _]
    (when (= uid here) title)))


(rf/reg-sub
  ::page
  :<- [::scene]
  :<- [::typed]
  (fn [[scene typed] _]
    (some-> scene (state/page typed))))


(rf/reg-sub
  ::changes
  :<- [::versions]
  :<- [:users/directory]
  (fn [[versions directory] _]
    (let [names (into {} (map (juxt :user/uid :user/display-name)) directory)]
      (mapv (fn [{:version/keys [time user]}] {:time time :author (names user)}) versions))))
