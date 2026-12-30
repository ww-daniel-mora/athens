(ns athens.views.pages.settings
  "The page of Settings: which sections it has, and the sections about this device."
  (:require
    ["/components/Graphs/GraphTile" :refer [GraphTile]]
    ["/components/Icons/Icons" :refer [ActivityIcon BellIcon BooksIcon DeviceIcon IdCardIcon PaletteIcon PeopleIcon
                                       PersonIcon RobotIcon TagIcon ToggleIcon]]
    ["/components/SettingsShell/SettingsShell" :refer [SettingsShell]]
    ["/components/ThemePicker/ThemePicker" :refer [ThemePicker]]
    ["/components/utils/SimpleSwitch" :refer [SimpleSwitch]]
    ["@chakra-ui/react" :refer [Text Field Button]]
    [athens.db :refer [default-athens-persist]]
    [athens.features.graphs.core :as graphs]
    [athens.features.install.core :as install]
    [athens.features.notifications.core :as notifications]
    [athens.features.session.core :as session]
    [athens.features.themes.core :as themes]
    [athens.lib.saving.core :as saving]
    [athens.lib.settings-card.core :as settings-card]
    [athens.subs]
    [re-frame.core :as rf :refer [subscribe dispatch reg-event-fx]]
    [reagent.core :as r]))


;; re-frame

(rf/reg-sub
  :feature-flags/enabled?
  :<- [:feature-flags]
  (fn [a [_ flag]]
    (get a flag)))


(reg-event-fx
  :settings/update
  (fn [{:keys [db]} [_ k v]]
    {:db (assoc-in db [:athens/persist :settings k] v)}))


(reg-event-fx
  :settings/update-in
  (fn [{:keys [db]} [_ ks v]]
    {:db (assoc-in db (into [:athens/persist :settings] ks) v)}))


(reg-event-fx
  :settings/reset
  (fn [{:keys [db]} _]
    {:db (assoc db :athens/persist default-athens-persist)
     ::reset-theme nil
     :dispatch [:boot]}))


(rf/reg-fx
  ::reset-theme
  (fn [_]
    (themes/reset-choice!)))


(rf/reg-event-db
  :settings/toggle-open
  (fn [db _]
    (-> (saving/forget db)
        (update :settings/open? not)
        (assoc :settings/listed? true))))


;; Opens Settings at this section, or goes to it.
(rf/reg-event-db
  :settings/open
  (fn [db [_ section]]
    (assoc (saving/forget db)
           :settings/open? true
           :settings/section section
           :settings/listed? false)))


;; Only a narrow screen shows the list alone.
(rf/reg-event-db
  ::show-list
  (fn [db _]
    (assoc (saving/forget db) :settings/listed? true)))


(rf/reg-sub
  :settings/open?
  (fn [db _]
    (:settings/open? db)))


(rf/reg-sub ::section (fn [db _] (:settings/section db)))
(rf/reg-sub ::listed? (fn [db _] (:settings/listed? db)))


;; The sections about this device

