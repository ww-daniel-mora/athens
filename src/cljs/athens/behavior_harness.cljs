(ns athens.behavior-harness
  "A development-build-only observation seam used by the differential
  behavior harness. It deliberately exposes normalized application state,
  not implementation objects or mutable database handles."
  (:require
    [athens.db       :as db]
    [athens.self-hosted.client :as self-hosted-client]
    [athens.undo     :as undo]
    [datascript.core :as d]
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
  "Return non-secret account state for modern-only auth synchronization tests."
  []
  (let [db-value @db/dsdb]
    (->> (d/q '[:find [(pull ?e [:user/uid
                                  :user/email
                                  :user/display-name
                                  :user/role
                                  :user/status
                                  :user/auth-method]) ...]
                :where [?e :user/email]]
              db-value)
         (sort-by :user/email)
         vec)))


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


(defn init!
  []
  (set! (.-__ATHENS_BEHAVIOR__ js/window)
        #js {:snapshot (fn [title-prefix]
                         (clj->js (snapshot title-prefix)))
             :users       (fn [] (clj->js (users)))
             :synced      synced?
             :dropConnection self-hosted-client/close-for-behavior-harness!
             :diagnostics (fn [] (clj->js (diagnostics)))}))
