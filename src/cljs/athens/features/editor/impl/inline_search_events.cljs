(ns ^:no-doc athens.features.editor.impl.inline-search-events
  "Inline Search Events"
  (:require
    [re-frame.core :as rf]))


(rf/reg-event-db
  ::set-state!
  (fn [db [_ uid state]]
    ;; A command-menu keystroke establishes one coherent snapshot. Type,
    ;; query, results, and highlighted index are consumed together by the
    ;; next key; publishing them as separate queued events allowed Enter to
    ;; select from a previous query under rapid typing.
    (assoc-in db [:inline-search uid] state)))


(rf/reg-event-db
  ::set-results!
  (fn [db [_ uid query results]]
    ;; Not when something else was typed, or the menu was closed, meanwhile.
    (cond-> db
      (and (= query (get-in db [:inline-search uid :query]))
           (#{:block :template} (get-in db [:inline-search uid :type])))
      (assoc-in [:inline-search uid :results] results))))


(rf/reg-event-db
  ::close!
  (fn [db [_ uid]]
    (assoc-in db [:inline-search uid :type] nil)))


(rf/reg-event-db
  ::set-index!
  (fn [db [_ uid index]]
    (assoc-in db [:inline-search uid :index] index)))