(defn- look
  "Features that people share are switched on for the whole server: see
  `athens.features.server-settings.view/parts-card`."
  []
  (let [dark? @(subscribe [:theme/dark])]
    [settings-card/card {}
     [:> (.-Root Field)
      [:> SimpleSwitch {:isChecked dark?
                        :onChange  #(dispatch [:theme/toggle])}
       "Dark mode"]]
     [:> ThemePicker
      {:themes   (for [{:keys [id name own?]} (themes/themes)]
                   {:id id :name name :isOwn own? :style (themes/style id (boolean dark?))})
       :chosen   (themes/chosen)
       :onChoose themes/choose!
       :onAdd    themes/add!
       :onRemove themes/remove!
       :cssOf    themes/css}]]))


(defn- switches
  [title rows]
  [settings-card/card {:title title}
   (for [{:keys [id label on? blocked?]} rows]
     ^{:key id}
     [:> (.-Root Field)
      [:> SimpleSwitch {:isChecked on?
                        :disabled  blocked?
                        ;; Straight from the click, which the browser permission prompt needs.
                        :onChange  #(notifications/set-preference! id %)}
       label]])])


(defn- notification-switches
  []
  (let [{:keys [types channels]} (notifications/preferences)]
    [:<> {}
     (when-not (notifications/enabled?)
       [settings-card/card {}
        [:> Text "Notifications are off on this server. An admin can turn them on under Features."]])
     [switches "Tell me about" types]
     [switches "How" channels]
     [settings-card/card {:help "What you turn off still lands in your notifications. It does not pop up, and the bell does not count it."}]]))


(defn- install
  []
  [settings-card/card {:title "Install Athens"
                       :help  "Athens gets an icon and a window of its own. Your notes stay on the server, so it needs a connection."}
   [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start" :onClick install/install!}
    "Install"]])


(defn- start-over
  []
  [settings-card/card {:title "Start over"
                       :help  "The theme, dark mode, the notifications, the map, your color and whether comments show go back to how they were at first. Your notes, your account and your own themes stay."}
   [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start" :onClick #(dispatch [:settings/reset])}
    "Reset this device"]])


(defn- this-device
  []
  [:<> {}
   (when (install/offered?) [install])
   [start-over]])


;; The page

(defn- groups
  "The groups with their sections. `:content` of a section is a component, or a list of
  them. `:settings` are the names that the search looks through."
  [cards]
  (let [graph      (graphs/here)
        install?   (install/offered?)
        labels     (fn [k] (map :label (k (notifications/preferences))))]
    (cond->
      [{:id "you" :title "You" :affects "About you, in every graph."
        :sections [{:id :profile :title "Profile" :savesItself true :icon PersonIcon :content (:profile cards)
                    :settings ["Your name" "Your color" "Email" "Role" "Single sign-on" "Log out"]}
                   {:id :agents :title "AI agents" :savesItself true :icon RobotIcon :content [(:agents cards) (:tokens cards)]
                    :settings ["What your agents may do" "Tokens" "API access"]}]}
       {:id "device" :title "This device" :affects "Only for this device. Your other devices keep their own."
        :sections [{:id :look :title "Look" :savesItself true :icon PaletteIcon :content look
                    :settings (into ["Dark mode" "Theme"] (map :name) (themes/themes))}
                   {:id :notifications :title "Notifications" :savesItself true :icon BellIcon :content notification-switches
                    :settings (concat (labels :types) (labels :channels))}
                   {:id :device :title (if install? "Install and reset" "Reset") :icon DeviceIcon :content this-device
                    :settings (cond->> ["Start over" "Reset this device"]
                                install? (cons "Install Athens"))}]}]

      graph
      (conj {:id "graph" :title (:name graph) :graph graph :affects (str "For everyone in " (:name graph) ".")
             :sections [{:id :graph :title "Name and color" :savesItself (= :owner (:role graph)) :icon TagIcon :content (:graph cards)
                         :settings ["Name of the graph" "Color of the graph" "Delete this graph"]}
                        {:id :people :title "People" :savesItself (= :owner (:role graph)) :icon PeopleIcon :content (:people cards)
                         :settings ["Add a person" "Owners" "Invite someone" "Leave this graph"]}]})

      (session/admin?)
      (conj {:id "server" :title "Server" :affects "For everyone on this server. Only admins see this."
             :sections [{:id :accounts :title "Accounts" :icon IdCardIcon :content (:members cards)
                         :settings ["Members" "Invitations" "Admins"]}
                        {:id :graphs :title "Graphs" :icon BooksIcon :content (:graphs cards)
                         :settings ["Graphs on this server" "Owners of graphs"]}
                        {:id :features :title "Features" :savesItself true :icon ToggleIcon :content (:parts cards)
                         :settings ["Experimental features" "Queries" "Reactions" "Notifications" "Properties" "Cover photo" "Comments"]}
                        {:id :status :title "Status" :icon ActivityIcon :content (:status cards)
                         :settings ["Version" "Storage of files" "Upload limit" "Health" "Language model" "Dictation" "Search by meaning"]}]}))))


(defn page
  "Draws Settings, a list of sections beside the one that shows. `cards` holds what features
  draw, which the page frame gives: `:profile`, `:tokens`, `:agents`, `:graph`, `:people`,
  `:members`, `:graphs`, `:parts` and `:status`. The last four are there for an admin only,
  and `:graph` and `:people` while a graph is open."
  [cards]
  (let [groups  (groups cards)
        all     (mapcat :sections groups)
        ;; The section that showed last can be gone, such as after leaving the graph.
        shown   (or (some #(when (= @(subscribe [::section]) (:id %)) %) all) (first all))
        content (:content shown)]
    [:> SettingsShell
     {:open      (boolean @(subscribe [:settings/open?]))
      :groups    (clj->js (for [{:keys [graph] :as group} groups]
                            (-> (select-keys group [:id :title :affects])
                                (assoc :mark     (when graph
                                                   (r/as-element [:> GraphTile {:name (:name graph) :color (name (:color graph)) :size 20}]))
                                       :sections (map #(dissoc % :content) (:sections group))))))
      :section   (name (:id shown))
      :outcome   (some-> (saving/outcome) name)
      :isListed  (boolean @(subscribe [::listed?]))
      :onSection #(dispatch [:settings/open (keyword %)])
      :onList    #(dispatch [::show-list])
      :onClose   #(dispatch [:settings/toggle-open])}
     (if (vector? content)
       (into [:<>] (map vector) content)
       [content])]))
