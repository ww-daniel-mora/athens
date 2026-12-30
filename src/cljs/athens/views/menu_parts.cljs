(ns athens.views.menu-parts
  "The parts of the menus, and what each looks like in the places that a theme can give
  it. A part comes in three shapes: `:row` for the left menu and the menu behind a button,
  `:line` for the lines at the top, and `:bar` for the bar at the bottom.

  `handed` is what the page frame hands in: under `:graph` and `:notifications`, functions
  that take the shape and return that part."
  (:require
    ["/components/AppToolbar/PageTools" :refer [DictateButton PageTools]]
    ["/components/Icons/Icons" :refer [AllPagesIcon BookmarkIcon CalendarNowIcon CheckboxIcon GraphIcon MenuIcon SearchIcon]]
    ["/components/MenuParts/PartButton" :refer [PartButton]]
    ["/components/MenuParts/PartsMenu" :refer [PartsMenu]]
    ["/components/MenuParts/Tabs" :refer [Tabs]]
    ["@chakra-ui/react" :refer [Box Button ButtonGroup HStack VStack]]
    [athens.features.ask.core :as ask]
    [athens.features.comments.core :as comments]
    [athens.features.dictation.core :as dictation]
    [athens.features.graph.core :as graph]
    [athens.features.pages.core :as pages]
    [athens.features.queries.core :as queries]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.features.themes.core :as themes]
    [athens.router :as router]
    [athens.self-hosted.presence.views :as presence]
    [athens.util :as util]
    [athens.views.left-sidebar.pinned-queries :as pinned-queries]
    [athens.views.left-sidebar.shortcuts :as shortcuts]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]
    [reagent.core :as r]))


