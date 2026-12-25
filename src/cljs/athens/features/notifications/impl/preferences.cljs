(ns athens.features.notifications.impl.preferences
  "How loudly a person is told about a notification. Preferences never decide
  whether it exists. They are kept in this browser only, under
  [:athens/persist :settings :notifications].

  Two independent axes: per type (\"notify me about\") and per channel (\"how\").
  All on by default except :os - a real permission prompt is a cost, so it is
  opt-in and asked for only when the person switches it on."
  (:require
    [athens.features.notifications.impl.registry :as registry]
    [athens.subs :as subs]
    [re-frame.core :as rf]))


(def ^:private channels
  [{:id :toast :label "Show a toast" :default true}
   {:id :os :label "Browser notifications when the tab is hidden" :default false}])


(defn- channel
  [id]
  (some #(when (= id (:id %)) %) channels))


(defn- path
  [id]
  (if (channel id)
    [:notifications id]
    [:notifications :types (registry/pref-key id)]))


(defn type-on?
  [app-db type-key]
  (get-in (subs/settings-value app-db) (path type-key) true))


(defn channel-on?
  [app-db id]
  (get-in (subs/settings-value app-db) (path id) (:default (channel id))))


(defn os-permission
  "\"default\" (never asked), \"granted\" or \"denied\", as
  js/Notification.permission has it. \"default\" where there is no Notification
  API, rather than throwing."
  []
  (if (exists? js/Notification) js/Notification.permission "default"))


(defn switches
  "Reactive. Only saved types are listed: a derived one never arrives, so there
  is nothing to mute."
  []
  (let [settings @(rf/subscribe [:settings])]
    {:types    (vec (for [[type-key {:keys [label]}] registry/TYPES
                          :when (registry/stored? type-key)]
                      {:id    type-key
                       :label label
                       :on?   (get-in settings (path type-key) true)}))
     :channels (vec (for [{:keys [id label default]} channels]
                      {:id       id
                       :label    label
                       :on?      (get-in settings (path id) default)
                       :blocked? (and (= :os id) (= "denied" (os-permission)))}))}))


(rf/reg-event-db
  ::switch
  (fn [db [_ id on?]]
    (assoc-in db (into [:athens/persist :settings] (path id)) on?)))


(defn switch!
  [id on?]
  ;; Most browsers honor requestPermission only when it is called
  ;; synchronously from a real user gesture, so it happens here, before any
  ;; dispatch. Once denied, browsers never ask again.
  (when (and (= :os id) on? (exists? js/Notification))
    (.requestPermission js/Notification))
  (rf/dispatch [::switch id on?]))
