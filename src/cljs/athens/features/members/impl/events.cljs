(ns ^:no-doc athens.features.members.impl.events
  "Asking the server for the accounts and invites, and changing them."
  (:require
    [athens.features.session.core :as session]
    [athens.lib.problem.core      :as problem]
    [athens.lib.wire.core         :as wire]
    [re-frame.core                :as rf]))


(defn- read-invite
  "Reads an invite. Text that says which of a few things something is becomes a keyword."
  [json]
  (reduce (fn [invite k] (cond-> invite (get invite k) (update k keyword)))
          (wire/internal "invite" json)
          [:invite/kind :invite/role :invite/email-delivery-status]))


(rf/reg-sub ::users (fn [db _] (::users db)))
(rf/reg-sub ::invites (fn [db _] (::invites db)))
(rf/reg-sub ::invite-url (fn [db _] (::invite-url db)))
(rf/reg-sub ::error (fn [db _] (::error db)))


(rf/reg-event-db
  ::refused
  (fn [db [_ response]]
    (assoc db ::error (problem/detail response))))


(defn- ask
  "Sends a request. The message of the one before goes away."
  [db request]
  {:db  (dissoc db ::error)
   :api (assoc request :on-failure [::refused])})


(rf/reg-event-fx
  ::fetch-users
  (fn [{:keys [db]} _]
    (ask db {:path       "/admin/users"
             :all?       true
             :read       session/read-account
             :on-success [::users-fetched]})))


(rf/reg-event-db
  ::users-fetched
  (fn [db [_ users]]
    (assoc db ::users users)))


(rf/reg-event-fx
  ::fetch-invites
  (fn [{:keys [db]} _]
    (ask db {:path       "/admin/invites"
             :all?       true
             :read       read-invite
             :on-success [::invites-fetched]})))


(rf/reg-event-db
  ::invites-fetched
  (fn [db [_ invites]]
    (assoc db ::invites invites)))


(rf/reg-event-fx
  ::invite
  (fn [{:keys [db]} [_ kind email role]]
    (ask db {:method     :post
             :path       "/admin/invites"
             :body       (cond-> {:kind kind :role role}
                           (= kind "email") (assoc :email email))
             :on-success [::invited]})))


(rf/reg-event-fx
  ::invited
  (fn [{:keys [db]} [_ {:keys [url]}]]
    ;; A deployment without ATHENS_PUBLIC_URL returns a same-origin relative
    ;; link. Resolve it here so the admin always copies a shareable absolute
    ;; URL; email invitations still require ATHENS_PUBLIC_URL server-side.
    {:db       (cond-> db url (assoc ::invite-url
                                     (.-href (js/URL. url (.-origin js/location)))))
     :dispatch [::fetch-invites]}))


(rf/reg-event-db
  ::dismiss-invite-url
  (fn [db _]
    (dissoc db ::invite-url)))


(rf/reg-event-fx
  ::revoke-invite
  (fn [{:keys [db]} [_ uid]]
    (ask db {:method     :delete
             :path       (str "/admin/invites/" uid)
             :on-success [::fetch-invites]})))


(rf/reg-event-fx
  ::resend-invite
  (fn [{:keys [db]} [_ uid]]
    (ask db {:method     :post
             :path       (str "/admin/invites/" uid "/resend")
             :on-success [::fetch-invites]})))


(rf/reg-event-fx
  ::update-role
  (fn [{:keys [db]} [_ uid role]]
    (ask db {:method     :patch
             :path       (str "/users/" uid)
             :body       {:role role}
             :on-success [::fetch-users]})))


(rf/reg-event-fx
  ::revoke
  (fn [{:keys [db]} [_ uid]]
    (ask db {:method     :delete
             :path       (str "/users/" uid)
             :on-success [::fetch-users]})))
