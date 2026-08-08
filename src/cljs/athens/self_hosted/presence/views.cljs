(ns athens.self-hosted.presence.views
  (:require
    ["/components/PresenceDetails/PresenceDetails" :refer [PresenceDetails]]
    ["/components/utils/SimpleAvatar" :refer [SimpleAvatar]]
    ["/components/utils/SimpleTooltip" :refer [SimpleTooltip]]
    ["@chakra-ui/react" :refer [AvatarGroup]]
    [athens.router :as router]
    [athens.self-hosted.presence.events]
    [athens.self-hosted.presence.fx]
    [athens.self-hosted.presence.subs]
    [athens.util :as util]
    [clojure.string :as str]
    [re-frame.core :as rf]
    [reagent.core :as r]))


(defn user->person
  [{:keys [session-id username color]
    :page/keys [title]}]
  (when (and session-id username color)
    {:personId  session-id
     :username  username
     :color     color
     :pageTitle title}))


(defn copy-host-address-to-clipboard
  [host-address]
  (util/copy-to-clipboard! host-address)
  (util/toast (clj->js {:status "info"
                        :position "top-right"
                        :title "Host address copied to clipboard"})))


(defn copy-permalink
  []
  (let [{:keys [name url password]} @(rf/subscribe [:db-picker/selected-db])
        created-url (router/create-url-with-graph-params name url password)]
    (util/copy-to-clipboard! created-url)
    (util/toast (clj->js {:status "info"
                          :position "top-right"
                          :title "Copied permalink to clipboard"}))))


(defn go-to-user-block
  [all-users js-person]
  (let [{_block-uid :block/uid
         page-uid  :page/uid}
        (->> (js->clj js-person :keywordize-keys true)
             :personId
             (get all-users))]
    (if page-uid
      ;; TODO: if we support navigating to a block, it should be added here.
      (rf/dispatch [:navigate :page {:id page-uid}])
      (util/toast (clj->js {:title "User is not on any page"
                            :position "top-right"
                            :status "warning"})))))


(defn edit-current-user
  "Only :color is actually editable here - username is the account's real,
  server-verified display-name (see athens.self-hosted.auth/active-
  session-user), locked server-side and never client-settable, so it's
  read-only in ProfileSettingsDialog and never sent in this update."
  [js-person]
  (let [{:keys [color]} (js->clj js-person :keywordize-keys true)]
    (rf/dispatch [:settings/update :color color])
    (rf/dispatch [:presence/send-update {:color color}])))


;; Exports

(defn toolbar-presence-el
  []
  (r/with-let [selected-db            (rf/subscribe [:db-picker/selected-db])
               current-user           (rf/subscribe [:presence/current-user])
               all-users              (rf/subscribe [:presence/users-with-page-data])
               same-page              (rf/subscribe [:presence/same-page])
               diff-page              (rf/subscribe [:presence/diff-page])
               others-seq             #(->> (dissoc % (:session-id @current-user))
                                            vals
                                            (map user->person)
                                            (remove nil?))]
              (fn []
                (let [current-user'          (user->person @current-user)
                      current-page-members   (others-seq @same-page)
                      different-page-members (others-seq @diff-page)]
                  [:> PresenceDetails {:current-user             current-user'
                                       :current-page-members     current-page-members
                                       :different-page-members   different-page-members
                                       :host-address             (:url @selected-db)
                                       :handle-copy-host-address copy-host-address-to-clipboard
                                       :handle-copy-permalink    copy-permalink
                                       :handle-press-member      #(go-to-user-block @all-users %)
                                       :handle-update-profile    #(edit-current-user %)
                                       ;; TODO: show other states when we support them.
                                       :connection-status        "connected"}]))))


;; inline

(defn inline-presence-el
  [uid]
  (let [users (rf/subscribe [:presence/has-presence (util/embed-uid->original-uid uid)])]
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
                          :cursor "default"}
          (->> @users
               (map user->person)
               (remove nil?)
               (map (fn [{:keys [personId] :as person}]
                      [:> SimpleAvatar {:key personId
                                        :bg (:color person)
                                        :name (:username person)}])))]]))))
