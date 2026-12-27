(ns athens.events.remote
  "`re-frame` events related to `:remote/*`."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.common.logging                :as log]
    [athens.common.tracing                :as tracing]
    [athens.common.utils                  :as utils]
    [athens.db                            :as db]
    [athens.lib.undo.core                 :as undo]
    [athens.reactive                      :as reactive]
    [athens.util                          :as util]
    [clojure.pprint                       :as pp]
    [clojure.string                       :as string]
    [datascript.core                      :as d]
    [event-sync.core                      :as event-sync]
    [re-frame.core                        :as rf]))


;; Connection Management

(rf/reg-event-fx
  :remote/connect!
  (fn [_ [_ remote-db]]
    (log/info ":remote/connect!" (pr-str (:url remote-db)))
    {:remote/client-connect! remote-db
     :fx                     [[:dispatch [:conn-status :connecting]]]}))


;; Losing a connection for a moment is normal on a phone and nothing to report.
(def ^:private offline-notice-delay-ms 5000)


;; An outage lasts until we are connected and the server has answered for every
;; edit. When it cannot save, it lets us connect and closes the connection again.
(rf/reg-event-fx
  :remote/connection-lost
  (fn [{:keys [db]} _]
    (let [outage (or (:remote/outage db) (random-uuid))]
      (cond-> {:db         (assoc db :remote/outage outage)
               :dispatch-n [[:presence/clear]
                            [:conn-status :reconnecting]]}
        (not (:remote/outage db))
        (assoc :dispatch-later [{:ms offline-notice-delay-ms :dispatch [:remote/still-offline outage]}])))))


(rf/reg-event-fx
  :remote/still-offline
  (fn [{:keys [db]} [_ outage]]
    (when (= outage (:remote/outage db))
      {:remote/offline-notice true})))


(rf/reg-event-fx
  :remote/all-answered
  (fn [{:keys [db]} _]
    (cond-> {:fx [[:dispatch [:db/sync]]]}
      (:remote/outage db)
      (assoc :db (dissoc db :remote/outage)
             :remote/offline-notice false
             :remote/outage-over nil))))


(rf/reg-fx
  :remote/offline-notice
  (fn [show?]
    (if show?
      (util/toast #js {:id          "offline"
                       :status      "warning"
                       :title       "Changes are not being saved"
                       :description "You can keep editing. Keep this page open: your changes are sent as soon as that works again."
                       :duration    js/Infinity})
      (util/dismiss-toast "offline"))))


;; The server has sent what we missed, and now waits for what it missed.
(rf/reg-event-fx
  :remote/connected
  (fn [{:keys [db]} _]
    (let [unanswered (vals (get-in db [:remote/event-sync :stages :memory]))]
      (log/info ":remote/connected")
      {:fx [[:remote/accept-edits! unanswered]
            [:dispatch [:conn-status :connected]]
            (when (empty? unanswered)
              [:dispatch [:remote/all-answered]])]})))


(rf/reg-event-fx
  :remote/connection-failed
  (fn [_ _]
    (log/warn ":remote/connection-failed")
    {:fx [[:dispatch-n [[:alert/js "Couldn't connect to remote workspace."]
                        [:conn-status :disconnected]]]]}))


(rf/reg-event-fx
  :remote/disconnect!
  (fn [{:keys [db]} _]
    {:db                        (dissoc db :remote/outage)
     :remote/client-disconnect! nil
     :remote/offline-notice     false
     :dispatch-n                [[:remote/stop-event-sync]
                                 [:presence/clear]]}))


;; Optimistic state management

