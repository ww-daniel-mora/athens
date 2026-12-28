(ns ^:no-doc athens.features.right-sidebar.impl.subs
  (:require
    [athens.features.graph.core               :as graph]
    [athens.features.people.core              :as people]
    [athens.features.right-sidebar.impl.model :as model]
    [re-frame.core                            :as rf]
    [reagent.ratom                            :as ratom]))


(rf/reg-sub-raw
  ::state
  (fn [_ _]
    (ratom/make-reaction
      (fn []
        (let [user-page (people/page (people/me))]
          (model/state (:block/properties (graph/page user-page))
                       ;; A read of its own for each item: deleting what an item
                       ;; shows does not change the user's page.
                       (fn [[attribute value]]
                         (some? (if (= :block/uid attribute)
                                  (graph/heading value)
                                  (graph/page-uid value))))))))))


(rf/reg-sub ::open? :<- [::state] (fn [state _] (:open? state)))
(rf/reg-sub ::items :<- [::state] (fn [state _] (:items state)))
(rf/reg-sub ::saved :<- [::state] (fn [state _] (:saved state)))
(rf/reg-sub ::width :<- [::state] (fn [state _] (:width state)))
