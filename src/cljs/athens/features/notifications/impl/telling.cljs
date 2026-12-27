(ns ^:no-doc athens.features.notifications.impl.telling
  "Telling people about something that a person did. The notification goes into their page,
  which need not be here, and without a connection it does not come. So the browser
  remembers whom it still has to tell, also when it is loaded again, and tells them when
  their page is here."
  (:require
    [athens.common-db                             :as common-db]
    [athens.common-events                         :as common-events]
    [athens.common-events.graph.composite         :as composite]
    [athens.db                                    :as db]
    [athens.features.graph.core                   :as graph]
    [athens.features.notifications.impl.inbox     :as inbox]
    [clojure.string                               :as string]
    [re-frame.core                                :as rf]))


;; Part of what the browser saves. Each has `:owner`, who told, and of `notify` the
;; `:type`, one `:recipient`, `:trigger-uid` and `:parent-uid`. No text: that is in the graph.
(def ^:private untold [:athens/persist :notifications/untold])


(defn- owner
  [app-db]
  [(get-in app-db [:auth/current-user :user/uid]) (get-in app-db [:selected-db :url])])


(defn- reads
  [{:keys [recipient trigger-uid]}]
  [[:page (inbox/page-of recipient)] [:heading trigger-uid]])


(defn- still-about-them?
  "Whether a block that mentioned someone does so still."
  [{:keys [type recipient trigger-uid]}]
  (let [text (common-db/get-block-string @db/dsdb trigger-uid)]
    (and text (or (not= :mention type) (string/includes? text recipient)))))


(defn- event
  "The edit that tells those people, or nil when there is nobody to tell."
  [app-db those]
  (let [ops (for [[about those] (group-by #(select-keys % [:type :trigger-uid :parent-uid]) (filter still-about-them? those))
                  op            (inbox/notification-ops
                                  (assoc about
                                         :db         @db/dsdb
                                         :app-db     app-db
                                         :recipients (map :recipient those)
                                         :body       (common-db/get-block-string @db/dsdb (:trigger-uid about))))]
              op)]
    (when (seq ops)
      (common-events/build-atomic-event (composite/make-consequence-op {:op/type :notifications} ops)))))


(rf/reg-event-fx
  ::notify
  (fn [{app-db :db} [_ {:keys [type recipients trigger-uid parent-uid]}]]
    (let [all          (for [recipient (distinct recipients)
                             :when     (inbox/can-tell? app-db type recipient)]
                         {:owner (owner app-db) :type type :recipient recipient :trigger-uid trigger-uid :parent-uid parent-uid})
          {now true later false} (group-by (comp graph/all-here? reads) all)
          edit         (event app-db now)]
      (cond-> {:fx [(when edit [:dispatch [:resolve-transact-forward edit]])]}
        (seq later) (-> (assoc :db (update-in app-db untold #(into (vec %) (remove (set %)) later)))
                        (update :fx conj [::load later]))))))


(rf/reg-fx
  ::load
  (fn [those]
    (doseq [one those]
      (graph/when-here! (reads one) #(rf/dispatch [::tell-untold]) (constantly nil)))))


(rf/reg-event-fx
  ::tell-untold
  (fn [{app-db :db} [_ load?]]
    (let [mine (filter #(= (owner app-db) (:owner %)) (get-in app-db untold))
          {now true later false} (group-by (comp graph/all-here? reads) mine)
          edit (event app-db now)]
      (when (seq mine)
        {:db (update-in app-db untold #(into [] (remove (set now)) %))
         :fx [;; Not to be undone: the person can have done other things since.
              (when edit [:dispatch [:resolve-transact-forward edit {:undo? false}]])
              (when load? [::load later])]}))))


(rf/reg-event-db
  ::forget
  (fn [app-db [_ user-uid]]
    (cond-> app-db
      (seq (get-in app-db untold)) (update-in untold #(into [] (remove (comp #{user-uid} first :owner)) %)))))