(def ^:private ways
  "The parts that go somewhere. `:word` is for where there is less room."
  {:find  {:label "Find or Create a Page" :word "Find" :icon SearchIcon
           :go    #(rf/dispatch [:athena/toggle])}
   :days  {:label "Daily Notes" :word "Today" :icon CalendarNowIcon :route :home
           :go    #(pages/open-days! (router/current-route-uid-value @rf-db/app-db))}
   :pages {:label "All Pages" :word "All Pages" :icon AllPagesIcon :route :pages
           :go    #(router/navigate :pages)}
   :map   {:label "Map" :word "Map" :icon GraphIcon :route :graph
           :go    #(router/navigate :graph)}})


(defn- way
  [id shape]
  (let [{:keys [label word icon route go]} (ways id)
        here? (and (some? route) (= route @(rf/subscribe [:current-route/name])))]
    (if (= :row shape)
      (let [row [:> Button (merge {:data-active    (when here? true)
                                   :justifyContent "flex-start"
                                   :onClick        (fn [_] (go))}
                                  (if (= :find id)
                                    {:variant "outline" :fontSize "var(--athens-menu-size)" :flex "1 1 0" :minWidth 0}
                                    {:variant "ghost" :layerStyle "menuRow" :textAlign "start"}))
                 [:span {:style {:display "inline-flex" :marginInlineEnd "0.5rem"}} [:> icon]]
                 label]]
        (if (and (= :find id) (ask/enabled?))
          [:> HStack {:gap 1}
           row
           [:> Button {:variant  "outline"
                       :fontSize "var(--athens-menu-size)"
                       :onClick  #(rf/dispatch [:athena/toggle-ask])}
            "Ask"]]
          row))
      [:> PartButton {:shape   (name shape)
                      :word    (if (= :find id) word (if (= :bar shape) word label))
                      :name    (if (= :find id) label (if (= :bar shape) word label))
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


(defn part
  "Returns the part `id` of the menus in a `shape`, as Hiccup. The part is nothing when this
  Athens does not have it, such as notifications that are off."
  [handed id shape]
  (case id
    (:graph :notifications) ((handed id) shape)
    :shortcuts     (case shape
                     :row  [:f> shortcuts/global-shortcuts]
                     :line [shortcut-tabs]
                     :bar  [behind-button :bar "Shortcuts" BookmarkIcon [:f> shortcuts/global-shortcuts]])
    :tasks         (cond
                     (= :row shape)         [pinned-queries/pinned-queries]
                     (seq (queries/pinned)) [behind-button shape "Tasks" CheckboxIcon [pinned-queries/pinned-queries]])
    :account       (if (= :row shape)
                     [presence/account-menu]
                     [presence/account-menu {:compact true}])
    :tools         [:> PageTools
                    (merge {:shape                     (name shape)
                            :people                    (r/as-element [presence/people-on-page])
                            :isRightSidebarOpen        (right-sidebar/open?)
                            :onPressRightSidebarToggle right-sidebar/toggle!}
                           (when (comments/enabled?)
                             {:isShowComments  (comments/shown?)
                              :onClickComments comments/toggle!}))]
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


(defn parts-in
  "Returns those of the parts `ids` that the theme has in `place`, in the same order. A
  view that calls this updates when the theme changes."
  [place ids]
  (filterv #(= place (get (themes/layout) %)) ids))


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


(defn- menu
  "The button with what the theme has behind it; nothing when that is nothing."
  [handed shape]
  (when-let [ids (seq (parts-in :menu [:graph :find :days :pages :map :notifications :shortcuts :tasks :account]))]
    (let [shown (set ids)]
      [behind-button shape "Menu" MenuIcon
       ^{:key "around"}
       [:> VStack {:align "stretch" :gap 3}
        (when (shown :graph) [part handed :graph :row])
        [rows handed (disj shown :shortcuts :tasks)]
        (when (shown :account) [:> Box {:px "var(--menu-gutter)"} [part handed :account :row]])]
       (when (shown :shortcuts) ^{:key "shortcuts"} [part handed :shortcuts :row])
       (when (shown :tasks) ^{:key "tasks"} [part handed :tasks :row])])))


(defn bar?
  "Checks whether the theme has parts in the bar at the bottom of a wide screen."
  []
  (boolean (some #{:bottom} (vals (themes/layout)))))


(defn first-line
  "What the theme has at the start of the line at the top, or nil for nothing."
  [handed]
  (let [ids   (parts-in :top [:days :pages :map :notifications :shortcuts :tasks :find])
        menu? (and (not (bar?)) (seq (parts-in :menu (keys (themes/layout)))))]
    (when (or (seq ids) menu?)
      [:<> {} (draw handed ids :line) (when menu? [menu handed :line])])))


(defn last-of-first-line
  "What the theme has at the end of the line at the top, or nil for nothing."
  [handed]
  (when (seq (parts-in :top [:account]))
    [part handed :account :line]))


(defn second-line
  "What the theme has in the line under the top one, or nil for nothing."
  [handed]
  (when-let [start (seq (parts-in :second [:graph :days :pages :map :notifications :shortcuts :tasks :find :tools :dictate :account]))]
    (let [end? #{:tasks :find :tools :dictate :account}]
      [:<> {}
       (draw handed (remove end? start) :line)
       [:> Box {:flex (if (some #{:shortcuts} start) "0 0 0" "1 1 0")}]
       [:> ButtonGroup {:size "sm" :gap 1 :alignItems "center" :variant "ghost"}
        (draw handed (filter end? start) :line)]])))


(defn bar-parts
  "What the theme has in the bar at the bottom, as `{:start :middle :end}` of Hiccup or nil."
  [handed]
  (let [draw-in #(some->> (draw handed (parts-in :bottom %) :bar) (into [:<>]))]
    {:start  (draw-in [:graph])
     :middle [:<> {}
              (draw handed (parts-in :bottom [:days :pages :map :find :dictate :notifications :shortcuts :tasks]) :bar)
              [menu handed :bar]]
     :end    (draw-in [:tools :account])}))
