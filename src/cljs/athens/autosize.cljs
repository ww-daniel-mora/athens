(ns athens.autosize
  "A thin wrapper around the npm react-textarea-autosize package.

  This wrapper exists only to keep both call sites (editor.cljs,
  node_page.cljs) unchanged: they pass kebab-case prop keys (Reagent's
  own convention for plain hiccup tags like :textarea), but the :>
  interop form needed for a plain npm React component expects
  React-native (camelCase) prop names directly - translated here so
  neither call site needed to change.

  It also keeps a registry of the textareas that are mounted, by :id, so that
  the :editing/focus effect can tell a textarea that is not there yet from one
  that is, and wait for it by the frame."
  (:require
    ["react-textarea-autosize$default" :as TextareaAutosize]
    [clojure.set :as set]
    [clojure.string :as str]
    [reagent.core :as r]))


;; A ratom, so that a view can follow a textarea mounting and unmounting
;; (through reagent.core/track on the fns below).
(defonce ^:private node-registry (r/atom {}))


(defn registered-node
  "The DOM node of the currently-mounted textarea with this exact :id, if any."
  [id]
  (get @node-registry id))


(defn registered-node-with-prefix
  "The DOM node of a currently-mounted textarea whose :id starts with this
  prefix, if any - used when the exact id isn't known (e.g. an embed's
  suffix changed across a re-render)."
  [prefix]
  (some (fn [[id node]] (when (str/starts-with? id prefix) node)) @node-registry))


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
