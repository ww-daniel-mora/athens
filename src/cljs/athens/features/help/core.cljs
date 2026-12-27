(ns athens.features.help.core
  "The help: a list of the Athens syntax and keyboard shortcuts, shown over the
  page."
  (:require
    [re-frame.core :as rf]))


;; The end-to-end tests dispatch this name, so it is not `::toggle`.
(rf/reg-event-db
  :help/toggle
  (fn [db _]
    (update db ::open? not)))


(rf/reg-sub
  ::open?
  (fn [db _]
    (boolean (::open? db))))


(defn open?
  "Checks whether the help is open. Returns false for an app state that has
  never heard of the help, an empty map included.
  A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::open?]))


(defn toggle!
  "Opens the help, or closes it when it is open. Leaves the rest of the app
  state alone."
  []
  (rf/dispatch [:help/toggle]))
