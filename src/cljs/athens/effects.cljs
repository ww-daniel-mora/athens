(ns athens.effects
  (:require
    [athens.api]
    [athens.lib.editor-elements.core :as editor-elements]
    [athens.lib.embeds.core      :as embeds]
    [athens.lib.logging.core     :as log]
    [athens.util                 :as util]
    [day8.re-frame.async-flow-fx]
    [goog.dom.selection          :refer [setCursorPosition]]
    [re-frame.core               :as rf]))


;; Effects

(rf/reg-fx
  :timeout
  (let [timers (atom {})]
    (fn [{:keys [action id event wait]}]
      (case action
        :start (swap! timers assoc id (js/setTimeout #(rf/dispatch event) wait))
        :clear (do (js/clearTimeout (get @timers id))
                   (swap! timers dissoc id))))))


;; Focus the target block's textarea.
;; There can actually be multiple elements with the same #editable-uid-UID HTML id -
;; the same unique datascript block can be rendered multiple times: node-page, right
;; sidebar, linked/unlinked references. athens.lib.editor-elements.core/editor
;; says which one counts.

;; If an index is passed, set cursor to that index.

;; The textarea of a block made a moment ago may not be mounted yet. Then this looks
;; again on the next animation frame.

;; TODO: some issues
;; - auto-focus on textarea
;; - uid sometimes nil

(defn- editing-target-node
  [uid]
  (let [embed-id (embeds/embed-of uid)
        uid      (embeds/own-uid uid)
        exact    (editor-elements/editor (embeds/inside uid embed-id))]
    ;; An embed that renders again has a new id.
    (or exact
        (when embed-id (editor-elements/embedded-editor uid)))))


(defn- focus-editing-target!
  [uid index attempts-left]
  (if-let [el (editing-target-node uid)]
    (do
      (.focus el)
      (when index
        (setCursorPosition el index)))
    (when (pos? attempts-left)
      (js/requestAnimationFrame #(focus-editing-target! uid index (dec attempts-left))))))


(rf/reg-fx
  :editing/focus
  (fn [[uid index]]
    ;; NOTE: Using 99999999999 is a hack, if the previous block has less character than mentioned then the default
    ;;       caret position will be last position. Otherwise, we would have to calculate the no. of characters in the
    ;;       block we are moving to, this calculation would be done on client side and, I am not sure if the calculation
    ;;       would be correct because between calculation on client side and block data on server can change.]
    (let [editing-index (if (= :end index)
                          999999999
                          index)]
      (if (nil? uid)
        ;; Only the editor being left. This runs after the click that ended the
        ;; editing, which may have put focus in another field already.
        (when-let [active-el (.-activeElement js/document)]
          (when (editor-elements/editor? active-el)
            (.blur active-el)))
        ;; Waits up to 10 animation frames for the target to mount.
        (focus-editing-target! uid editing-index 10)))))


;; todo(abhinav)
;; think of this + up/down + editing/focus for common up down press
;; and cursor goes to apt position rather than last visited point in the block(current)
;; inspirations - intelli-j's up/down
(rf/reg-fx
  :alert/js!
  (fn [message]
    (js/alert message)))


;; `opts` as for `athens.util/toast`.
(rf/reg-fx
  :toast
  (fn [opts]
    (util/toast opts)))


(rf/reg-fx
  :confirm/js!
  (fn [[message true-cb false-cb]]
    (if (js/window.confirm message)
      (true-cb)
      (false-cb))))


(rf/reg-fx
  :invoke-callback
  (fn [callback]
    (log/debug "Invoking callback")
    (callback)))
