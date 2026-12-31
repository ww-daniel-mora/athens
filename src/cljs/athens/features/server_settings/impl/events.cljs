(ns ^:no-doc athens.features.server-settings.impl.events
  "Switching a part on or off, asking the server for its status, and changing its setup."
  (:require
    [athens.features.login.core   :as login]
    [athens.features.session.core :as session]
    [athens.lib.problem.core      :as problem]
    [athens.lib.saving.core       :as saving]
    [athens.lib.wire.core         :as wire]
    [re-frame.core                :as rf]))


;; The card of the parts

(rf/reg-sub ::parts-error (fn [db _] (::parts-error db)))


(rf/reg-event-fx
  ::switch-part
  (fn [{:keys [db]} [_ part on?]]
    (saving/save (dissoc db ::parts-error)
                 {:method     :patch
                  :path       "/admin/features"
                  :body       {part on?}
                  :on-success [::parts-switched]
                  :on-failure [::switch-refused]})))


(rf/reg-event-db
  ::parts-switched
  (fn [db [_ parts]]
    (session/parts-changed db parts)))


(rf/reg-event-db
  ::switch-refused
  (fn [db [_ response]]
    (assoc db ::parts-error (problem/detail response))))


;; The card of the status. It asks when it appears, not at each start: only an admin who
;; looks at it needs the answer.

(rf/reg-sub ::status (fn [db _] (::status db)))
(rf/reg-sub ::status-error (fn [db _] (::status-error db)))


(rf/reg-event-fx
  ::fetch-status
  (fn [{:keys [db]} _]
    {:db  (dissoc db ::status-error)
     :api {:path       "/admin/instance"
           :on-success [::status-fetched]
           :on-failure [::status-refused]}}))


(rf/reg-event-db
  ::status-fetched
  (fn [db [_ status]]
    (assoc db ::status status)))


(rf/reg-event-db
  ::status-refused
  (fn [db [_ response]]
    (assoc db ::status-error (problem/detail response))))


;; The setup. A change is `{service {setting value}}`, and nil is the value of the
;; configuration.

(rf/reg-sub
  ::setup-error
  (fn [db [_ service]]
    (let [{:keys [detail] refused :service} (::setup-error db)]
      (when (= service refused) detail))))


(defn- change
  "The effects that send a change to the setup of `service`."
  [db service request]
  (saving/save (dissoc db ::setup-error)
               (assoc request
                      :on-success [::setup-changed]
                      :on-failure [::setup-refused service])))


(rf/reg-event-fx
  ::change-setup
  (fn [{:keys [db]} [_ service settings]]
    (change db service {:method :patch :path "/admin/instance/setup" :body {service settings}})))


;; More providers for a service. `provider` has a name, an address, a model and perhaps a key.

(rf/reg-event-fx
  ::add-provider
  (fn [{:keys [db]} [_ service provider]]
    (change db service {:method :post
                        :path   "/admin/instance/setup/providers"
                        :body   (assoc provider :service (name (first (keys (wire/public {service nil})))))})))


(rf/reg-event-fx
  ::change-provider
  (fn [{:keys [db]} [_ service id settings]]
    (change db service {:method :patch :path (str "/admin/instance/setup/providers/" id) :body settings})))


(rf/reg-event-fx
  ::remove-provider
  (fn [{:keys [db]} [_ service id]]
    (change db service {:method :delete :path (str "/admin/instance/setup/providers/" id)})))


(rf/reg-event-fx
  ::setup-changed
  (fn [{:keys [db]} [_ setup]]
    {:db         (assoc-in db [::status :setup] setup)
     ;; Whether the services answer now, and what this browser can offer now.
     :dispatch-n [[::fetch-status] (login/refresh)]}))


(rf/reg-event-db
  ::setup-refused
  (fn [db [_ service response]]
    (assoc db ::setup-error {:service service :detail (problem/detail response)})))
