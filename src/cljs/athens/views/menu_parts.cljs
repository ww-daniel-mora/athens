(ns athens.views.menu-parts
  "The parts of the menus, and what each looks like in the places that a theme can give
  it. A part comes in three shapes: `:row` for the left menu and the menu behind a button,
  `:line` for the lines at the top, and `:bar` for the bar at the bottom.

  The part `:graph` is the button of the menu, which names the open graph. The menu has all
  that is not in sight elsewhere. A left menu is that menu standing open, and has only the
  name of the graph over it.

  `handed` is what the page frame hands in: under `:notifications`, a function that takes the
  shape and returns that part."
  (:require
    ["/components/AppToolbar/PageTools" :refer [DictateButton PageTools]]
    ["/components/Icons/Icons" :refer [AllPagesIcon BookmarkIcon CalendarNowIcon CheckboxIcon GraphIcon SearchIcon]]
    ["/components/MainMenu/DoorMenu" :refer [DoorMenu]]
    ["/components/MenuParts/PartButton" :refer [PartButton]]
    ["/components/MenuParts/PartsMenu" :refer [PartsMenu]]
    ["/components/MenuParts/Tabs" :refer [Tabs]]
    ["@chakra-ui/react" :refer [Box Button ButtonGroup VStack]]
    [athens.features.dictation.core :as dictation]
    [athens.features.graph.core :as graph]
    [athens.features.pages.core :as pages]
    [athens.features.queries.core :as queries]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.features.themes.core :as themes]
    [athens.router :as router]
    [athens.screen :as screen]
    [athens.self-hosted.presence.views :as presence]
    [athens.util :as util]
    [athens.views.left-sidebar.pinned-queries :as pinned-queries]
    [athens.views.left-sidebar.shortcuts :as shortcuts]
    [athens.views.main-menu :as main-menu]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]
    [reagent.core :as r]))


