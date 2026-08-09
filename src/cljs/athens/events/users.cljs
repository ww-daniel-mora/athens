(ns athens.events.users
  "The user directory - :user/uid + :user/display-name for every active
  account, fetched once per session (dispatched alongside :remote/connect!
  from :auth/session-checked, see athens.events.auth) and used anywhere a
  feature needs to let one user reference another by name: @mentions
  (athens.views.comments.core) and task assignment. Backed by
  GET /api/users (athens.self-hosted.web.users), which any authenticated
  account can read - narrower than the admin-only /api/admin/users, which
  also exposes account email/status and invitation delivery metadata."
  (:require
    [athens.common.logging :as log]
    [re-frame.core          :as rf]))


(rf/reg-sub
  :users/directory
  (fn [db _]
    (:users/directory db [])))


(rf/reg-event-fx
  :users/fetch-directory!
  (fn [_ _]
    {:http {:url        "/api/users/"
            :method     :get
            :opts       {:with-credentials? true}
            :on-success [:users/directory-fetched]
            :on-failure [:users/fetch-directory-failed]}}))


(rf/reg-event-db
  :users/directory-fetched
  (fn [db [_ {:keys [users]}]]
    (assoc db :users/directory users)))


(rf/reg-event-fx
  :users/fetch-directory-failed
  (fn [_ [_ error]]
    (log/warn "Failed to fetch user directory:" (pr-str error))
    {}))
