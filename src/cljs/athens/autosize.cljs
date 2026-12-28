(ns athens.autosize
  "The npm react-textarea-autosize component, for props in kebab-case. Each one
  is known to `athens.lib.editor-elements.core` by its :id while it is mounted.

  `:element`, an atom, holds the textarea while it is mounted, for whoever rendered
  it: a block that is open in two places has two with the same :id."
  (:require
    ["react-textarea-autosize$default" :as TextareaAutosize]
    [athens.lib.editor-elements.core :as editor-elements]
    [clojure.set :as set]))


(defn textarea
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
