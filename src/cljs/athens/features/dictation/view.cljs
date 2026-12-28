(ns ^:no-doc athens.features.dictation.view
  "The dictation on screen. Only the page frame uses this."
  (:require
    ["/components/Dictation/DictationBar" :refer [DictationBar]]
    [athens.features.dictation.core :as dictation]))


(defn bar
  []
  (when-let [{:keys [stage started-at place longest problem]} (dictation/current)]
    [:> DictationBar {:stage     (name stage)
                      :startedAt started-at
                      :place     place
                      :longest   longest
                      :loudness  dictation/loudness
                      :problem   problem
                      :onDone    dictation/stop!
                      :onRetry   dictation/retry!
                      :onCancel  dictation/cancel!}]))
