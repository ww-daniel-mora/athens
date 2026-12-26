(ns athens.autosize
  "The npm react-textarea-autosize component, for props in kebab-case. Each one
  is known to `athens.editor-elements` by its :id while it is mounted."
  (:require
    ["react-textarea-autosize$default" :as TextareaAutosize]
    [athens.editor-elements :as editor-elements]
    [clojure.set :as set]))


(defn textarea
  [_props]
  (let [gone! (atom nil)]
    (fn [{:keys [id] :as props}]
      [:> TextareaAutosize
       (-> props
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
           (assoc :ref (fn [element]
                         (when-let [f @gone!] (f))
                         (reset! gone! (when element
                                         (editor-elements/register! id element))))))])))
