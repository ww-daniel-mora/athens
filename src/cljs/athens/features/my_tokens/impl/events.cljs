(ns ^:no-doc athens.features.my-tokens.impl.events
  "Asking the server for your tokens, making one and revoking one."
  (:require
    [athens.lib.problem.core :as problem]
    [athens.lib.wire.core    :as wire]
    [re-frame.core           :as rf]))


(defn- read-token
  "Reads a token. Text that says which of a few things something is becomes a keyword."
  [json]
  (reduce (fn [token k] (cond-> token (get token k) (update k keyword)))
          (wire/internal "token" json)
          [:token/access :token/status]))


(rf/reg-sub ::tokens (fn [db _] (::tokens db)))
(rf/reg-sub ::error (fn [db _] (::error db)))


;; The value of a new token is in one answer only, the one to making it.
(rf/reg-sub ::new-token (fn [db _] (::new-token db)))


(rf/reg-event-db
  ::refused
  (fn [db [_ response]]
    (assoc db ::error (problem/detail response))))


(rf/reg-event-fx
  ::fetch
  (fn [{:keys [db]} _]
    {:db  (dissoc db ::error)
     :api {:path       "/tokens"
           :all?       true
           :read       read-token
           :on-success [::fetched]
           :on-failure [::refused]}}))


(rf/reg-event-db
  ::fetched
  (fn [db [_ tokens]]
    (assoc db ::tokens tokens)))


(rf/reg-event-fx
  ::create
  (fn [{:keys [db]} [_ display-name access]]
    {:db  (dissoc db ::error)
     :api {:method     :post
           :path       "/tokens"
           :body       {:display-name display-name :access access}
           :read       read-token
           :on-success [::created]
           :on-failure [::refused]}}))


(rf/reg-event-fx
  ::created
  (fn [{:keys [db]} [_ token]]
    {:db       (assoc db ::new-token token)
     :dispatch [::fetch]}))


(rf/reg-event-db
  ::dismiss-new-token
  (fn [db _]
    (dissoc db ::new-token)))


(rf/reg-event-fx
  ::revoke
  (fn [{:keys [db]} [_ uid]]
    {:db  (dissoc db ::error)
     :api {:method     :delete
           :path       (str "/tokens/" uid)
           :on-success [::fetch]
           :on-failure [::refused]}}))
