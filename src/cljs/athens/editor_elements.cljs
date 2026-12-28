(ns athens.editor-elements
  "The textareas that edit blocks and pages: their ids, and which are on the page.

  A textarea mounts some frames after the event that asks for it, and a click can
  replace one. Whoever needs an editor asks here for the one that is mounted now."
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
  "The :id of the editor of the block or page at `uid`. A block in an embed goes
  by the uid of `athens.lib.embeds.core/inside`."
  [uid]
  (str prefix uid))


(defn editor?
  "Is `element` the editor of a block or page?"
  [element]
  (str/starts-with? (.-id element) prefix))


;; The editor of a page's title is not one of these.
(def block-editor-class "block-input-textarea")


(defn block-editor?
  "Is `element` the editor of a block, or a composer, which works like one?"
  [element]
  (.. element -classList (contains block-editor-class)))


;; Set on an editor where Tab does something of its own.
(def own-tab-attribute :data-custom-tab)


(defn moves-with-tab?
  "Does Tab move the block that `element` edits in and out?"
  [element]
  (not (.hasAttribute element (name own-tab-attribute))))


;; Set on an editor that changes a saved text only when it is submitted.
(def cancellable-attribute :data-cancellable)


(defn cancellable?
  "Does leaving `element` give up what was changed in it? So for a comment that is
  edited. A new comment is not in the graph yet, and its composer keeps the text."
  [element]
  (.hasAttribute element (name cancellable-attribute)))


(defn draft
  "The text that the editor `element` holds, or nil when it is `cancellable?`."
  [element]
  (when-not (cancellable? element)
    (.-value element)))


(defn focused
  "The editor that has focus as `[uid draft]`, if any."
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
  "Notes that the textarea `element` with `id` is on the page. Returns a function
  that notes that it is gone."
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
  "The mounted editor of the block or page at `uid`, if any. Of a block that is
  open in two places, the one with focus, or else the one that mounted last."
  [uid]
  (one-of (get @mounted (editor-id uid))))


(defn embedded-editor
  "The mounted editor of the block `uid` in whichever embed shows it, if any."
  [uid]
  (some (fn [[id elements]]
          (let [shown (when (str/starts-with? id prefix) (subs id (count prefix)))]
            (when (and (embeds/embed-of shown) (= uid (embeds/own-uid shown)))
              (one-of elements))))
        @mounted))
