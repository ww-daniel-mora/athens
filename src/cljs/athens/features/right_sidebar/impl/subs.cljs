(ns athens.features.right-sidebar.impl.subs
  (:require
    [athens.common-db                         :as common-db]
    [athens.db                                :as db]
    [athens.features.right-sidebar.impl.model :as model]
    [athens.reactive                          :as reactive]
    [re-frame.core                            :as rf]
    [reagent.ratom                            :as ratom]))


(rf/reg-sub-raw
  ::state
  (fn [_ _]
    (ratom/make-reaction
      (fn []
        (let [user-page @(rf/subscribe [:presence/user-page])]
          (model/state (:block/properties (reactive/get-reactive-node-document [:node/title user-page]))
                       #(common-db/block-exists? @db/dsdb %)))))))


(rf/reg-sub :right-sidebar/open? :<- [::state] (fn [state _] (:open? state)))
(rf/reg-sub :right-sidebar/items :<- [::state] (fn [state _] (:items state)))
(rf/reg-sub :right-sidebar/width :<- [::state] (fn [state _] (:width state)))
