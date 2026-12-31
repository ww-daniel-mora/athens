(ns ^:no-doc athens.features.people.impl.events
  "The list of active accounts, each with its `:user/uid`, `:user/display-name`
  and the id of its photo as `:user/photo`, in the app state as `:users/directory`.

  It comes from GET /api/v1/users, which any account can read. The one for admins
  also has the email, the status and the invitation of each account."
  (:require
    [athens.features.session.core :as session]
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
    (let [me       (session/me db)
          new-name (some #(when (= (:user/uid me) (:user/uid %)) (:user/display-name %)) users)]
      ;; Your name can change elsewhere, and your page goes along with it.
      (cond-> (assoc db :users/directory users)
        new-name (session/account-changed (assoc me :user/display-name new-name))))))


(rf/reg-event-fx
  ::not-loaded
  (fn [_ [_ error]]
    (log/warn "Failed to fetch user directory:" (pr-str error))
    {}))
