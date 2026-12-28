(ns ^:no-doc athens.features.editor.impl.inline-search-subs
  (:require
    [re-frame.core :as rf]))


(defn type-value
  "Plain equivalent of the ::type sub - see athens.subs/feature-flags-value's
  docstring for why a non-subscribing twin exists."
  [db uid]
  (get-in db [:inline-search uid :type]))


(rf/reg-sub
  ::type
  (fn [db [_ uid]]
    (type-value db uid)))


(defn start-value
  "Where the query begins in the text, right after the trigger."
  [db uid]
  (get-in db [:inline-search uid :start]))


(defn index-value
  [db uid]
  (get-in db [:inline-search uid :index]))


(rf/reg-sub
  ::index
  (fn [db [_ uid]]
    (index-value db uid)))


(defn results-value
  [db uid]
  (get-in db [:inline-search uid :results]))


(rf/reg-sub
  ::results
  (fn [db [_ uid]]
    (results-value db uid)))


(defn query-value
  [db uid]
  (get-in db [:inline-search uid :query]))


(rf/reg-sub
  ::query
  (fn [db [_ uid]]
    (query-value db uid)))
