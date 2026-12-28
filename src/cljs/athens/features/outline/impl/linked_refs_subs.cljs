(ns ^:no-doc athens.features.outline.impl.linked-refs-subs
  (:require
    [re-frame.core :as rf]))


(rf/reg-sub
  ::open?
  (fn [db [_ uid]]
    (get-in db [:linked-ref uid] false)))
