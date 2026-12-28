(ns athens.views.loading
  "What a view shows in the place of blocks that are not here yet."
  (:require
    ["/components/Loading/LoadingLines" :refer [LoadingLines]]
    [athens.features.graph.core         :as graph]
    [athens.features.sync.core          :as sync]
    [re-frame.core                      :as rf]))


(rf/reg-sub
  ::offline?
  (fn [db _]
    (= :reconnecting (sync/state db))))


(defn lines
  "Grey lines while an answer of `graph` is not complete, and nothing when it is. The
  arguments are those of `graph/loading?`, or none."
  [& question]
  (when (and question (apply graph/loading? question))
    [:> LoadingLines {:isOffline @(rf/subscribe [::offline?])}]))
