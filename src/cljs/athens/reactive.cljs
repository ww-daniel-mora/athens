(ns athens.reactive
  "Functions that will reactively update Reagent components when their DataScript data changes.
  Also contains functions to start and stop the reactive watcher.
  Functions in this namespace should be used very deliberately to avoid performance overheads.
  No other namespace should use datascript.core/listen! directly for this purpose - use
  pull/q below instead.

  Replaces the previous posh.reagent-based implementation (denistakeda/posh, last released
  2020, effectively unmaintained - see DEPENDENCY_MODERNIZATION_PLAN.md Phase E) with a small,
  direct implementation on top of datascript.core/listen! and reagent.core/track:

  - A single global tx-report-count ratom is bumped by one datascript listener on every
    transaction against db/dsdb.
  - pull/q wrap their computation in reagent.core/track, which derefs tx-report-count as
    part of that computation - so any component deref'ing @(pull ...)/@(q ...) is
    automatically re-rendered on every db change, and reagent's own track cache means
    repeated calls with the same arguments (from re-renders of the same component) reuse the
    same underlying reaction instead of recomputing/re-registering on every render.

  This intentionally recomputes every active reactive pull/query on every transaction, rather
  than posh's datom-level diffing to only recompute the ones a given tx could plausibly affect.
  At this app's single-conn scale that tradeoff is fine: Reagent's own rendering only actually
  touches the DOM for components whose rendered output changed, so an unnecessary recompute
  that happens to return an unchanged result is cheap, not a redraw."
  (:require
    [athens.common-db :as common-db]
    [athens.db :as db]
    [athens.lib.dates.core :as dates]
    [datascript.core :as d]
    [reagent.core :as r]))


(def ^:private listener-key ::reactive)

(defonce ^:private tx-report-count (r/atom 0))


(defn watch!
  "Watch the global datascript database.
  Also recomputes every active pull/q once: the db may have been replaced while
  unwatched (reset-conn! is not a transaction, so no listener hears of it), and
  without this a freshly loaded graph is not shown until something else writes."
  []
  (d/listen! db/dsdb listener-key (fn [_tx-report] (swap! tx-report-count inc)))
  (swap! tx-report-count inc))


(defn unwatch!
  "Unwatch the global datascript database.
  While unwatched, pull/q keep returning whatever they last computed - they don't throw, they
  just stop updating."
  []
  (d/unlisten! db/dsdb listener-key))


(defn init!
  "Initialize the reactive watcher.
  Must be called before pull/q are used reactively, or they'll return static, non-reactive
  results (see unwatch!)."
  []
  (watch!))


;; Initialization

(init!)


;; Reactive pull/q

(defn- compute*
  [f args]
  @tx-report-count
  (apply f args))


(defn compute
  "Reactive version of (apply f args), for an f that reads db/dsdb itself."
  [f & args]
  @(r/track compute* f args))


;; NB: like the previous posh-based pull, this will not throw on missing ident, and will
;; start returning a value once the entity exists.

(defn- pull*
  [pull-pattern eid]
  @tx-report-count
  (d/pull @db/dsdb pull-pattern eid))


(defn pull
  "Reactive version of datascript.core/pull. conn is accepted for call-site compatibility
  with the previous posh-based signature but is always db/dsdb in this codebase - the actual
  conn watched is fixed at watch!/unwatch! time, not per-call."
  [_conn pull-pattern eid]
  (r/track pull* pull-pattern eid))


(defn- q*
  [query args]
  @tx-report-count
  (apply d/q query @db/dsdb args))


(defn q
  "Reactive version of datascript.core/q. conn is accepted for call-site compatibility with
  the previous posh-based signature but is always db/dsdb in this codebase, same as pull above."
  [query _conn & args]
  (r/track q* query args))