;; These fns update the dsdb optimistic state to reflect the events in event-sync.
;; We apply the new server event (if any) by rolling back all the optimistic events, applying
;; the new one, and then reapplying all the optimistic ones on top.
;; So for instance, given the sequence of events below
;;   [s1 s2 s3 o1 o2 o3]
;; where s* events are server events, and o* events are optimistic events, if we
;; receive s4 we want to
;; - rollback o1 o2 o3
;; - apply s4 on top of s1 s2 s3
;; - apply o1 o2 o3 on top
;; This way we end with
;;   [s1 s2 s3 s4 o1 o2 o3]
;; Rollback here is performed by undoing the previous transactions.
;; This ensures rollback time is proportional to the size of optimistic txs.
;; After each rollback, we have to save the new tx-data for the next undo.
;; Another approach is to rollback by keeping the last known db state with all the
;; server events, but then we'd have to reset the db state and that would cause
;; all listeners to process a whole new db state, instead of an incremental one.


(defn- undo-datom
  [[e a v _t added?]]
  [(if added? :db/retract :db/add) e a v])


(defn- undo-tx-data
  "Returns tx-data with all added datoms removed, and all removed datoms added.
  Datoms are returned in reversed order, so the first datom in the undo tx reverses
  the last datom in the original.
  Only works over plain datoms, such as the ones returned from a transaction in :tx-data."
  [tx-data]
  (->> tx-data
       (map undo-datom)
       reverse
       vec))


(defn- promotion?
  [[type _ _ _ noop?]]
  (and (= type :promote) (not noop?)))


