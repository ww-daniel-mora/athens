(ns athens.lib.editor-elements.core
  "The `textarea` elements that edit blocks and pages: their ids, and which are on
  the page.

  A `textarea` comes some frames after the event that asks for it, and a click can
  replace one. Code that needs an editor asks here for the one that is mounted now."
  (:require
    [athens.lib.embeds.core :as embeds]
    [clojure.string :as str]
    [reagent.core :as r]))


;; The editors by id, the one that mounted last at the end. A block that is open in
;; two places has two.
;; A ratom, so that a view can follow an editor mounting and unmounting
;; (through reagent.core/track on the fns below).
(defonce ^:private mounted (r/atom {}))


(def ^:private prefix "editable-uid-")


(defn editor-id
  "Returns the `:id` of the editor of the block or page at `uid`. For a block in an
  embed, give the uid that `athens.lib.embeds.core/inside` returns."
  [uid]
  (str prefix uid))


(defn editor?
  "Checks whether `element` is the editor of a block or page."
  [element]
  (str/starts-with? (.-id element) prefix))


(def block-editor-class
  "The class of the editor of a block, and of a composer, which works like one.
  The editor of the title of a page does not have it."
  "block-input-textarea")


(defn block-editor?
  "Checks whether `element` has `block-editor-class`."
  [element]
  (.. element -classList (contains block-editor-class)))


(def own-tab-attribute
  "The attribute of an editor where Tab does something of its own."
  :data-custom-tab)


(defn moves-with-tab?
  "Checks whether Tab moves the block of the editor `element` in and out, which it
  does unless the editor has `own-tab-attribute`."
  [element]
  (not (.hasAttribute element (name own-tab-attribute))))


(def cancellable-attribute
  "The attribute of an editor that changes a saved text only when the person
  submits it."
  :data-cancellable)


(defn cancellable?
  "Checks whether leaving the editor `element` drops what the person changed in it,
  which is so when it has `cancellable-attribute`. An editor of a saved comment
  has it. The composer of a new comment does not, and keeps the text."
  [element]
  (.hasAttribute element (name cancellable-attribute)))


(defn draft
  "Returns the text in the editor `element`, or nil when it is `cancellable?`."
  [element]
  (when-not (cancellable? element)
    (.-value element)))


(defn focused
  "Returns `[uid draft]` of the editor that has focus, or nil when no editor has
  it. The draft is what `draft` returns."
  []
  (let [element (.-activeElement js/document)]
    (when (some-> element editor?)
      [(subs (.-id element) (count prefix)) (draft element)])))


(defn replace!
  "Puts `text` in place of what the editor `element` has from `start` to `end`. The caret
  stays with the words that it is at. Focus stays where it is."
  [element start end text]
  (let [moved       (fn [at]
                      (cond
                        (< at start) at
                        (<= end at)  (+ at (- (count text) (- end start)))
                        :else        (+ start (count text))))
        caret-start (moved (.-selectionStart element))
        caret-end   (moved (.-selectionEnd element))]
    (if (identical? element (.-activeElement js/document))
      ;; This way the browser's own undo knows about it.
      (do (.setSelectionRange element start end)
          (.execCommand js/document "insertText" false text))
      (do (.setRangeText element text start end)
          (.dispatchEvent element (js/InputEvent. "input" #js {:bubbles true :inputType "insertText"}))))
    (.setSelectionRange element caret-start caret-end)))


(defn register!
  "Notes that the `textarea` `element` with `id` is on the page. Returns a function
  that notes that it is gone, and leaves the other elements of that id."
  [id element]
  (swap! mounted update id (fnil conj []) element)
  (fn []
    (swap! mounted (fn [editors]
                     (let [others (filterv #(not (identical? element %)) (get editors id))]
                       (if (seq others)
                         (assoc editors id others)
                         (dissoc editors id)))))))


(defn- one-of
  "The editor to act on: the one with focus, or else the one that mounted last."
  [elements]
  (or (some #(when (identical? % (.-activeElement js/document)) %) elements)
      (peek elements)))


(defn editor
  "Returns the mounted editor of the block or page at `uid`, or nil. For a block
  that is open in two places, returns the one with focus, or else the one that
  mounted last. A view that reads this through `reagent.core/track` follows
  editors that come and go."
  [uid]
  (one-of (get @mounted (editor-id uid))))


(defn embedded-editor
  "Returns the mounted editor of the block `uid` in an embed, whichever embed shows
  it, or nil. An editor of the block outside an embed does not count."
  [uid]
  (some (fn [[id elements]]
          (let [shown (when (str/starts-with? id prefix) (subs id (count prefix)))]
            (when (and (embeds/embed-of shown) (= uid (embeds/own-uid shown)))
              (one-of elements))))
        @mounted))