(defn get-reactive-linked-references
  "For node and block page references UI."
  [eid]
  (->> @(pull db/dsdb '[:block/_refs] eid)
       :block/_refs
       (mapv :db/id)
       db/eids->groups))


(defn get-reactive-linked-properties
  "For node page properties references UI."
  [eid]
  (->> @(pull db/dsdb '[:block/_key] eid)
       :block/_key
       (mapv :db/id)
       db/eids->groups))


(defn get-reactive-edited-on-day-blocks
  "For node page edited on references UI."
  [title]
  (let [date     (dates/title-to-date title)
        day      (dates/get-day date 0)
        next-day (dates/get-day date -1)
        start    (-> day :inst inst-ms)
        end      (-> next-day :inst inst-ms)]
    (->> @(q '[:find ?b
               :in $ ?start ?end
               :where
               [?t :time/ts ?ts]
               [(>= ?ts ?start)]
               [(< ?ts ?end)]
               [?e :event/time ?t]
               [?b :block/edits ?e]
               [?b :block/string _]]
             db/dsdb start end)
         (mapv first)
         db/eids->groups)))


(def recursive-properties-document-pull-vector
  '[{:block/_property-of [:block/uid :block/string :block/order :block/refs
                          {:block/key [:node/title]}
                          {:block/edits [{:event/time [:time/ts]
                                          :event/auth [:presence/id]}]}
                          {:block/children ...}
                          {:block/_property-of ...}]}])


(def node-document-pull-vector
  (vec (concat '[:db/id :block/uid :node/title :page/sidebar
                 {:block/children [:block/uid :block/order]}]
               recursive-properties-document-pull-vector)))


(defn get-reactive-node-document
  [id]
  (->> @(pull db/dsdb node-document-pull-vector id)
       common-db/sort-block-children
       common-db/add-property-map))


(def block-document-pull-vector
  (vec (concat '[:db/id :block/uid :block/string :block/open :block/_refs
                 {:block/key [:node/title]}
                 {:block/children [:block/uid :block/order]}
                 {:block/create [{:event/time [:time/ts]}
                                 {:event/auth [:presence/id]}]}
                 {:block/edits [{:event/time [:time/ts]}]}]
               recursive-properties-document-pull-vector)))


(defn get-reactive-block-document
  [id]
  (->> @(pull db/dsdb block-document-pull-vector id)
       common-db/sort-block-children
       common-db/add-property-map))


(defn get-reactive-right-sidebar-item
  [id]
  (->> @(pull db/dsdb '[:db/id :block/uid :block/string :node/title] id)))


(defn get-reactive-parents-recursively
  [id]
  (->> @(pull db/dsdb '[:db/id :node/title :block/uid :block/string
                        {:block/edits [{:event/time [:time/ts]}]}
                        {:block/property-of ...}
                        {:block/_children ...}]
              id)
       db/shape-parent-query))


(defn get-reactive-shortcuts
  []
  (->> @(q '[:find ?order ?title
             :where
             [?e :page/sidebar ?order]
             [?e :node/title ?title]] db/dsdb)
       seq
       (sort-by first)))


(defn get-reactive-block-or-page-by-uid
  [uid]
  @(pull db/dsdb '[:node/title :block/string :db/id] [:block/uid uid]))


(defn reactive-get-entity-type
  "Reactive version of athens.common-db/get-entity-type."
  [eid]
  (->> @(pull db/dsdb '[{:block/_property-of [:block/string {:block/key [:node/title]}]}] eid)
       :block/_property-of
       (some (fn [e]
               (when (-> e :block/key :node/title (= ":entity/type"))
                 (:block/string e))))))


(defn get-reactive-instances-of-key-value
  "Find all blocks that have key-value matching where
  key is a string and value is a string, then find that property block's parent."
  [k v]
  (->> @(q '[:find [?parent ...]
             :in $ ?key ?value
             :where
             [?eid :block/key ?k]
             [?k :node/title ?key]
             [?eid :block/string ?value]
             [?eid :block/property-of ?parent]]
           db/dsdb k v)
       (mapv get-reactive-block-document)))


(defn get-reactive-page-titles
  "Every page title in the graph, sorted - the vocabulary a page-kind
  property's picker searches (athens.types.properties.editors)."
  []
  (->> @(q '[:find [?title ...]
             :where [_ :node/title ?title]]
           db/dsdb)
       sort
       vec))


(defn get-reactive-distinct-values
  "All distinct :block/string values currently set for property key `k`
  anywhere in the graph, reactively - e.g. every :entity/type value that
  exists right now, for populating a dynamic entity-type picker
  (athens.types.query.view) instead of a hardcoded list.
  get-reactive-instances-of-key-value (above) only matches a value
  already known in advance; this enumerates them."
  [k]
  @(q '[:find [?v ...]
        :in $ ?key
        :where
        [?k :node/title ?key]
        [?eid :block/key ?k]
        [?eid :block/string ?v]]
      db/dsdb k))