(defn parts-in
  "Returns those of the parts `ids` that the theme has in `place`, in the same order. A
  view that calls this updates when the theme changes."
  [place ids]
  (filterv #(= place (get (themes/layout) %)) ids))


(defn left-menu?
  "Checks whether the theme has the menu standing open at the left."
  []
  (boolean (seq (parts-in :left (keys (themes/layout))))))


(def ^:private ways
  "The parts that go somewhere. `:word` is for where there is less room."
  {:find  {:label "Search" :word "Search" :icon SearchIcon
           :go    #(rf/dispatch [:athena/toggle])}
   :days  {:label "Daily Notes" :word "Today" :icon CalendarNowIcon :route :home
           :go    #(pages/open-days! (router/current-route-uid-value @rf-db/app-db))}
   :pages {:label "All Pages" :word "All Pages" :icon AllPagesIcon :route :pages
           :go    #(router/navigate :pages)}
   :map   {:label "Graph view" :word "Graph view" :icon GraphIcon :route :graph
           :go    #(router/navigate :graph)}})


(defn- way
  [id shape]
  (let [{:keys [label word icon route go]} (ways id)
        here? (and (some? route) (= route @(rf/subscribe [:current-route/name])))]
    (if (= :row shape)
      [:> Button (merge {:data-way       (name id)
                         :data-active    (when here? true)
                         :justifyContent "flex-start"
                         :onClick        (fn [_] (go))}
                        (if (= :find id)
                          {:variant "outline" :fontSize "var(--athens-menu-size)"}
                          {:variant "ghost" :layerStyle "menuRow" :textAlign "start"}))
       [:span {:style {:display "inline-flex" :marginInlineEnd "0.5rem"}} [:> icon]]
       label]
      [:> PartButton {:shape   (name shape)
                      :data-way (name id)
                      :word    (if (= :bar shape) word label)
                      :icon    icon
                      :isHere  here?
                      :onClick (fn [_] (go))}])))


(defn- shortcut-tabs
  []
  (let [here (or @(rf/subscribe [:current-route/page-title])
                 (some-> @(rf/subscribe [:current-route/uid]) graph/page-title))]
    [:> Tabs {:label  "Shortcuts"
              :pages  (clj->js (for [[_order title unread?] (graph/shortcuts)]
                                 {:title title :isUnread (boolean unread?)}))
              :here   here
              :onOpen (fn [title event] (router/navigate-page title event))}]))


(defn- behind-button
  [shape word icon & content]
  (into [:> PartsMenu {:shape (name shape) :word word :icon icon}] content))


(defn- places
  "The ways `ids` as the menu shows them."
  [ids]
  (let [route-name @(rf/subscribe [:current-route/name])]
    (for [id ids
          :let [{:keys [label icon route go]} (ways id)]]
      {:id id :name label :icon icon :isHere (and (some? route) (= route route-name)) :onGo (fn [] (go))})))


(defn menu
  "The menu with the parts `shown`, a set, for where it is not in sight before it opens."
  [shown wide?]
  [main-menu/menu {:ways       (places (filter shown [:find :days :map :pages]))
                   :shortcuts? (shown :shortcuts)
                   :tasks?     (shown :tasks)
                   :wide?      wide?}])


(defn- door
  [shape]
  (let [shown  (set (parts-in :menu (keys (themes/layout))))
        ;; Two lists stand beside each other.
        wide?  (boolean (or (and (shown :shortcuts) (seq (graph/shortcuts))
                                 (shown :tasks) (seq (queries/pinned)))
                            (= :bar shape)))]
    [:> DoorMenu {:shape (name shape) :graph (main-menu/here) :isWide wide?}
     [menu shown wide?]]))


(defn part
  "Returns the part `id` of the menus in a `shape`, as Hiccup. The part is nothing when this
  Athens does not have it, such as notifications that are off."
  [handed id shape]
  (case id
    :notifications ((:notifications handed) shape)
    :graph         (if (left-menu?)
                     [main-menu/graph-switcher]
                     [door shape])
    :shortcuts     (case shape
                     :row  [:f> shortcuts/global-shortcuts]
                     :line [shortcut-tabs]
                     :bar  [behind-button :bar "Shortcuts" BookmarkIcon [:f> shortcuts/global-shortcuts]])
    :tasks         (cond
                     (= :row shape)         [pinned-queries/pinned-queries]
                     (seq (queries/pinned)) [behind-button shape "Tasks" CheckboxIcon [pinned-queries/pinned-queries]])
    :tools         [:> PageTools {:shape        (name shape)
                                  :people       (when-not (screen/narrow?) (r/as-element [presence/people-on-page]))
                                  :isKeptShown  (right-sidebar/open?)
                                  :onToggleKept right-sidebar/toggle!}]
    :dictate       (when-let [stage (dictation/button)]
                     [:> DictateButton {:shape   (name shape)
                                        :stage   (name stage)
                                        :keys    (if (util/is-mac?) "⌥M" "Alt+M")
                                        :onClick dictation/press!}])
    [way id shape]))


(defn- draw
  "The parts `ids` as Hiccup elements, or nil when there are none."
  [handed ids shape]
  (seq (for [id ids]
         ^{:key id} [part handed id shape])))


(def ^:private around [:find :days :pages :map :notifications])


(defn rows
  "The parts `shown`, a set, as a column with the ways around the graph first."
  [handed shown]
  [:<> {}
   (when-let [ids (seq (filter shown around))]
     [:> VStack {:gap       0.5
                 :role      "navigation"
                 :alignSelf "stretch"
                 :as        ButtonGroup
                 :size      "sm"
                 :align     "stretch"
                 :px        "var(--menu-gutter)"}
      (draw handed ids :row)])
   (when (shown :tasks) [part handed :tasks :row])
   (when (shown :shortcuts) [part handed :shortcuts :row])])


(defn bar?
  "Checks whether the theme has parts in the bar at the bottom of a wide screen."
  []
  (boolean (some #{:bottom} (vals (themes/layout)))))


(defn first-line
  "What the theme has at the start of the line at the top, or nil for nothing."
  [handed]
  (when-let [parts (draw handed (parts-in :top [:days :pages :map :notifications :shortcuts :tasks :find]) :line)]
    [:<> {} parts]))


(defn second-line
  "What the theme has in the line under the top one, or nil for nothing."
  [handed]
  (when-let [start (seq (parts-in :second [:graph :days :pages :map :notifications :shortcuts :tasks :find :tools :dictate]))]
    (let [end? #{:tasks :find :tools :dictate}]
      [:<> {}
       (draw handed (remove end? start) :line)
       [:> Box {:flex (if (some #{:shortcuts} start) "0 0 0" "1 1 0")}]
       [:> ButtonGroup {:size "sm" :gap 1 :alignItems "center" :variant "ghost"}
        (draw handed (filter end? start) :line)]])))


(defn bar-parts
  "What the theme has in the bar at the bottom, as `{:middle :end}` of Hiccup or nil. The
  button of the menu is last in the middle, as on a phone."
  [handed]
  (let [draw-in #(some->> (draw handed (parts-in :bottom %) :bar) (into [:<>]))]
    {:middle (draw-in [:days :pages :map :find :dictate :notifications :shortcuts :tasks :graph])
     :end    (draw-in [:tools])}))
