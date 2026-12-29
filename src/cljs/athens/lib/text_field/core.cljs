(ns athens.lib.text-field.core
  "A text field: a `textarea` that grows with its text, and what is typed and
  selected in one.

  `athens.lib.editor-elements.core` knows each `growing` field by its `:id` while
  it is on screen."
  (:require
    ["react-textarea-autosize$default" :as TextareaAutosize]
    [athens.lib.editor-elements.core :as editor-elements]
    [clojure.set :as set]
    [goog.dom.selection :refer [getEndPoints getText]]))


(defn growing
  "Draws a text field that grows with its text. It takes the props of a
  `textarea` in kebab-case, and `:element`, an atom that holds the `textarea`
  while it is on screen."
  [_props]
  (let [gone! (atom nil)]
    (fn [{:keys [id element] :as props}]
      [:> TextareaAutosize
       (-> (dissoc props :element)
           (set/rename-keys {:on-change      :onChange
                             :on-focus       :onFocus
                             :on-paste       :onPaste
                             :on-key-down    :onKeyDown
                             :on-blur        :onBlur
                             :on-click       :onClick
                             :on-mouse-enter :onMouseEnter
                             :on-mouse-down  :onMouseDown
                             :auto-focus     :autoFocus
                             :default-value  :defaultValue})
           (assoc :ref (fn [textarea]
                         (when-let [f @gone!] (f))
                         (reset! gone! (when textarea
                                         (editor-elements/register! id textarea)))
                         (when element (reset! element textarea)))))])))


(defn selected
  "Returns what is selected in the `textarea` `element`: its text (`:value`), the
  selection from `:start` to `:end`, and the text before it (`:head`), in it
  (`:selection`) and after it (`:tail`)."
  [element]
  (let [value       (.-value element)
        [start end] (js->clj (getEndPoints element))]
    {:value     value
     :start     start
     :end       end
     :head      (subs value 0 start)
     :selection (getText element)
     :tail      (subs value end)}))


(defn writes-with-alt-gr?
  "Checks whether a key event of the browser writes a character with AltGr. Windows
  says that Ctrl and Alt are down then. On a Polish keyboard, AltGr+Z writes ż and is
  not Ctrl+Z."
  [event]
  (boolean (and (.-ctrlKey event)
                (.-altKey event)
                (.getModifierState event "AltGraph"))))


(defn key-down
  "Returns what a `keydown` event in a `textarea` says: `:key`, `:key-code`,
  `:target`, whether `:shift`, `:meta`, `:ctrl` and `:alt` are down, and what
  `selected` returns for the `textarea`. When AltGr writes a character, `:ctrl` and
  `:alt` are false."
  [event]
  (let [target  (.-target event)
        letter? (writes-with-alt-gr? event)]
    (merge {:key      (.-key event)
            :key-code (.-keyCode event)
            :target   target
            :shift    (.-shiftKey event)
            :meta     (.-metaKey event)
            :ctrl     (and (.-ctrlKey event) (not letter?))
            :alt      (and (.-altKey event) (not letter?))}
           (selected target))))
