(ns athens.events.users
  "The user directory - :user/uid + :user/display-name for every active
  account, fetched once per session (dispatched alongside :remote/connect!
  from :auth/session-checked, see athens.events.auth) and used anywhere a
  feature needs to let one user reference another by name: @mentions
  (athens.views.comments.core) and task assignment. Backed by
  GET /api/v1/users (athens.self-hosted.web.api-v1.users), which any
  authenticated account can read - narrower than the admin-only
  /api/v1/admin/users, which also exposes account email/status and
  invitation delivery metadata."
  (:require
    [athens.lib.logging.core :as log]
    [athens.lib.wire.core   :as wire]
    [re-frame.core          :as rf]))


(defn directory-value
  [db]
  (:users/directory db []))


(rf/reg-sub
  :users/directory
  (fn [db _]
    (directory-value db)))


(rf/reg-event-fx
  :users/fetch-directory!
  (fn [_ _]
    {:api {:path       "/users"
           :all?       true
           :read       #(wire/internal "user" %)
           :on-success [:users/directory-fetched]
           :on-failure [:users/fetch-directory-failed]}}))


(rf/reg-event-db
  :users/directory-fetched
  (fn [db [_ users]]
    (assoc db :users/directory users)))


(rf/reg-event-fx
  :users/fetch-directory-failed
  (fn [_ [_ error]]
    (log/warn "Failed to fetch user directory:" (pr-str error))
    {}))
