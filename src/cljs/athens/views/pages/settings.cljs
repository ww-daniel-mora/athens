(ns athens.views.pages.settings
  "The page of Settings: which cards are on it, and the cards about this device."
  (:require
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
    (update db :settings/open? not)))


(rf/reg-sub
  :settings/open?
  (fn [db _]
    (:settings/open? db)))


;; Components

(defn browser-preferences-comp
  "What this browser prefers. Features that people share are switched on for the
  whole instance: see `athens.features.server-settings.view/parts-card`."
  []
  (let [dark? (subscribe [:theme/dark])]
    (fn []
      [settings-card/card {:title "Browser preferences"
                           :glance "This device only"}
       [:> (.-Root Field)
        [:> SimpleSwitch {:isChecked @dark?
                          :onChange #(dispatch [:theme/toggle])}
         "Dark mode"]]
       [:> ThemePicker
        {:themes   (for [{:keys [id name own?]} (themes/themes)]
                     {:id id :name name :isOwn own? :style (themes/style id (boolean @dark?))})
         :chosen   (themes/chosen)
         :onChoose themes/choose!
         :onAdd    themes/add!
         :onRemove themes/remove!
         :cssOf    themes/css}]])))


(defn- install-comp
  []
  (when (install/offered?)
    [settings-card/card {:title "Install Athens"
                         :glance "This device only"
                         :help "Athens gets an icon and a window of its own. Your notes stay on the server, so it needs a connection."}
     [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start" :onClick install/install!}
      "Install"]]))


(defn- graphs-comp
  []
  [settings-card/card {:title "Graphs"
                       :help  "A graph is a set of notes of its own, with its own people. A new one is yours alone."}
   [:> Button {:size "sm" :variant "outline" :alignSelf "flex-start"
               :onClick (fn []
                          (dispatch [:settings/toggle-open])
                          (graphs/show-form! :new))}
    "New graph"]])


(defn notifications-comp
  "How loudly this device tells you. Personal, like Dark mode above,
  unlike the notifications themselves."
  []
  (let [{:keys [types channels]} (notifications/preferences)
        switch-row (fn [{:keys [id label on? blocked?]}]
                     ^{:key id}
                     [:> (.-Root Field)
                      [:> SimpleSwitch {:isChecked on?
                                        :disabled  blocked?
                                        ;; Straight from the click, which the
                                        ;; browser permission prompt needs.
                                        :onChange  #(notifications/set-preference! id %)}
                       label]])]
    [settings-card/card {:title "Notifications"
                         :glance "This device only"
                         :help "Muting a type never stops it from landing in your notification center — only whether it also shows a toast, a browser notification, or counts toward the bell's badge."}
     [:> Text {:fontSize "sm" :fontWeight "medium" :color "foreground.secondary"} "Notify me about"]
     (map switch-row types)
     [:> Text {:fontSize "sm" :fontWeight "medium" :color "foreground.secondary" :mt 2} "How"]
     (map switch-row channels)]))


(defn reset-settings-comp
  [reset-fn]
  [settings-card/card {:title "Reset browser preferences"
                       :help "Restores the theme and other local display preferences on this browser to their defaults. Your account, graph content, tokens, and membership are untouched — this never deletes or affects anything on the server."}
   [:> Button {:onClick reset-fn}
    "Reset to defaults"]])


(defn page
  "Draws Settings. `cards` holds the cards that features draw, which the page frame
  gives: `:profile`, `:tokens`, `:members`, `:graphs`, `:parts` and `:status`. The last four are on
  the page for an admin only."
  [{:keys [profile tokens members graphs parts status]}]
  (let [admin? (session/admin?)
        open?  @(subscribe [:settings/open?])]
    [:> SettingsShell
     {:open           (boolean open?)
      :onOpenChange   (fn [open] (when-not open (dispatch [:settings/toggle-open])))
      :isAdmin        (boolean admin?)
      :userPanel      (r/as-element
                        [:<>
                         [profile]
                         [tokens]
                         [graphs-comp]
                         [browser-preferences-comp]
                         [install-comp]
                         [notifications-comp]
                         [reset-settings-comp #(dispatch [:settings/reset])]])
      :adminPanel     (when admin?
                        (r/as-element
                          [:<>
                           [members]
                           [graphs]
                           [parts]
                           [status]]))}]))
