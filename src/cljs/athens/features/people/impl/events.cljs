(ns ^:no-doc athens.features.people.impl.events
  "The list of active accounts, each with its `:user/uid` and `:user/display-name`,
  in the app state as `:users/directory`.

  It comes from GET /api/v1/users, which any account can read. The one for admins
  also has the email, the status and the invitation of each account."
  (:require
    [athens.features.sync.core :as sync]
    [athens.lib.logging.core   :as log]
    [athens.lib.wire.core      :as wire]
    [re-frame.core             :as rf]))


(defn directory
  [db]
  (:users/directory db []))


(rf/reg-sub ::directory (fn [db _] (directory db)))


;; The server sends the whole directory when someone joins.
(sync/on-message! :users/directory-updated
                  (fn [{:keys [users]}]
                    [[::loaded users]]))


(rf/reg-event-fx
  ::load
  (fn [_ _]
    {:api {:path       "/users"
           :all?       true
           :read       #(wire/internal "user" %)
           :on-success [::loaded]
           :on-failure [::not-loaded]}}))


(rf/reg-event-db
  ::loaded
  (fn [db [_ users]]
    (assoc db :users/directory users)))


(rf/reg-event-fx
  ::not-loaded
  (fn [_ [_ error]]
    (log/warn "Failed to fetch user directory:" (pr-str error))
    {}))
