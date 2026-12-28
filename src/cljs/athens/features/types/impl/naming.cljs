(ns ^:no-doc athens.features.types.impl.naming
  "Which block the dialog that asks for the name of a new type is about. The dialog is
  mounted once, at the root of the app: the block menu that opens it unmounts as soon
  as an entry is clicked."
  (:require
    [re-frame.core :as rf]))


(rf/reg-event-db
  ::prompt
  (fn [db [_ block-uid]]
    (assoc db :user-types/naming {:block-uid block-uid})))


(rf/reg-event-db
  ::close
  (fn [db _]
    (dissoc db :user-types/naming)))


(rf/reg-sub
  ::prompted
  (fn [db _]
    (:user-types/naming db)))
