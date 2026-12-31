(ns athens.boot
  "Owns the re-frame :boot event. A self-hosted deployment always connects
  to its own backend automatically - no wizard, no workspace picker, no
  persisted \"which graph\" state. The only override is a `?graph=...` URL
  param, used to share a link to a specific remote graph."
  (:require
    [athens.db                          :as db]
    [athens.features.login.core         :as login]
    [athens.features.notifications.core :as notifications]
    [athens.features.sync.core          :as sync]
    [athens.features.types.core         :as types]
    [athens.lib.graph-address.core      :as graph-address]
    [athens.router                      :as router]
    [athens.subs                        :as subs]
    [athens.web-utils                   :as web-utils]
    [re-frame.core                      :as rf]))


(defn derive-server-url
  "Where the server has the graph that is open."
  []
  (let [loc js/window.location]
    (str (.-protocol loc) "//" (.-host loc) (graph-address/current-root))))


(defn- self-hosted-web-default-db
  "The client is always served by its own self-hosted backend at
  the same origin, so connect to it."
  []
  (web-utils/self-hosted-db "Self-hosted" (derive-server-url)))


;; What boot waits for, and whom Athens tells once the server takes edits. Boot asks who
;; is signed in first: the server can fail the health check because of the login.
(sync/on-change! :graph-received (constantly [[:stage/success-db-load]]))


(sync/on-change! :unreachable (fn [{:keys [then]}]
                                [(login/check-again then)
                                 [:stage/fail-db-load]]))


(defn on-connected
  "The events for a new connection. The server may have started again with other settings."
  [_]
  [(login/refresh)
   notifications/notify-remembered
   [::load-types]])


(sync/on-change! :connected on-connected)


(rf/reg-fx
  ::load-types!
  (fn [_]
    (types/all (constantly nil))))


;; The menu for "/" has them, and shows at the first key.
(rf/reg-event-fx
  ::load-types
  (fn [_ _]
    {::load-types! nil}))


(rf/reg-sub
  :db-picker/selected-db
  (fn [db _]
    (subs/selected-db-value db)))


(rf/reg-event-fx
  :boot
  [(rf/inject-cofx :local-storage :athens/persist)]
  (fn [{:keys [local-storage]} [_ first-boot?]]
    (let [param-db    (when-let [graph-params (router/consume-graph-params)]
                        (apply web-utils/self-hosted-db graph-params))
          selected-db (or param-db (self-hosted-web-default-db))
          init-app-db (-> (db/init-app-db local-storage)
                          (assoc :selected-db selected-db
                                 :boot/ready? false))]

      {:db         init-app-db
       :dispatch-n [[:theme/set]
                    [:loading/set]]
       :async-flow {:id             :boot-async-flow
                    :db-path        [:async-flow :boot/desktop]
                    :first-dispatch (login/check selected-db)
                    :rules          [;; if nth time, remember dark/light theme
                                     {:when       :seen?
                                      :events     :stage/success-db-load
                                      :dispatch-n [[:reset-undo-redo]
                                                   ;; Only init the router after the db
                                                   ;; is loaded, otherwise we can't check
                                                   ;; if titles/uids in the URL exist.
                                                   [:init-routes!]
                                                   (when-not first-boot?
                                                     ;; Go to home on graph change, but not
                                                     ;; on the first boot.
                                                     ;; We might have a permalink to follow
                                                     ;; on first boot.
                                                     [:navigate :home])
                                                   [:loading/unset]]}
                                     {:when     :seen-all-of?
                                      :events   [[:reset-undo-redo]
                                                 [:loading/unset]]
                                      :dispatch-n [[:boot/ready]]
                                      :halt?    true}

                                     ;; halt when connecting to remote fails
                                     {:when       :seen?
                                      :events     [:stage/fail-db-load]
                                      :dispatch-n [[:loading/unset]]
                                      :halt?      true}]}})))
