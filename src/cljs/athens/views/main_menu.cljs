(ns athens.views.main-menu
  "The menu: the open graph, its lists and places, the other graphs, and what is about
  Athens. `menu-parts` says where it opens. The left menu that a theme can have is made of
  the same pieces."
  (:require
    ["/components/MainMenu/GraphRow" :refer [GraphRow]]
    ["/components/MainMenu/MainMenu" :refer [MainMenu]]
    ["/components/MainMenu/MenuFoot" :refer [MenuFoot]]
    ["react" :as react]
    [athens.features.graph.core :as graph]
    [athens.features.graphs.core :as graphs]
    [athens.features.help.core :as help]
    [athens.features.queries.core :as queries]
    [athens.self-hosted.presence.views :as presence]
    [athens.util :as util]
    [athens.views.left-sidebar.pinned-queries :as pinned-queries]
    [athens.views.left-sidebar.shortcuts :as shortcuts]
    [re-frame.core :as rf]
    [reagent.core :as r]))


(defn here
  "Returns the name and the color of the open graph as a JavaScript object, or nil before the
  server has said."
  []
  (some-> (graphs/here) (select-keys [:name :color]) clj->js))


(defn- copy-link!
  []
  (let [{:keys [address] graph-name :name} (graphs/here)]
    (util/copy-to-clipboard! (str (.. js/window -location -origin) address))
    (util/toast #js {:status "info" :title (str "Copied the link to " graph-name)})))


(defn- who
  []
  {:me            (presence/my-name)
   :others        (presence/others)
   :isOffline     (presence/offline?)
   :onPressPerson presence/go-to-user-block
   :onCopyLink    copy-link!})


(defn- foot-props
  []
  {:graphs        (clj->js (map #(select-keys % [:uid :name :color :people :address :here?]) (graphs/all)))
   :isThemeDark   (boolean @(rf/subscribe [:theme/dark]))
   :settingsKeys  (if (util/is-mac?) "⌘," "Ctrl+,")
   :onOpenGraph   graphs/open!
   :onNewGraph    #(graphs/show-form! true)
   :onSettings    #(rf/dispatch [:settings/toggle-open])
   :onToggleTheme #(rf/dispatch [:theme/toggle])
   :onHelp        help/toggle!})


(defn graph-row
  "The open graph with who is in it, for over the left menu."
  []
  (when-some [{graph-name :name :keys [color people]} (graphs/here)]
    [:> GraphRow (merge (who) {:name graph-name :color (name color) :people people})]))


(defn foot
  "The other graphs and what is about Athens, for the foot of the left menu."
  []
  ;; It stays open, so it asks again when someone comes or goes: they can be new in the graph.
  [:f> (fn [names]
         (react/useEffect (fn [] (rf/dispatch (graphs/load)) js/undefined) #js [names])
         [:> MenuFoot (foot-props)])
   (str (sort (distinct (map #(unchecked-get % "username") (presence/others)))))])


(defn menu
  "The whole menu. `:ways` are the places to show in it, `:shortcuts?` and `:tasks?` say
  whether it has those lists, and `:wide?` whether they fit beside each other."
  [_]
  ;; The other graphs can have changed since they were asked for.
  (rf/dispatch (graphs/load))
  (fn [{:keys [ways shortcuts? tasks? wide?]}]
    (let [lists (cond-> [:<>]
                  (and shortcuts? (seq (graph/shortcuts))) (conj [shortcuts/in-menu])
                  (and tasks? (seq (queries/pinned)))      (conj [pinned-queries/in-menu]))]
      [:> MainMenu (merge (foot-props)
                          (who)
                          {:ways   (clj->js ways)
                           :isWide (boolean wide?)
                           :lists  (when (next lists) (r/as-element lists))})])))
