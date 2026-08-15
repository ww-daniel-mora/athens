(ns athens.types.tasks.shared
  (:require
    [athens.common-db                           :as common-db]
    [athens.common-events.bfs                   :as bfs]
    [athens.dates                                :as dates]
    [athens.reactive :as reactive]
    [re-frame.core :as rf]
    [tick.core                                   :as t]))


;; Create default task statuses configuration

(defn internal-representation-allowed-stauses
  []
  [{:block/string "To Do"}
   {:block/string "Doing"}
   {:block/string "Blocked"}
   {:block/string "Done"}
   {:block/string "Cancelled"}])


(defn internal-representation-allowed-priorities
  []
  [{:block/string "Expedite"}
   {:block/string "P1"}
   {:block/string "P2"}
   {:block/string "P3"}
   {:block/string "Nice to have"}])


(defn find-allowed-priorities
  []
  (let [task-priority-page  (reactive/get-reactive-node-document [:node/title ":task/priority"])
        allowed-prio-blocks (-> task-priority-page
                                :block/properties
                                (get ":property/enum")
                                :block/children)
        allowed-priorities  (map #(select-keys % [:block/uid :block/string]) allowed-prio-blocks)]
    (when-not allowed-prio-blocks
      (rf/dispatch [:graph/update-in [:node/title ":task/priority"] [":property/enum"]
                    (fn [db uid]
                      (when-not (common-db/block-exists? db [:block/uid uid])
                        (bfs/internal-representation->atomic-ops db (internal-representation-allowed-priorities)
                                                                 {:block/uid uid :relation :first})))]))
    (when (seq allowed-priorities)
      allowed-priorities)))


(defn find-allowed-statuses
  []
  (let [task-status-page    (reactive/get-reactive-node-document [:node/title ":task/status"])
        allowed-stat-blocks (-> task-status-page
                                :block/properties
                                (get ":property/enum")
                                :block/children)
        allowed-statuses    (map #(select-keys % [:block/uid :block/string]) allowed-stat-blocks)]
    (when-not allowed-stat-blocks
      (rf/dispatch [:graph/update-in [:node/title ":task/status"] [":property/enum"]
                    (fn [db uid]
                      (when-not (common-db/block-exists? db [:block/uid uid])
                        (bfs/internal-representation->atomic-ops db (internal-representation-allowed-stauses)
                                                                 {:block/uid uid :relation :first})))]))
    (when (seq allowed-statuses)
      allowed-statuses)))


(defn find-status-uid
  [status]
  (->> (filter (fn [allowed-status]
                 (= status (:block/string allowed-status)))
               (find-allowed-statuses))
       first
       :block/uid))


(defn find-priority-uid
  [priority]
  (->> (filter (fn [allowed-priority]
                 (= priority (:block/string allowed-priority)))
               (find-allowed-priorities))
       first
       :block/uid))


(defn create-enum-value!
  "Appends a new allowed value under a property's :property/enum block (e.g.
  \":task/status\" or \":task/priority\"), writing to the same key
  find-allowed-statuses/-priorities (and Kanban board column discovery)
  already reactively read - so the new value shows up everywhere
  automatically, no separate wiring needed.

  The caller supplies uid up front so it can set a task's status/priority
  to the new value immediately, in the same tick, rather than writing then
  waiting on a reactive re-read to resolve the label back to a uid - a race
  the abandoned :property/values attempt in kanban.cljs never had to face,
  since it wrote to a key nothing ever read back (see
  MODERNIZATION_LEARNINGS.md)."
  [property-title value-string uid]
  (rf/dispatch [:graph/update-in [:node/title property-title] [":property/enum"]
                (fn [db prop-uid]
                  (let [existing (->> (common-db/get-block-document db [:block/uid prop-uid])
                                      :block/children
                                      (map :block/string)
                                      set)]
                    (when-not (contains? existing value-string)
                      (bfs/internal-representation->atomic-ops
                        db
                        [{:block/string value-string :block/uid uid}]
                        {:block/uid prop-uid :relation :last}))))]))


(defn format-due-date-for-display
  "Best-effort formatting for :task/due-date. New values (written via
  TaskDatePicker) are always a plain ISO date string and parse/format
  cleanly. Legacy freeform values - garbage text, or old [[Month Day,
  Year]] page-ref strings from before the picker existed - won't parse;
  shown as-is rather than dropped. Picking a real date through the picker
  overwrites a task's due-date with a clean ISO string going forward, so
  this is a self-healing display fallback, not a permanent state."
  [raw-string]
  (or (try
        (when-let [d (some-> raw-string t/date)]
          (t/format dates/US-format d))
        (catch :default _ nil))
      raw-string))


