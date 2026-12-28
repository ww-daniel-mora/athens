(ns ^:no-doc athens.features.outline.impl.dragging-subs
  (:require
    [re-frame.core :as rf]))


(defn drag-target-value
  [db uid]
  (get-in db [:dragging uid :drag-target]))


(rf/reg-sub
  ::drag-target
  (fn [db [_ uid]]
    (drag-target-value db uid)))


(rf/reg-sub
  ::dragging?
  (fn [db [_ uid]]
    (get-in db [:dragging uid :dragging?])))
