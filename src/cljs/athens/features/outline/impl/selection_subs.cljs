(ns ^:no-doc athens.features.outline.impl.selection-subs
  (:require
    [re-frame.core :as rf]))


(defn items-value
  "Plain equivalent of the ::items sub - see athens.subs/feature-flags-value's
  docstring for why a non-subscribing twin exists."
  [db]
  (get-in db [:selection :items]))


(rf/reg-sub
  :selection/items
  (fn [db _]
    (items-value db)))


(defn selected?-value
  [db uid]
  (contains? (set (items-value db)) uid))


(rf/reg-sub
  ::selected?
  :<- [:selection/items]
  (fn [selected-items [_ uid]]
    (contains? (set selected-items)
               uid)))
