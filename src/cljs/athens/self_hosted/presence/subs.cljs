(ns athens.self-hosted.presence.subs
  (:require
    [athens.events.auth         :as auth]
    [athens.features.graph.core :as graph]
    [athens.lib.dates.core      :as dates]
    [re-frame.core              :as rf]))


(defn users-value
  "Plain equivalent of the :presence/users sub - see
  athens.subs/feature-flags-value's docstring for why a non-subscribing
  twin exists."
  [db]
  (-> db :presence :users))


(rf/reg-sub
  :presence/users
  (fn [db _]
    (users-value db)))


(defn session-id-value
  [db]
  (-> db :presence :session-id))


(rf/reg-sub
  :presence/session-id
  (fn [db _]
    (session-id-value db)))


(defn- with-page
  "The user with the page that they are on, also one of which nothing was here yet. Without
  a `:block/uid` both are nil."
  [{:keys [block-uid] :as user}]
  (let [{:keys [node/title block/uid]} (when block-uid
                                         (or (first (graph/path block-uid)) (graph/heading block-uid)))]
    (assoc user
           :block/uid  block-uid
           :page/uid   (when title uid)
           :page/title title)))


(rf/reg-sub
  :presence/users-with-page-data
  :<- [:presence/users]
  (fn [users _]
    (update-vals users with-page)))


(defn current-user-value
  [db]
  (some (fn [[_ user]]
          (when (= (session-id-value db) (:session-id user)) (with-page user)))
        (users-value db)))


(rf/reg-sub
  :presence/current-user
  :<- [:presence/users-with-page-data]
  :<- [:presence/session-id]
  (fn [[users session-id] [_]]
    (-> (filter (fn [[_ user]]
                  (= session-id (:session-id user)))
                users)
        first
        second)))


(defn user-page-value
  "Title of the page that keeps what the user set, such as the sidebars.
  Follows from who signed in, which is known before there is a connection and
  while it is lost. Presence is not."
  [db]
  (str "@" (auth/current-user-display-name db)))


(rf/reg-sub
  :presence/user-page
  :<- [:auth/current-user-display-name]
  (fn [current-user _]
    (str "@" current-user)))


(defn on-page-uid?
  [page-uid [_username user]]
  (= page-uid (:page/uid user)))


(defn on-daily-page?
  [[_username user]]
  (dates/is-daily-note (:page/uid user)))


(rf/reg-sub
  :presence/same-page
  :<- [:presence/users-with-page-data]
  :<- [:current-route/name]
  :<- [:current-route/uid]
  (fn [[users current-route-name current-route-uid] _]
    (case current-route-name

      :page
      (into {} (filterv (partial on-page-uid? current-route-uid)
                        users))

      :home
      (into {} (filterv on-daily-page? users))

      {})))


(rf/reg-sub
  :presence/diff-page
  :<- [:presence/users-with-page-data]
  :<- [:current-route/name]
  :<- [:current-route/uid]
  (fn [[users current-route-name current-route-uid] _]
    (case current-route-name

      :page
      (into {} (filterv (complement (partial on-page-uid? current-route-uid))
                        users))

      :home
      (into {} (filterv (complement on-daily-page?) users))

      users)))


(rf/reg-sub
  :presence/has-presence
  :<- [:presence/users-with-page-data]
  (fn [users [_ uid]]
    (keep (fn [[_username user]]
            (when (= uid (:block/uid user))
              user))
          users)))
