(ns athens.lib.text.core
  "Finds and replaces pieces of a text as they are written, with no character
  taken for a pattern."
  (:require
    [clojure.string :as string]))


(defn replace-text
  "Returns the text with `to` in place of each `from`. Takes both literally."
  [text from to]
  ;; In a browser, `string/replace` gives $$ and $& in `to` another meaning.
  (string/replace text from #?(:clj to :cljs (constantly to))))


(defn split-on
  "Returns the pieces of the text, with each separator as a piece of its own.
  Upper and lower case differ.

  - A piece is empty where the text starts or ends with the separator, and
    between two separators.
  - Without the separator in it, the whole text is the one piece.

  The separator must not be empty."
  [text separator]
  (loop [last-idx       0
         word-start-idx (string/index-of text separator)
         ret            []]
    (if word-start-idx
      (let [word-end-idx' (+ word-start-idx (count separator))]
        (recur word-end-idx'
               (string/index-of text separator word-end-idx')
               (-> ret
                   (conj (subs text last-idx word-start-idx))
                   (conj (subs text word-start-idx word-end-idx')))))
      (conj ret (subs text last-idx)))))


;; https://stackoverflow.com/a/11672480
(def ^:private regex-esc-char-map
  (let [esc-chars "()*&^%$#![]{}+?.|\\"]
    (zipmap esc-chars
            (map #(str "\\" %) esc-chars))))


(defn escape-regex
  "Returns the text as part of a regular expression that finds it literally. The
  result is a string, to put into a larger pattern."
  [text]
  (string/escape text regex-esc-char-map))
