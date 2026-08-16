(ns athens.types.tasks.shared
  (:require
    [athens.common-db                           :as common-db]
    [athens.common-events.bfs                   :as bfs]
    [athens.dates                                :as dates]
    [athens.reactive :as reactive]
    [clojure.string                              :as str]
    [re-frame.core :as rf]
    [tick.core                                   :as t]))


(def todo-marker "{{[[TODO]]}}")
(def done-marker "{{[[DONE]]}}")


(defn legacy-todo-string?
  [s]
  (boolean (and s (or (str/includes? s todo-marker) (str/includes? s done-marker)))))


(defn strip-todo-markup
  "Strips a {{[[TODO]]}}/{{[[DONE]]}} marker from a block's raw string,
  returning the clean title text plus the status label the marker implies.
  A plain block with no marker at all just gets its string back verbatim
  as the title with a \"To Do\" default - the same function serves both the
  legacy-content migration and the general \"convert any block to a task\"
  action, so both paths agree on what \"clean\" means."
  [s]
  (cond
    (str/starts-with? s todo-marker) {:title  (str/trim (subs s (count todo-marker)))
                                      :status "To Do"}
    (str/starts-with? s done-marker) {:title  (str/trim (subs s (count done-marker)))
                                      :status "Done"}
    ;; Marker isn't always at the very start (e.g. typed mid-sentence) -
    ;; fall back to removing it wherever it is rather than leaving the
    ;; whole string untouched. Collapse the double space that removal
    ;; leaves behind at that spot (trim only handles the string's own
    ;; ends, not an internal gap).
    (str/includes? s todo-marker)    {:title  (-> s (str/replace todo-marker "") (str/replace #"  +" " ") str/trim)
                                      :status "To Do"}
    (str/includes? s done-marker)    {:title  (-> s (str/replace done-marker "") (str/replace #"  +" " ") str/trim)
                                      :status "Done"}
    :else                            {:title s :status "To Do"}))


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


(defn find-task-tags
  "Reads a task's :task/tags children (one child block per tag, in order)
  as a plain vector of tag strings. Each child's own :block/string is a
  real [[page]] reference (e.g. \"[[roadmap]]\"), not bare text - tags are
  real Athens pages, not disconnected strings, so a tag has an actual page
  with genuine Linked References showing every task (or anything else)
  that references it, discoverable via All Pages like any other page, the
  same way [[links]] and #hashtags already work everywhere else in this
  app. Unlike status/priority, tags still have no shared :property/enum
  vocabulary to seed centrally - each task's tags are just that task's own
  children, each one independently a real page reference.

  reactive/get-reactive-block-document's own :block/children pull is
  deliberately shallow ([:block/uid :block/order] only, no :block/string -
  nested blocks normally re-fetch their own content separately), so a
  second reactive fetch per child is needed to get its real string -
  confirmed live: reading :block/string straight off the shallow children
  list returned nil for every tag, rendering as empty chips. Same two-hop
  pattern task-el already uses to resolve :task/priority's label."
  [task-uid]
  (let [task-block (reactive/get-reactive-block-document [:block/uid task-uid])
        tags-uid   (-> task-block :block/properties (get ":task/tags") :block/uid)]
    (if tags-uid
      (->> (reactive/get-reactive-block-document [:block/uid tags-uid])
           :block/children
           (mapv (fn [{:block/keys [uid]}]
                   (let [raw (:block/string (reactive/get-reactive-block-document [:block/uid uid]))]
                     ;; Falls back to the raw string for tags written
                     ;; before this change (plain text, no [[]] wrapper) -
                     ;; strip-markup returns nil rather than the original
                     ;; when the wrapper isn't present, and a real tag
                     ;; still needs to display (just without navigation)
                     ;; rather than silently vanishing.
                     (or (common-db/strip-markup raw "[[" "]]") raw)))))
      [])))


(defn find-all-known-tags
  "Every distinct tag string used across every task in the graph, sorted -
  the vocabulary TaskTagsInput searches against while typing. Unlike
  status/priority (a single shared :property/enum list read by
  find-allowed-statuses/-priorities), tags have no such seeded vocabulary
  node - this derives one on the fly from every task instance's own
  find-task-tags, the same reactive/get-reactive-instances-of-key-value
  pattern left_sidebar/tasks.cljs's my-tasks already uses to find every
  task in the first place."
  []
  (->> (reactive/get-reactive-instances-of-key-value ":entity/type" "[[athens/task]]")
       (mapcat (fn [task] (find-task-tags (:block/uid task))))
       distinct
       sort
       vec))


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


