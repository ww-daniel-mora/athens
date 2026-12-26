(ns athens.autosize
  "The npm react-textarea-autosize component, for props in kebab-case.

  It also keeps a registry of the textareas that are mounted, by :id, so that
  the :editing/focus effect can tell a textarea that is not there yet from one
  that is, and wait for it by the frame."
  (:require
    ["react-textarea-autosize$default" :as TextareaAutosize]
    [athens.common-db :as common-db]
    [clojure.set :as set]
    [clojure.string :as str]
    [reagent.core :as r]))


;; A ratom, so that a view can follow a textarea mounting and unmounting
;; (through reagent.core/track on the fns below).
(defonce ^:private node-registry (r/atom {}))


(def ^:private editor-prefix "editable-uid-")


(defn editor-id
  "The :id of the editor of the block or page at `uid`. A block in an embed goes
  by the uid of `athens.common-db/in-embed`."
  [uid]
  (str editor-prefix uid))


(defn registered-node
  "The DOM node of the currently-mounted textarea with this exact :id, if any."
  [id]
  (get @node-registry id))


(defn editor?
  "Is `element` the editor of a block or page?"
  [element]
  (str/starts-with? (.-id element) editor-prefix))


(defn embedded-editor
  "The editor of the block `uid` in whichever embed shows it, if any."
  [uid]
  (let [in-an-embed (editor-id (common-db/in-embed uid ""))]
    (some (fn [[id node]] (when (str/starts-with? id in-an-embed) node)) @node-registry)))


(defn- register-ref!
  [id el]
  (if el
    (swap! node-registry assoc id el)
    (swap! node-registry dissoc id)))


(defn textarea
  [{:keys [id] :as props}]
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
       (assoc :ref (fn [el] (register-ref! id el))))])