(defn- rollback!
  "Revert all events in the :memory stage of event-sync via undo.
  Should only be used followed by rollforward."
  [[db conn]]
  (tracing/span :athens.remote/rollback!
    (let [in-memory-events       (-> db :remote/event-sync :stages :memory)
          rollback-tx-data       (-> db :remote/rollback-tx-data)
          count-in-memory-events (count in-memory-events)
          rolled-back-events     (atom #{})]

      (if (= count-in-memory-events 0)
        (log/debug "rollback skipped, nothing to rollback")
        (do
          (log/debug "rollback" count-in-memory-events "events")
          ;; Undo events in the reverse order (e.g. first undo reverse last event).
          (doseq [[id event]  (reverse in-memory-events)]
            (let [id          (utils/uuid->string id)
                  tx          (rollback-tx-data id)
                  rollback-tx (undo-tx-data tx)]
              (if (nil? tx)
                (do
                  ;; It's very bad if this happens. It means we're not rolling back one of the events.
                  ;; It shouldn't ever happen, but we should keep an eye out for it in the beta console logs.
                  (log/warn "rollback no tx-data found for" id)
                  (log/warn "rollback in-memory-events ids" (keys in-memory-events))
                  (log/warn "rollback rollback-tx-data ids" (keys rollback-tx-data)))
                (do
                  (log/debug "rollback event id" (pr-str id))
                  (log/debug "rollback event:")
                  (log/debug (with-out-str (pp/pprint event)))
                  (log/debug "rollback original tx:")
                  (log/debug (with-out-str (pp/pprint tx)))
                  (log/debug "rollback rollback tx:")
                  (log/debug (with-out-str (pp/pprint rollback-tx)))
                  (d/transact! conn rollback-tx)
                  (swap! rolled-back-events conj id)))))))

      ;; Remove rolled back txs from rollback-tx-data.
      (let [db' (update db :remote/rollback-tx-data #(apply dissoc % @rolled-back-events))]
        [db' conn]))))


(defn- reapply-event!
  "Resolve and transact an optimistic event again, returning its tx-data.
  An event can stop resolving when what it was built on is gone, for example
  a save to a block whose creation the server rejected. Such an event has no
  effect and its tx-data is empty. It stays in the memory stage until the server
  answers for it."
  [conn {:event/keys [id] :as event}]
  (try
    (atomic-resolver/resolve-transact! conn event)
    (catch :default e
      (log/warn "rollforward could not reapply event id" (pr-str id) (ex-message e))
      [])))


(defn- rollforward!
  "Apply all events in the :memory stage of event-sync via resolve.
  Should only be used preceded by rollback.
  Undo compares the graph before an edit with the one after it. An edit of someone else
  that now comes first is in both, or undoing ours would take it for a part of ours."
  [[db conn]]
  (tracing/span :athens.remote/rollforward!
    (let [in-memory-events       (-> db :remote/event-sync :stages :memory)
          count-in-memory-events (count in-memory-events)
          reapplied-tx-data      (atom {})
          befores                (atom {})]

      (if (= count-in-memory-events 0)
        (do
          (log/debug "rollforward skipped, nothing to rollforward")
          [db conn])
        (do
          (log/debug "rollforward" count-in-memory-events "events")

          ;; Reapply the optimistic events.
          (doseq [[id event] in-memory-events]
            (log/debug "rollforward apply event id" (pr-str id))
            (swap! befores assoc id [@conn event])
            (swap! reapplied-tx-data assoc
                   (utils/uuid->string id)
                   (reapply-event! conn event)))

          ;; Add new txs to rollback-tx-data.
          (let [db' (update db :remote/rollback-tx-data merge @reapplied-tx-data)]
            [(reduce (fn [db [_ [_ event :as edit]]] (undo/update-edit db (:event/id event) edit)) db' @befores)
             conn]))))))


(defn add-memory-event!
  "Add an event to the memory stage."
  [[db conn] {:event/keys [id] :as event}]
  (tracing/span :athens.remote/add-memory-event!
    ;; Apply the new event, store it in the memory stage, and save the tx-data for rollback.
    (log/debug "add-memory-event apply event id" (pr-str id))
    (atomic-resolver/check-new-event @conn event)
    (let [id'     (utils/uuid->string id)
          tx-data (atomic-resolver/resolve-transact! conn event)
          db'     (-> db
                      (update :remote/event-sync #(event-sync/add % :memory id' event))
                      (update :remote/rollback-tx-data assoc id' tx-data))]
      [db' conn])))


(defn- add-server-event!
  "Add an event to the server stage.
  Should only be used between rollback and rollforward."
  [[db conn] {:event/keys [id] :as event}]
  ;; Apply the new event and store it in the server stage.
  (log/debug "add-server-event apply event id" (pr-str (:event/id event)))
  (let [id' (utils/uuid->string id)
        _   (atomic-resolver/resolve-transact! conn event)
        db' (-> db
                (update :remote/event-sync #(event-sync/add % :server id' event))
                (update :remote/rollback-tx-data dissoc id'))]
    [db' conn]))


(defn- promote-event!
  "Promotes an event to the server stage.
  Should only be used without rollback and rollforward.
  Returns nil if event is not a promotion."
  [[db conn] {:event/keys [id] :as event}]
  ;; Apply the new event and store it in the server stage.
  (log/debug "promote-event apply event id" (pr-str (:event/id event)))
  (let [id' (utils/uuid->string id)
        db' (-> db
                (update :remote/event-sync #(event-sync/add % :server id' event))
                (update :remote/rollback-tx-data dissoc id'))]
    (if (promotion? (-> db' :remote/event-sync :last-op))
      [db' conn]
      nil)))


(defn- remove-memory-event!
  "Remove an event from the memory stage.
  Should only be used between rollback and rollforward: rollback has already
  taken the event's changes out of the graph, so there is nothing to apply."
  [[db conn] {:event/keys [id] :as event}]
  (log/debug "remove-memory-event apply event id" (pr-str id))
  (let [id' (utils/uuid->string id)
        db' (-> db
                (update :remote/event-sync #(event-sync/remove % :memory id' event))
                (update :remote/rollback-tx-data dissoc id'))]
    [db' conn]))


;; Remote graph related events

(defn- replace-graph!
  "Makes the graph that of the server. Its datoms are the graph already, so they are
  indexed at once: transacting them takes several times as long."
  [datoms]
  (let [datoms (mapv (fn [[e a v tx]] (d/datom e a v tx)) datoms)]
    ;; Unwatched, because the watchers would process it all as one change.
    (reactive/unwatch!)
    (common-db/reset-conn! db/dsdb (d/init-db datoms (d/schema common-db/empty-db)))
    (reactive/watch!)))


;; The whole graph, when connecting for the first time or after missing too much.
;; Edits the server has not answered for go on top of it.
(rf/reg-event-fx
  :remote/graph-received
  (fn [{:keys [db]} [_ {:keys [datoms log-id seq]}]]
    (replace-graph! datoms)
    (let [unanswered (get-in db [:remote/event-sync :stages :memory])
          [db']      (rollforward! [(assoc db
                                           :remote/event-sync (cond-> (event-sync/create-state :athens [:memory :server])
                                                                unanswered (assoc-in [:stages :memory] unanswered))
                                           :remote/rollback-tx-data {}
                                           :remote/position {:log-id log-id :seq seq})
                                    db/dsdb])]
      {:db db'
       :fx [[:dispatch [:stage/success-db-load]]]})))


(rf/reg-event-db
  :remote/stop-event-sync
  (fn [db _]
    (dissoc db :remote/event-sync :remote/rollback-tx-data :remote/position)))


(rf/reg-event-fx
  :remote/clear-server-event
  (fn [{db :db} [_ event]]
    {:db (update db :remote/event-sync
                 #(event-sync/remove % :server
                                     (utils/uuid->string (:event/id event))
                                     event))}))


(defn- all-answered-fx
  "For when an answer came: says so when there is no edit left to wait for."
  [db]
  (when (empty? (event-sync/stage-log (:remote/event-sync db) :memory))
    [:dispatch [:remote/all-answered]]))


(def ^:private block-deleted-title
  "This block was deleted while you were typing")


(defn- editing-block
  "Uid and saved text of the block being edited, or nil if it is not in the graph."
  [app-db db]
  (let [uid   (common-db/own-uid (:editing/uid app-db))
        block (when uid (d/entity db [:block/uid uid]))]
    (when block
      {:uid uid :string (:block/string block)})))


(defn- note-deleted-while-editing
  "Remembers the block the user is typing in when a server event deletes it.
  The draft is in the editor, not here, and only reaches us when the editor
  tries to save it, see :remote/block-gone. The user's own deletions do not
  come this way: they are already applied when the server confirms them."
  [app-db was-editing db]
  (if (and was-editing
           (nil? (d/entity db [:block/uid (:uid was-editing)])))
    (assoc app-db :remote/deleted-while-editing was-editing)
    app-db))


;; An editor tried to save text to a block that is not in the graph.
(rf/reg-event-fx
  :remote/block-gone
  (fn [{:keys [db]} [_ {:keys [uid string]}]]
    (let [deleted (:remote/deleted-while-editing db)]
      (when (= uid (:uid deleted))
        (cond-> {:db (dissoc db :remote/deleted-while-editing)}
          (not (or (string/blank? string)
                   (= string (:string deleted))))
          (assoc :fx [[:remote/offer-unsaved-text! {:title block-deleted-title
                                                    :text  string}]]))))))


(defn- refused-text
  "Text the user typed in event that is not in the graph now that the event is gone."
  [db event]
  (->> (graph-ops/extract-atomics (:event/op event))
       (filter #(= :block/save (:op/type %)))
       (map :op/args)
       (remove (fn [{:block/keys [uid string]}]
                 (or (string/blank? string)
                     (= string (:block/string (d/entity db [:block/uid uid]))))))
       (map :block/string)
       (string/join "\n")))


;; For text that has no place in the graph any more. Stays until dismissed: it
;; is the only copy.
(rf/reg-fx
  :remote/offer-unsaved-text!
  (fn [{:keys [title text]}]
    (util/toast (clj->js {:status      "error"
                          :title       title
                          :description text
                          :duration    js/Infinity
                          :action      {:label   "Copy text"
                                        :onClick #(util/copy-to-clipboard! text)}}))))


(rf/reg-event-fx
  :remote/reject-forwarded-event
  (fn [{db :db} [_ event]]
    (log/debug ":remote/reject-forwarded-event event:" (pr-str event))
    (let [;; A rejection carries only the id; what was typed is in our own copy.
          own-event  (get-in db [:remote/event-sync :stages :memory (utils/uuid->string (:event/id event))])
          [db']      (-> [db db/dsdb]
                         rollback!
                         (remove-memory-event! event)
                         rollforward!)
          db''       (undo/forget-edit db' (:event/id event))
          text       (when own-event (refused-text @db/dsdb own-event))]
      {:db db''
       :fx [(all-answered-fx db')
            (when-not (string/blank? text)
              [:remote/offer-unsaved-text!
               {:title (if (= :block-missing (get-in event [:reject/data :reason]))
                         block-deleted-title
                         "Your edit wasn't saved")
                :text  text}])]})))


;; Everyone receives an edit before its sender is told that it was accepted. Only
;; an edit that was already part of the graph we received is still waiting here.
(rf/reg-event-fx
  :remote/event-accepted
  (fn [{:keys [db]} [_ {:event/keys [id seq] :as event}]]
    (when (and (get-in db [:remote/event-sync :stages :memory (utils/uuid->string id)])
               (<= seq (get-in db [:remote/position :seq])))
      (let [[db'] (-> [db db/dsdb]
                      rollback!
                      (remove-memory-event! event)
                      rollforward!)]
        {:db db'
         :fx [(all-answered-fx db')]}))))


(defn current-page-removed?
  [db title]
  (let [route-template     (get-in db [:current-route :template])
        page-title?        (string/starts-with? route-template "/page-t/")
        current-page-title (if page-title?
                             (get-in db [:current-route :path-params :title])
                             (when-let [block-uid (get-in db [:current-route :path-params :id])]
                               (loop [block (common-db/get-block @db/dsdb [:block/uid block-uid])]
                                 (cond
                                   (nil? block)        nil
                                   (:node/title block) (:node/title block)
                                   :else               (recur (common-db/get-parent @db/dsdb [:block/uid (:block/uid block)]))))))]
    (= current-page-title title)))


(defn- apply-forwarded-event
  [db {:event/keys [seq] :as event}]
  (let [;; Check if the current page will be removed before processing the event.
        page-removed (graph-ops/contains-op? (:event/op event) :page/remove)
        page-title   (when page-removed
                       (-> page-removed first :op/args :page/title))
        removed?     (when page-title
                       (current-page-removed? db page-title))
        was-editing  (editing-block db @db/dsdb)
        ;; Process events.
        [db']        (or (promote-event! [db db/dsdb] event)
                         (-> [db db/dsdb]
                             rollback!
                             (add-server-event! event)
                             rollforward!))
        db'          (-> db'
                         (note-deleted-while-editing was-editing @db/dsdb)
                         (assoc-in [:remote/position :seq] seq))]
    {:db db'
     :fx [(all-answered-fx db')
          (when removed?
            [:dispatch-n [[:alert/js (str "This page \"" page-title "\" has being deleted by other player.")]
                          [:navigate :home]]])
          ;; Remove the server event after everything is done.
          [:dispatch [:remote/clear-server-event event]]]}))


(rf/reg-event-fx
  :remote/apply-forwarded-event
  (fn [{:keys [db]} [_ {:event/keys [seq] :as event}]]
    (log/debug ":remote/apply-forwarded-event event:" (pr-str event))
    (let [next-seq (inc (get-in db [:remote/position :seq]))]
      (cond
        (= seq next-seq) (apply-forwarded-event db event)
        ;; We missed one. Connecting again gets everything after our position.
        (> seq next-seq) {:remote/reconnect! nil}))))
