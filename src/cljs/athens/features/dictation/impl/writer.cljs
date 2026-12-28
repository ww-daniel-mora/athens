(ns ^:no-doc athens.features.dictation.impl.writer
  "Puts a spoken text into the block it was spoken for."
  (:require
    [athens.common-db       :as common-db]
    [athens.db              :as db]
    [athens.editor-elements :as editor-elements]
    [athens.lib.embeds.core :as embeds]
    [clojure.string         :as str]))


(defn- fit
  "Where `text` goes in `value`, and the text with the spaces it needs there:
  `[place text]`. The place is after `before`, or the end when `value` starts
  with something else."
  [value before text]
  (let [place (count (if (str/starts-with? value before) before value))
        left  (subs value 0 place)
        right (subs value place)]
    [place (str (when (re-find #"[^\s(\[{\"'“‘]$" left) " ")
                text
                (when (re-find #"^[^\s.,;:!?)\]}\"'”’]" right) " "))]))


(defn- after-insert
  "Where the caret or an end of the selection at `at` goes."
  [at place length]
  (if (< at place) at (+ at length)))


(defn- write-in-editor!
  [textarea before text]
  (let [[place text] (fit (.-value textarea) before text)
        start        (after-insert (.-selectionStart textarea) place (count text))
        end          (after-insert (.-selectionEnd textarea) place (count text))]
    (if (identical? textarea (.-activeElement js/document))
      ;; This way the browser's own undo knows about it.
      (do (.setSelectionRange textarea place place)
          (.execCommand js/document "insertText" false text))
      (do (.setRangeText textarea text place place)
          (.dispatchEvent textarea (js/InputEvent. "input" #js {:bubbles true :inputType "insertText"}))))
    (.setSelectionRange textarea start end)))


(defn write!
  "Puts `text` into the block `uid`, after the text `before`. Returns false when
  the block is gone."
  [{:keys [uid before]} text]
  (let [saved-uid (embeds/own-uid uid)
        editor    (or (editor-elements/editor uid) (editor-elements/editor saved-uid))
        saved     (common-db/get-block-string @db/dsdb saved-uid)]
    (cond
      editor (do (write-in-editor! editor before text) true)
      saved  (let [[place text] (fit saved before text)]
               (db/transact-state-for-uid saved-uid
                                          (str (subs saved 0 place) text (subs saved place))
                                          :dictation)
               true)
      :else  false)))
