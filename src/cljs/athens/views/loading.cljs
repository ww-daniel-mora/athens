(ns athens.views.loading
  "What a view shows in the place of blocks that are not here yet."
  (:require
    ["/components/Loading/LoadingLines" :refer [LoadingLines]]
    [athens.features.graph.core         :as graph]
    [re-frame.core                      :as rf]))


(rf/reg-sub
  ::offline?
  (fn [db _]
    (= :reconnecting (:connection-status db))))


(defn lines
  "Grey lines while an answer of `graph` is not complete, and nothing when it is. The
  arguments are those of `graph/loading?`."
  [question & args]
  (when (apply graph/loading? question args)
    [:> LoadingLines {:isOffline @(rf/subscribe [::offline?])}]))
