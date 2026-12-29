(ns ^:no-doc athens.features.themes.impl.store
  "What this browser keeps about themes.")


(def ^:private chosen-key "athens/theme")
(def ^:private own-key "athens/themes")


(defn- read-item
  "Nil also when the browser refuses its storage."
  [k]
  (try
    (.getItem js/localStorage k)
    (catch :default _ nil)))


(defn chosen
  []
  (read-item chosen-key))


(defn keep-chosen!
  [id]
  ;; Without storage the choice still holds until the page is left.
  (try
    (.setItem js/localStorage chosen-key id)
    (catch :default _ nil)))


(defn own-themes
  "Themes as `{:name :css}`, empty when there are none or the entry is damaged."
  []
  (try
    (let [kept (js->clj (js/JSON.parse (read-item own-key)) :keywordize-keys true)]
      (if (sequential? kept) kept []))
    (catch :default _ [])))


(defn keep-own-themes!
  "Throws an error with words for the person when the browser does not take them."
  [themes]
  (try
    (.setItem js/localStorage own-key (js/JSON.stringify (clj->js themes)))
    (catch :default _
      (throw (js/Error. "This browser has no room for the theme. Remove another one first.")))))
