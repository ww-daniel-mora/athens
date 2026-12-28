(ns athens.events.users
  "The list of active accounts, each with its `:user/uid` and `:user/display-name`,
  fetched once per session. `athens.features.people.core` reads the names from it.

  It comes from GET /api/v1/users, which any account can read. The one for admins
  also has the email, the status and the invitation of each account."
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
