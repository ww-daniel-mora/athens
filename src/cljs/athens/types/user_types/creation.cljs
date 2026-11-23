(ns athens.types.user-types.creation
  "Creation mode for a freshly typed block (ADR-0008): after /Type, the
  cursor stays in the block's own text (its title). Tab moves through the
  type's creation properties one slot at a time using each property's
  kind editor; Enter finishes at any point; Escape leaves the remaining
  slots empty. The step index itself lives in athens.madlibs.stepper,
  keyed by flow-id; this namespace only tracks which blocks are in
  creation mode."
  (:require
    [re-frame.core :as rf]))


(defn flow-id
  [uid]
  [:madlibs.flow/typed-create uid])


(rf/reg-event-db
  :typed.creation/start!
  (fn [db [_ uid]]
    (update db :typed.creation/creating (fnil conj #{}) uid)))


(rf/reg-event-db
  :typed.creation/end!
  (fn [db [_ uid]]
    (-> db
        (update :typed.creation/creating disj uid)
        (update :madlibs/step dissoc (flow-id uid)))))


(rf/reg-event-fx
  :typed.creation/finish!
  ;; Ends creation and puts the cursor back in the title, so Enter from
  ;; there makes the next block as usual.
  (fn [_ [_ uid]]
    {:fx [[:dispatch [:typed.creation/end! uid]]
          [:dispatch [:editing/uid uid]]]}))


(rf/reg-sub
  :typed.creation/creating?
  (fn [db [_ uid]]
    (contains? (:typed.creation/creating db) uid)))
