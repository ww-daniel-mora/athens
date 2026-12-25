(ns athens.behavior-harness
  "A development-build-only observation seam used by the differential
  behavior harness. It deliberately exposes normalized application state,
  not implementation objects or mutable database handles."
  (:require
    [athens.common-db :as common-db]
    [athens.common-events :as common-events]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.db       :as db]
    [athens.events.auth :as events.auth]
    [athens.self-hosted.client :as self-hosted-client]
    [athens.self-hosted.presence.subs :as presence.subs]
    [athens.undo     :as undo]
    [athens.views.notifications.core :as notifications]
    [athens.views.right-sidebar.shared :as right-sidebar]
    [datascript.core :as d]
    [re-frame.core   :as rf]
    [re-frame.db     :as rf-db]))


(declare entity->node)


(defn- ordered-children
  [entity]
  (sort-by :block/order (:block/children entity)))


(defn- property->data
  [property]
  {:key      (some-> property :block/key :node/title)
   :string   (:block/string property)
   :open     (:block/open property)
   :children (mapv entity->node (ordered-children property))})


(defn- entity->node
  [entity]
  (cond-> {:order      (:block/order entity)
           :string     (:block/string entity)
           :open       (:block/open entity)
           :children   (mapv entity->node (ordered-children entity))
           :properties (->> (:block/_property-of entity)
                            (sort-by #(some-> % :block/key :node/title))
                            (mapv property->data))}
    (:node/title entity) (assoc :title (:node/title entity))))


(defn snapshot
  "Return a canonical tree for pages whose title starts with `title-prefix`.
  Generated entity ids, block uids, event metadata, and user/auth entities are
  intentionally absent so upstream and modern implementations are comparable."
  [title-prefix]
  (let [db-value @db/dsdb]
    (->> (d/q '[:find [?e ...]
                :where [?e :node/title _]]
              db-value)
         (map #(d/entity db-value %))
         (filter #(.startsWith (:node/title %) title-prefix))
         (sort-by :node/title)
         (mapv entity->node))))


(defn users
  "Return the non-secret SecureStore directory already loaded into app-db."
  []
  (->> (:users/directory @rf-db/app-db [])
       (sort-by :user/uid)
       vec))


(defn synced?
  "True when all optimistic remote events have been acknowledged. Local DBs do
  not have an event-sync state and are always settled after boot."
  []
  (let [app-db     @rf-db/app-db
        memory-log (get-in app-db [:remote/event-sync :stages :memory])
        server-log (get-in app-db [:remote/event-sync :stages :server])]
    (and (not= false (:db/synced app-db))
         (or (nil? memory-log) (empty? memory-log))
         (or (nil? server-log) (empty? server-log)))))


(defn diagnostics
  "Small, serializable counters for diagnosing harness ordering failures."
  []
  (let [app-db      @rf-db/app-db
        undo-events (->> (::undo/undo app-db)
                         vals
                         (take-last 8)
                         (mapv (fn [[_ event]]
                                 {:id (str (:event/id event))
                                  :op (pr-str (:event/op event))})))]
    {:undo-depth (undo/count-undo app-db)
     :redo-depth (undo/count-redo app-db)
     :connection-status (:connection-status app-db)
     :undo-events undo-events}))


(defn my-notifications-debug
  "The current user's own notification inbox exactly as the popover/
  delivery watcher would see it - display name resolution, inbox lookup,
  and the resulting records - for diagnosing a delivery mismatch without
  guessing which of those three steps is wrong."
  []
  (let [app-db       @rf-db/app-db
        display-name (events.auth/current-user-display-name app-db)
        at-username  (when display-name (str "@" display-name))
        db-value     @db/dsdb
        page-uid     (when at-username (common-db/get-page-uid db-value at-username))
        inbox-doc    (when page-uid (common-db/get-block-property-document db-value [:block/uid page-uid]))
        inbox-uid    (when at-username (notifications/get-inbox-uid-for-user db-value at-username))]
    {:current-user   (:auth/current-user app-db)
     :display-name   display-name
     :at-username    at-username
     :page-uid       page-uid
     :inbox-doc-keys (some-> inbox-doc keys vec)
     :inbox-uid      inbox-uid
     :notifications  (try
                       (when at-username (notifications/my-notifications db-value at-username))
                       (catch :default e
                         {:error (ex-message e)}))}))


(defn reset-right-sidebar!
  "Close the right sidebar and drop its items. They are saved on the user's
  page, which all end-to-end tests share."
  []
  (let [db-value @db/dsdb
        page-uid (common-db/get-page-uid db-value (presence.subs/user-page-value @rf-db/app-db))
        props    (when page-uid
                   (common-db/get-block-property-document db-value [:block/uid page-uid]))]
    (doseq [suffix ["/open?" "/items"]
            :let   [uid (:block/uid (get props (right-sidebar/ns-str suffix)))]
            :when  uid]
      (rf/dispatch-sync
        [:resolve-transact-forward
         (common-events/build-atomic-event
           (graph-ops/build-block-remove-op db-value uid))]))))


(defn init!
  []
  (set! (.-__ATHENS_BEHAVIOR__ js/window)
        #js {:snapshot (fn [title-prefix]
                         (clj->js (snapshot title-prefix)))
             :users       (fn [] (clj->js (users)))
             :synced      synced?
             :resetRightSidebar reset-right-sidebar!
             :dropConnection self-hosted-client/close-for-behavior-harness!
             :diagnostics (fn [] (clj->js (diagnostics)))
             :myNotifications (fn [] (clj->js (my-notifications-debug)))}))
