(ns athens.types.user-types.creation
  "Creation mode for a freshly typed block (ADR-0008): after /Type, the
  cursor stays in the block's own text (its title). Tab moves through the
  type's creation properties one slot at a time using each property's
  kind editor; Enter finishes at any point; Escape leaves the remaining
  slots empty. athens.lib.stepper.core knows the current slot, by
  flow-id; this namespace only tracks which blocks are in
  creation mode."
  (:require
    [athens.lib.stepper.core :as stepper]
    [re-frame.core :as rf]))


(defn flow-id
  [uid]
  [:madlibs.flow/typed-create uid])


(rf/reg-event-db
  :typed.creation/start!
  (fn [db [_ uid]]
    (update db :typed.creation/creating (fnil conj #{}) uid)))


(defn- end
  [db uid]
  (-> db
      (update :typed.creation/creating disj uid)
      (stepper/closed (flow-id uid))))


(rf/reg-event-db
  :typed.creation/end!
  (fn [db [_ uid]]
    (end db uid)))


(rf/reg-event-fx
  :typed.creation/finish!
  ;; Ends creation and puts the cursor back in the title, so Enter from
  ;; there makes the next block as usual. One event, not two in a row: until
  ;; the title has focus, what is typed goes nowhere.
  (fn [{:keys [db]} [_ uid]]
    {:db            (assoc (end db uid) :editing/uid uid)
     :editing/focus [uid]}))


(rf/reg-sub
  :typed.creation/creating?
  (fn [db [_ uid]]
    (contains? (:typed.creation/creating db) uid)))
