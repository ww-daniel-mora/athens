(ns athens.self-hosted.presence.views
  (:require
    ["/components/AccountMenu/AccountMenu" :refer [AccountMenu]]
    ["/components/AccountMenu/PeopleOnPage" :refer [PeopleOnPage]]
    ["/components/utils/SimpleAvatar" :refer [SimpleAvatar]]
    ["/components/utils/SimpleTooltip" :refer [SimpleTooltip]]
    ["@chakra-ui/react" :refer [AvatarGroup]]
    [athens.db                          :as db]
    [athens.events.when-here            :as when-here]
    [athens.features.help.core          :as help]
    [athens.features.people.core        :as people]
    [athens.features.sync.core          :as sync]
    [athens.lib.embeds.core             :as embeds]
    [athens.self-hosted.presence.events]
    [athens.self-hosted.presence.fx]
    [athens.self-hosted.presence.subs   :as presence.subs]
    [athens.subs]
    [athens.util                        :as util]
    [clojure.string                     :as str]
    [re-frame.core                      :as rf]
    [re-frame.db                        :as rf-db]))


(def ^:private problem-url "https://github.com/ww-daniel-mora/athens/issues/new/choose")
(def ^:private changes-url "https://github.com/ww-daniel-mora/athens/blob/main/CHANGELOG.md")


(rf/reg-sub
  ::connection
  (fn [db _]
    (sync/state db)))


(defn user->person
  [{:keys [session-id username color]
    :page/keys [title]}]
  (when (and session-id username color)
    {:personId  session-id
     :username  username
     :color     color
     :pageTitle title}))


(defn- copy-link-to-workspace!
  [url]
  (util/copy-to-clipboard! url)
  (util/toast (clj->js {:status "info"
                        :title  "Copied the link to this workspace"})))


(defn go-to-user-block
  [session-id]
  (let [block-uid (get-in (presence.subs/users-value @rf-db/app-db) [session-id :block-uid])]
    (if block-uid
      ;; TODO: if we support navigating to a block, it should be added here.
      (when-here/do! [[:path block-uid]]
                     (fn []
                       (when-some [page-uid (:block/uid (db/get-root-parent-page block-uid))]
                         (rf/dispatch [:navigate :page {:id page-uid}]))))
      (util/toast (clj->js {:title  "User is not on any page"
                            :status "warning"})))))


;; Exports

(defn- others
  "Everyone here except this window, from the users of a subscription."
  [users]
  (let [me (:session-id @(rf/subscribe [:presence/current-user]))]
    (->> (dissoc @(rf/subscribe users) me)
         vals
         (keep user->person))))


(defn people-on-page
  "The others who look at the page that is open."
  []
  [:> PeopleOnPage {:people        (others [:presence/same-page])
                    :onPressPerson go-to-user-block}])


(defn account-menu
  "The signed in person, with who else is here and what is not about one page. With
  `:compact` it is their picture only."
  [{:keys [compact]}]
  (let [{:keys [username color]} @(rf/subscribe [:presence/current-user])
        url                      (:url @(rf/subscribe [:db-picker/selected-db]))]
    [:> AccountMenu {:name          (or username (people/me) "You")
                     :color         color
                     :isCompact     compact
                     :others        (concat (map #(assoc % :isOnThisPage true) (others [:presence/same-page]))
                                            (others [:presence/diff-page]))
                     :isOffline     (not= :connected @(rf/subscribe [::connection]))
                     :isThemeDark   @(rf/subscribe [:theme/dark])
                     :settingsKeys  (if (util/is-mac?) "⌘," "Ctrl+,")
                     :version       (util/athens-version)
                     :problemUrl    problem-url
                     :changesUrl    changes-url
                     :onPressPerson go-to-user-block
                     :onSettings    #(rf/dispatch [:settings/toggle-open])
                     :onToggleTheme #(rf/dispatch [:theme/toggle])
                     :onHelp        help/toggle!
                     :onCopyLink    (when url #(copy-link-to-workspace! url))}]))


;; inline

(defn inline-presence-el
  [uid]
  (let [users (rf/subscribe [:presence/has-presence (embeds/own-uid uid)])]
    (when (seq @users)
      (into
        [:> SimpleTooltip {:label (->> @users (map user->person)
                                       (remove nil?)
                                       (map (fn [person] (:username person)))
                                       (str/join ", "))}
         [:> AvatarGroup {:max 1
                          :zIndex 2
                          :className "inline-presence"
                          :size "xs"
                          :cursor "default"
                          :layerStyle "touchTarget"}
          (->> @users
               (map user->person)
               (remove nil?)
               (map (fn [{:keys [personId] :as person}]
                      [:> SimpleAvatar {:key personId
                                        :bg (:color person)
                                        :name (:username person)}])))]]))))
