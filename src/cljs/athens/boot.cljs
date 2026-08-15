(ns athens.boot
  "Owns the re-frame :boot event. A self-hosted deployment always connects
  to its own backend automatically - no wizard, no workspace picker, no
  persisted \"which graph\" state. The only override is a `?graph=...` URL
  param, used to share a link to a specific remote graph."
  (:require
    [athens.common.sentry :refer-macros [wrap-span-no-new-tx]]
    [athens.db            :as db]
    [athens.events.auth]
    [athens.events.users]
    [athens.router        :as router]
    ;; need to require it so :tasks.migrate/run-once is registered before
    ;; the :boot/ready dispatch-n below fires it
    [athens.types.tasks.migrate]
    [athens.utils.sentry  :as sentry]
    [athens.web-utils     :as web-utils]
    [re-frame.core        :as rf]))


(defn derive-server-url
  "The origin the page was served from."
  []
  (let [loc js/window.location]
    (str (.-protocol loc) "//" (.-host loc))))


(defn- self-hosted-web-default-db
  "The client is always served by its own self-hosted backend (colocated at
  the same origin, see MODERNIZATION_PLAN.md Phase 0.2), so connect to it by
  default - no wizard, no picker."
  []
  (web-utils/self-hosted-db "Self-hosted" (derive-server-url)))


(defn selected-db
  [db]
  (:selected-db db))


(defn remote-db?
  [db]
  (-> db selected-db web-utils/remote-db?))


(rf/reg-sub
  :db-picker/selected-db
  (fn [db _]
    (selected-db db)))


(rf/reg-sub
  :db-picker/remote-db?
  (fn [db _]
    (remote-db? db)))


(rf/reg-event-fx
  :boot
  [(rf/inject-cofx :local-storage :athens/persist)]
  (fn [{:keys [local-storage]} [_ first-boot?]]
    (let [boot-tx     (sentry/transaction-start "boot-sequence")
          param-db    (when-let [graph-params (router/consume-graph-params)]
                        (apply web-utils/self-hosted-db graph-params))
          selected-db (or param-db (self-hosted-web-default-db))
          init-app-db (-> (wrap-span-no-new-tx "db/init-app-db" (db/init-app-db local-storage))
                          (assoc :selected-db selected-db
                                 :boot/ready? false))]

      {:db         init-app-db
       :dispatch-n [[:theme/set]
                    [:loading/set]]
       :async-flow {:id             :boot-async-flow
                    :db-path        [:async-flow :boot/desktop]
                    :first-dispatch [:auth/check-session-then-boot selected-db]
                    :rules          [;; if nth time, remember dark/light theme
                                     {:when       :seen?
                                      :events     :stage/success-db-load
                                      :dispatch-n [[:db/sync]
                                                   [:reset-undo-redo]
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
                                      :events   [[:db/sync]
                                                 [:reset-undo-redo]
                                                 [:loading/unset]]
                                      :dispatch-n [[:boot/ready]
                                                   ;; Idempotent - see
                                                   ;; athens.types.tasks.migrate's
                                                   ;; docstring for why this
                                                   ;; runs here rather than
                                                   ;; needing a manual step.
                                                   [:tasks.migrate/run-once]
                                                   [:sentry/end-tx boot-tx]]
                                      :halt?    true}

                                     ;; halt when connecting to remote fails
                                     {:when       :seen?
                                      :events     [:stage/fail-db-load]
                                      :dispatch-n [[:loading/unset]
                                                   [:sentry/end-tx boot-tx]]
                                      :halt?      true}]}})))
