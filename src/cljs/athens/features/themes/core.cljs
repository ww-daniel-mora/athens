(ns athens.features.themes.core
  "How Athens looks: its colors, typefaces, corners, and textures.

  A theme is one CSS file that sets named properties, and nothing else. Some of them say
  where the parts of the menus are. It cannot hide a part of the app. Some themes come with Athens, and people add their
  own. The choice and the added themes stay in this browser.

  A theme is a map:

  - `:id`: a string that names the theme here.
  - `:name`: its name, for people.
  - `:own?`: whether it was added in this browser. The others come with Athens.

  Light and dark are not themes: each theme has both. The website shows how to build
  one."
  (:require
    ["/components/theme/themeColor" :refer [setThemeColor]]
    ["/components/theme/themeFile" :refer [readTheme showThemes themeLayout themeStyle]]
    [athens.features.themes.impl.store :as store]
    [reagent.core :as r]
    [shadow.resource :as resource]))


(def ^:private default-id "nameplate")


(def ^:private shipped
  (for [[id css] [[default-id (resource/inline "athens/features/themes/impl/nameplate.css")]
                  ["folio" (resource/inline "athens/features/themes/impl/folio.css")]
                  ["pebble" (resource/inline "athens/features/themes/impl/pebble.css")]
                  ["hi-fi" (resource/inline "athens/features/themes/impl/hi_fi.css")]
                  ["console" (resource/inline "athens/features/themes/impl/console.css")]
                  ["index" (resource/inline "athens/features/themes/impl/index.css")]]]
    {:id id :css css :file (readTheme css) :own? false}))


(defn- read-own
  "A kept theme with its file read, or nil when Athens cannot read it any more."
  [{:keys [name css]}]
  (try
    {:id (str "own/" name) :css css :file (readTheme css name) :own? true}
    (catch :default _ nil)))


;; `:own` in the order they were added, and `:chosen`, an id.
(defonce ^:private state (r/atom {:own [] :chosen default-id}))


(defn- every
  []
  (concat shipped (:own @state)))


(defn- find-theme
  [id]
  (first (filter #(= id (:id %)) (every))))


(defn- files
  "The default theme with the theme `id` on top, which may leave properties out."
  [id]
  (into-array (map :file (distinct [(first shipped) (or (find-theme id) (first shipped))]))))


(defn themes
  "Returns all themes: first those of Athens, the default one at the front, then the
  added ones, the newest last. A view that calls this updates when the answer changes."
  []
  (mapv (fn [{:keys [id file own?]}] {:id id :name (.-name file) :own? own?}) (every)))


(defn chosen
  "Returns the id of the theme that Athens shows. A view that calls this updates when
  the answer changes."
  []
  (:id (or (find-theme (:chosen @state)) (first shipped))))


(defn css
  "Returns the text of the file of the theme `id`, or nil when there is no such theme."
  [id]
  (:css (find-theme id)))


(defn style
  "Returns the properties of the theme `id` in one mode as a JavaScript object for the
  `style` of an element, which then shows that theme. What the theme leaves out is from
  the default theme, and so is everything when there is no such theme."
  [id dark?]
  (themeStyle (files id) dark?))


(defn layout
  "Returns where the chosen theme has each part of the menus on a wide screen, as a map
  from the part to its place.

  The parts are `:graph`, `:find`, `:days`, `:pages`, `:map`, `:notifications`,
  `:shortcuts`, `:tasks`, `:account`, `:tools`, and `:dictate`. The places are `:left`,
  `:top`, `:second` for the line under the top one, `:bottom`, and `:menu` for the menu
  behind a button. `:tools` and `:dictate` are never at the left or behind the button.

  `:references` is what links to the open page. It is `:below` the page or `:beside` it.

  When a part is at the left, no part is behind the button, because the left menu has
  those too. The graph alone is no left menu, and is at the top then. A view that calls
  this updates when the answer changes."
  []
  (into {}
        (map (fn [[part place]] [(keyword part) (keyword place)]))
        (js->clj (themeLayout (files (chosen))))))


(defn- show!
  []
  (showThemes (files (:chosen @state)))
  (setThemeColor))


(defn choose!
  "Shows the theme `id`, now and when Athens opens again in this browser. Changes
  nothing when there is no such theme."
  [id]
  (when (find-theme id)
    (swap! state assoc :chosen id)
    (store/keep-chosen! id)
    (show!)))


(defn reset-choice!
  "Goes back to the default theme. The added themes stay."
  []
  (choose! default-id))


(defn- kept-own
  "The added themes as the browser has them now. Another tab may have changed them."
  []
  (into [] (keep read-own) (store/own-themes)))


(defn- keep-own!
  [own]
  (store/keep-own-themes! (mapv (fn [{:keys [file css]}] {:name (.-name file) :css css}) own))
  (swap! state assoc :own own))


(defn add!
  "Adds the theme in the text `css`, and shows it. An added theme with the same name is
  replaced, in its place. `file-name` gives the name when the file does not say one.

  Returns nil, or a sentence for the person when it is not a theme or the browser has no
  room for it. Nothing changes then."
  [css file-name]
  (try
    (let [name  (.-name (readTheme css file-name))
          added (read-own {:name name :css css})
          own   (kept-own)
          place (first (keep-indexed #(when (= (:id added) (:id %2)) %1) own))]
      (keep-own! (if place (assoc own place added) (conj own added)))
      (choose! (:id added))
      nil)
    (catch :default error
      (.-message error))))


(defn remove!
  "Removes the added theme `id` from this browser. When it was the chosen one, Athens
  shows the default theme. Changes nothing for a theme that comes with Athens, or when
  there is no such theme."
  [id]
  (when (:own? (find-theme id))
    (let [chosen? (= id (chosen))]
      (keep-own! (into [] (remove #(= id (:id %))) (kept-own)))
      (when chosen? (reset-choice!)))))


(defn start!
  "Shows the theme that was chosen in this browser, or else the default one. Athens
  calls it once, before it draws anything.

  With `?theme=default` in the address, Athens goes back to the default theme. That is
  the way out of a theme that nobody can read."
  []
  (reset! state {:own (kept-own) :chosen (or (store/chosen) default-id)})
  (if (= "default" (.get (js/URLSearchParams. (.. js/window -location -search)) "theme"))
    (reset-choice!)
    (show!)))
