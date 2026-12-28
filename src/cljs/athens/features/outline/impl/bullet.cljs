(ns ^:no-doc athens.features.outline.impl.bullet
  (:require
    [athens.features.outline.impl.dragging-events :as drag.events]
    [athens.lib.embeds.core                       :as embeds]
    [re-frame.core                                :as rf]))


;; Helpers

(defn bullet-drag-start
  "Begin drag event: https://developer.mozilla.org/en-US/docs/Web/API/HTML_Drag_and_Drop_API#Define_the_drags_data"
  [e uid]
  (let [effect-allowed (if (.. e -shiftKey) "link" "move")]
    (set! (.. e -dataTransfer -effectAllowed) effect-allowed))
  (.. e -dataTransfer (setData "text/plain" (embeds/own-uid uid)))
  (rf/dispatch [::drag.events/set-dragging! uid true]))


(defn bullet-drag-end
  "End drag event."
  [_e uid]
  (rf/dispatch [::drag.events/set-dragging! uid false]))
