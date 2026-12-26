(ns athens.common-events.resolver.undo
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.common.logging                :as log]
    [clojure.pprint                       :as pp]
    [datascript.core :as d]))


(defn undo?
  [event]
  (-> event :event/op :op/trigger :op/undo))


(defn- restore-shortcut
  [evt-db title]
  (let [new-op            (atomic-graph-ops/make-shortcut-new-op title)
        neighbors         (common-db/get-shortcut-neighbors evt-db title)
        neighbor-position (common-db/flip-neighbor-position neighbors)
        move-op           (cond neighbors
                                (atomic-graph-ops/make-shortcut-move-op title neighbor-position))]
    (cond-> [new-op]
      neighbor-position (conj move-op))))


(defn- untouched?
  "Whether a block still is what the event left, `left` being the graph after it. The
  event can have deleted it too, and then undoing brings it back."
  [db left uid]
  (= (common-db/get-block-string db uid) (common-db/get-block-string @left uid)))


(defn- only-ours?
  "Whether a thing holds nothing but what the event left in it, so that it can go
  without taking what someone else wrote."
  [db left uid uid-then]
  (let [ours (into #{uid} (common-db/uids-below @left uid-then))]
    (every? #(and (ours %) (untouched? db left %))
            (cons uid (common-db/uids-below db uid)))))


(defn- linked-by
  "The uids of what links to this page."
  [db title]
  (into #{}
        (map #(common-db/v-by-ea db (:db/id %) :block/uid))
        (:block/_refs (common-db/get-page db [:node/title title]))))


(defn- restore-texts
  "The ops that write again the texts that these blocks had, where the event changed
  them to turn links into plain text. What someone wrote there since stays."
  [db evt-db left uids]
  (for [uid   uids
        :let  [string (common-db/get-block-string evt-db uid)]
        :when (and string (untouched? db left uid))]
    (atomic-graph-ops/make-block-save-op uid string)))


(defn- restore-links
  "The ops that make links again of what linked to any of these blocks or pages, or to
  what is in them."
  [db evt-db left uids]
  (let [gone (into #{} (mapcat #(cons % (common-db/uids-below evt-db %))) uids)]
    (->> gone
         (mapcat #(:block/_refs (common-db/get-block evt-db [:block/uid %])))
         (map #(common-db/v-by-ea evt-db (:db/id %) :block/uid))
         distinct
         (remove gone)
         (restore-texts db evt-db left))))


;; Impl according to https://github.com/athensresearch/athens/blob/main/doc/adr/0021-undo-redo.md#approach
(defmulti resolve-atomic-op-to-undo-ops
  "The ops that undo `op`. `db` is the graph now, `evt-db` the one that the op changed,
  and `left` a delay of the one that its whole event left."
  (fn [_db _evt-db _left op] (:op/type op)))


(defmethod resolve-atomic-op-to-undo-ops :block/save
  [db evt-db left {:op/keys [args]}]
  (let [{:block/keys [uid]}    args
        {:block/keys [string]} (common-db/get-block evt-db [:block/uid uid])]
    ;; if block wasn't present in `event-db`
    (if (and string (untouched? db left uid))
      [(graph-ops/build-block-save-op db uid string)]
      [])))


(defmethod resolve-atomic-op-to-undo-ops :block/remove
  [db evt-db left {:op/keys [args]}]
  (let [{:block/keys [uid]} args
        position            (common-db/get-position evt-db uid)
        repr                [(common-db/get-internal-representation evt-db [:block/uid uid])]
        repr-ops            (bfs/internal-representation->atomic-ops evt-db repr position)]
    (vec (concat repr-ops (restore-links db evt-db left [uid])))))


(defmethod resolve-atomic-op-to-undo-ops :block/move
  [_ evt-db _left {:op/keys [args]}]
  (let [{:block/keys [uid]}       args
        position                  (common-db/get-position evt-db uid)]
    [(atomic-graph-ops/make-block-move-op uid position)]))


(defmethod resolve-atomic-op-to-undo-ops :block/open
  [_db evt-db _left {:op/keys [args]}]
  (let [{:block/keys [uid]}    args
        {:block/keys [open]} (common-db/get-block evt-db [:block/uid uid])]
    [(atomic-graph-ops/make-block-open-op uid (not (false? open)))]))


(defmethod resolve-atomic-op-to-undo-ops :block/new
  [db evt-db left {:op/keys [args]}]
  (let [{:block/keys [uid]} args]
    (cond
      ;; Making a block that is there moves it.
      (common-db/e-by-av evt-db :block/uid uid)
      [(atomic-graph-ops/make-block-move-op uid (common-db/get-position evt-db uid))]

      (only-ours? db left uid uid)
      [(atomic-graph-ops/make-block-remove-op uid)]

      :else
      [])))


(defmethod resolve-atomic-op-to-undo-ops :page/remove
  [db evt-db left {:op/keys [args]}]
  (let [{:page/keys [title]} args
        {sidebar :page/sidebar
         uid     :block/uid}      (common-db/get-page-document evt-db [:node/title title])
        page-repr                 [(common-db/get-internal-representation evt-db (:db/id (d/entity evt-db [:node/title title])))]
        repr-ops                  (bfs/internal-representation->atomic-ops evt-db page-repr nil)
        shortcut-ops              (when sidebar
                                    (restore-shortcut evt-db title))]
    (vec (concat repr-ops (restore-links db evt-db left [uid]) shortcut-ops))))


(defmethod resolve-atomic-op-to-undo-ops :page/rename
  [db _event-db _left {:op/keys [args]}]
  (let [from-title (:page/title args)
        to-title   (get-in args [:target :page/title])
        reverse-op (graph-ops/build-page-rename-op db to-title from-title)]
    [reverse-op]))


(defmethod resolve-atomic-op-to-undo-ops :page/merge
  [db evt-db left {:op/keys [args]}]
  (let [{from :page/title}      args
        {children :block/children
         sidebar  :page/sidebar
         backrefs :block/_refs} (common-db/get-page evt-db [:node/title from])
        page-new                (atomic-graph-ops/make-page-new-op from)
        save-ops                (->> backrefs
                                     (map #(common-db/v-by-ea evt-db (:db/id %) :block/uid))
                                     (restore-texts db evt-db left))
        move-ops                (->> children
                                     (sort-by :block/order)
                                     (map :block/uid)
                                     ;; Not those that someone deleted since.
                                     (filter #(or (common-db/e-by-av db :block/uid %)
                                                  (not (common-db/e-by-av @left :block/uid %))))
                                     (map #(atomic-graph-ops/make-block-move-op % {:page/title from
                                                                                   :relation   :last})))
        shortcut-ops            (when sidebar
                                  (restore-shortcut evt-db (:page/title args)))]
    (vec (concat [page-new] move-ops save-ops shortcut-ops))))


(defmethod resolve-atomic-op-to-undo-ops :page/new
  [db evt-db left {:op/keys [args]}]
  (let [{:page/keys [title]} args
        uid                  (common-db/get-page-uid db title)]
    ;; Making a page that is there does nothing.
    (if (and uid
             (not (common-db/e-by-av evt-db :node/title title))
             (only-ours? db left uid (common-db/get-page-uid @left title))
             (every? (linked-by @left title) (linked-by db title)))
      [(atomic-graph-ops/make-page-remove-op title)]
      [])))


(defmethod resolve-atomic-op-to-undo-ops :shortcut/new
  [_db _evt-db _left {:op/keys [args]}]
  (let [{:page/keys [title]} args]
    [(atomic-graph-ops/make-shortcut-remove-op title)]))


(defmethod resolve-atomic-op-to-undo-ops :shortcut/remove
  [_db evt-db _left {:op/keys [args]}]
  (restore-shortcut evt-db (:page/title args)))


(defmethod resolve-atomic-op-to-undo-ops :shortcut/move
  [_db evt-db _left {:op/keys [args]}]
  (let [{moved-title :page/title} args
        neighbors                 (common-db/get-shortcut-neighbors evt-db moved-title)
        neighbor-position         (common-db/flip-neighbor-position neighbors)
        move-op                   (atomic-graph-ops/make-shortcut-move-op moved-title neighbor-position)]
    [move-op]))


(defn- graphs-before
  "The graph that each of the ops changed, given the one before the first. Lazy: a
  graph is worked out when it is asked for."
  [evt-db ops]
  (reductions (fn [db op]
                (:db (atomic-resolver/apply-event db (common-events/build-atomic-event op))))
              evt-db
              ops))


(defn- of-new-block?
  "Whether an op writes to a block that is not in the graph. Undoing takes that block
  away, so what was in it does not matter."
  [db {:op/keys [type args]}]
  (and (#{:block/save :block/open} type)
       (not (common-db/e-by-av db :block/uid (:block/uid args)))))


(defn- names
  "The uids and titles in what an op is told, but for the text."
  [{:op/keys [args]}]
  (filter string? (tree-seq coll? seq (dissoc args :block/string))))


(defn- first-to-name
  "Those of the ops that make a block or page that neither the graph nor an earlier op
  has."
  [db ops]
  (first (reduce (fn [[found named] {:op/keys [type args] :as op}]
                   (let [[attribute made] (case type
                                            :block/new [:block/uid (:block/uid args)]
                                            :page/new  [:node/title (:page/title args)]
                                            nil)]
                     [(cond-> found
                        (and made (not (named made)) (not (common-db/e-by-av db attribute made))) (conj op))
                      (into named (names op))]))
                 [#{} #{}]
                 ops)))


;; The last op is undone first, each back to the graph that it found: a place such as
;; "after that block" is only right in the graph it was read from.
(defmethod resolve-atomic-op-to-undo-ops :composite/consequence
  [db evt-db left op]
  (let [ops    (graph-ops/extract-atomics op)
        graphs (graphs-before evt-db ops)
        makes? (first-to-name evt-db ops)]
    (into []
          (comp (remove (fn [[_ op]] (of-new-block? evt-db op)))
                (mapcat (fn [[i op]]
                          ;; A paste makes thousands of blocks. Each is just taken away.
                          (resolve-atomic-op-to-undo-ops db (if (makes? op) evt-db (nth graphs i)) left op))))
          (reverse (map-indexed vector ops)))))


;; TODO: should there be a distinction between undo and redo?
(defn build-undo-event
  "The event that undoes `event`, which changed the graph `evt-db`, in the graph `db`.
  What others wrote since stays, so the new event can do less, or nothing at all: see
  `nothing?`."
  [db evt-db {:event/keys [id type op] :as event}]
  (log/debug "build-undo-event\n"
             (with-out-str
               (pp/pprint event)))
  (if-not (contains? #{:op/atomic} type)
    (throw (ex-info "Cannot undo non-atomic event" event))
    (let [left     (delay (:db (atomic-resolver/apply-event evt-db event)))
          undo-ops (->> op
                        (resolve-atomic-op-to-undo-ops db evt-db left)
                        (composite/make-consequence-op {:op/undo id})
                        common-events/build-atomic-event)]
      (log/debug "undo-ops:\n"
                 (with-out-str
                   (pp/pprint undo-ops)))
      undo-ops)))


(defn nothing?
  "Whether an event does nothing."
  [{:event/keys [op]}]
  (empty? (graph-ops/extract-atomics op)))
