(ns athens.self-hosted.presence.views
  (:require
    ["/components/PresenceDetails/PresenceDetails" :refer [PresenceDetails]]
    ["/components/utils/SimpleAvatar" :refer [SimpleAvatar]]
    ["/components/utils/SimpleTooltip" :refer [SimpleTooltip]]
    ["@chakra-ui/react" :refer [AvatarGroup]]
    [athens.db                          :as db]
    [athens.events.when-here            :as when-here]
    [athens.lib.embeds.core             :as embeds]
    [athens.router                      :as router]
    [athens.self-hosted.presence.events]
    [athens.self-hosted.presence.fx]
    [athens.self-hosted.presence.subs]
    [athens.subs                        :as subs]
    [athens.util                        :as util]
    [clojure.string                     :as str]
    [re-frame.core                      :as rf]
    [re-frame.db                        :as rf-db]
    [reagent.core                       :as r]))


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
  "A plain, one-off deref, not rf/subscribe - this is assigned once as an
  imperative click-handler prop (:handle-copy-permalink in
  toolbar-presence-el below), never itself a Reagent render pass, so
  there's no reaction for subscribe to attach to. See
  athens.features.editor.impl.keydown/textarea-key-down's own docstring
  for the full reasoning (first fixed there)."
  []
  (let [{:keys [name url]} (subs/selected-db-value @rf-db/app-db)
        created-url (router/create-url-with-graph-params name url)]
    (util/copy-to-clipboard! created-url)
    (util/toast (clj->js {:status "info"
                          :position "top-right"
                          :title "Copied permalink to clipboard"}))))


(defn go-to-user-block
  [all-users js-person]
  (let [{block-uid :block/uid}
        (->> (js->clj js-person :keywordize-keys true)
             :personId
             (get all-users))]
    (if block-uid
      ;; TODO: if we support navigating to a block, it should be added here.
      (when-here/do! [[:path block-uid]]
                     (fn []
                       (when-some [page-uid (:block/uid (db/get-root-parent-page block-uid))]
                         (rf/dispatch [:navigate :page {:id page-uid}]))))
      (util/toast (clj->js {:title "User is not on any page"
                            :position "top-right"
                            :status "warning"})))))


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
                                       :handle-open-settings     #(rf/dispatch [:settings/toggle-open])
                                       ;; TODO: show other states when we support them.
                                       :connection-status        "connected"}]))))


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
