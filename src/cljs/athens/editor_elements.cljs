(ns athens.editor-elements
  "The textareas that edit blocks and pages: their ids, and which are on the page.

  A textarea mounts some frames after the event that asks for it, and a click can
  replace one. Whoever needs an editor asks here for the one that is mounted now."
  (:require
    [athens.common-db :as common-db]
    [clojure.string :as str]
    [reagent.core :as r]))


;; A ratom, so that a view can follow an editor mounting and unmounting
;; (through reagent.core/track on the fns below).
(defonce ^:private mounted (r/atom {}))


(def ^:private prefix "editable-uid-")


(defn editor-id
  "The :id of the editor of the block or page at `uid`. A block in an embed goes
  by the uid of `athens.common-db/in-embed`."
  [uid]
  (str prefix uid))


(defn editor?
  "Is `element` the editor of a block or page?"
  [element]
  (str/starts-with? (.-id element) prefix))


(defn focused
  "The editor that has focus as `[uid text]`, if any."
  []
  (let [element (.-activeElement js/document)]
    (when (some-> element editor?)
      [(subs (.-id element) (count prefix)) (.-value element)])))


(defn register!
  "Notes that the textarea with `id` is now `element`, or gone when nil."
  [id element]
  (if element
    (swap! mounted assoc id element)
    (swap! mounted dissoc id)))


(defn editor
  "The mounted editor of the block or page at `uid`, if any."
  [uid]
  (get @mounted (editor-id uid)))


(defn embedded-editor
  "The mounted editor of the block `uid` in whichever embed shows it, if any."
  [uid]
  (let [in-an-embed (editor-id (common-db/in-embed uid ""))]
    (some (fn [[id element]] (when (str/starts-with? id in-an-embed) element)) @mounted)))
