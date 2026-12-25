(ns athens.autosize
  "A thin wrapper around the npm react-textarea-autosize package.

  Replaces metosin/komponentit's komponentit.autosize/textarea (the only
  piece of that library Athens used - grepped, never
  komponentit.autosize/input), which is unmaintained (0.3.14 is still
  Clojars' latest) and internally called react-dom/findDOMNode, removed
  entirely in React 19 - see DEPENDENCY_MODERNIZATION_PLAN.md Phase F.

  react-textarea-autosize is a well-established, actively maintained
  npm package (8.5.9, published 2025-03, explicit React 19 peer-dep
  support) - preferred over hand-rolling the auto-resize algorithm
  locally, which was tried first and works but is more surface area for
  Athens to maintain than depending on an upstream library that already
  solves this and is kept current.

  This wrapper exists only to keep both call sites (editor.cljs,
  node_page.cljs) unchanged: they pass kebab-case prop keys (Reagent's
  own convention for plain hiccup tags like :textarea), but the :>
  interop form needed for a plain npm React component expects
  React-native (camelCase) prop names directly - translated here so
  neither call site needed to change.

  Also maintains a registry of every currently-mounted textarea's DOM
  node, keyed by its :id prop - see registered-node/registered-node-with-
  prefix below. athens.effects's :editing/focus effect uses this instead
  of a raw document.querySelector to find the block to focus, avoiding a
  real React 19 regression: querySelector-based lookup only worked
  because it was wrapped in a blind 100ms setTimeout to wait for React to
  have rendered the target textarea, but under React 19/Reagent 2.0 that
  timing assumption no longer reliably holds - the previous editing
  block's textarea was observed staying stuck in the DOM (see
  DEPENDENCY_MODERNIZATION_PLAN.md Phase F). A registry populated by each
  textarea's own :ref callback is synchronous and correct regardless of
  render timing: if the target isn't registered yet, it genuinely hasn't
  mounted, which :editing/focus now handles by retrying on the next
  animation frame instead of guessing a delay."
  (:require
    ["react-textarea-autosize" :default TextareaAutosize]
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
  suffix changed across a re-render), matching the fallback the previous
  document.querySelector-based lookup also did."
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
