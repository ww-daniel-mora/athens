(ns athens.common-events.resolver.atomic
  (:require
    [athens.common-db                       :as common-db]
    [athens.common-events.graph.composite   :as composite]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.common-events.resolver.order    :as order]
    [athens.common-events.resolver.position :as position]
    [athens.common.logging                  :as log]
    [athens.common.tracing                  :as tracing]
    [athens.common.utils                    :as utils]
    [athens.lib.dates.core :as dates]
    [clojure.pprint                         :as pp]
    [clojure.string                         :as string]
    [datascript.core                        :as d]))


(defmulti resolve-atomic-op-to-tx
  "Resolves ⚛️ Atomic Graph Ops to TXs."
  (fn [_db event _event-ref] (:op/type event)))


(defn authenticated-sender
  "The ONE sanctioned way for a resolver to learn 'who sent this event' -
  every op that needs to attribute an entity to its sender (an uploaded
  asset's owner, and any
  future one) must call this, never read an identity-shaped value
  (a `:user/uid`-ish field naming who performed the action) out of
  op/args directly. op/args is client-authored, schema-valid data that
  flows through a generic op-submission surface
  (graph_api.clj's submit-op!, gated only by role, not by sender
  identity) - trusting a self-claim there is exactly the shape of gap
  this rule closes (see IDENTITY_SURFACE.edn).
  Safe to call here because resolve-transact! always transacts the event
  entity (carrying :event/user, stamped server-side via
  common-events/add-user-uid) before any atomic op is resolved - db
  already reflects it by the time this runs.
  Throws if absent: a resolver calling this always NEEDS a sender, so a
  missing one is a caller bug (an event built without add-user-uid
  reaching a resolver that requires it), not a recoverable case."
  [db event-ref]
  (or (:event/user (d/entity db event-ref))
      (throw (ex-info "No authenticated sender for this event." {:event-ref event-ref}))))


(defmethod resolve-atomic-op-to-tx :block/new
  [db {:op/keys [args]} event-ref]
  (let [{:block/keys [uid position]} args]
    (if (common-db/block-exists? db [:block/uid uid])
      ;; Treast :block/new on an existing block as a :block/move instead.
      (resolve-atomic-op-to-tx db {:op/type :block/move
                                   :op/args args}
                               event-ref)
      (let [new-block   {:block/uid    uid
                         :block/string ""
                         :block/open   true
                         :block/create event-ref
                         :block/edits  event-ref}
            position-tx (condp = (position/position-type position)
                          :child    (position/add-child db uid position event-ref)
                          :property (position/add-property db uid position event-ref)
                          (throw (ex-info "Can't determine position type for :block/new" position)))
            tx-data     (into [new-block] position-tx)]
        tx-data))))


(defn- assert-block-exists!
  "Throws unless uid is in db.
  DataScript creates an entity when a map with an unknown unique id is
  transacted, so without this an edit to a block that someone else has just
  deleted would bring it back with no parent, where nobody can see it."
  [db uid op-type]
  (when-not (common-db/e-by-av db :block/uid uid)
    (throw (ex-info "Block does not exist." {:block/uid uid
                                             :op/type   op-type
                                             :reason    :block-missing}))))


(defn- assert-page-exists!
  "Throws unless there is a page `title`. Writing to one that is not there would
  create a page without a uid, which nothing can hold on to."
  [db title op-type]
  (when-not (common-db/e-by-av db :node/title title)
    (throw (ex-info "Page does not exist." {:page/title title
                                            :op/type    op-type
                                            :reason     :page-missing}))))


(defn- assert-text-was!
  "Throws when the block has another text than `was`, the one its sender read."
  [db uid was op-type]
  (when-not (= was (or (common-db/v-by-ea db [:block/uid uid] :block/string) ""))
    (throw (ex-info "The block has another text now." {:block/uid uid
                                                       :op/type   op-type
                                                       :reason    :block-changed}))))


;; This is Atomic Graph Op, there is also composite version of it
(defmethod resolve-atomic-op-to-tx :block/save
  [db {:op/keys [args]} event-ref]
  (let [{:block/keys [uid string was]} args]
    (assert-block-exists! db uid :block/save)
    (when was
      (assert-text-was! db uid was :block/save))
    [{:block/uid    uid
      :block/string string
      :block/edits  event-ref}]))


(defmethod resolve-atomic-op-to-tx :block/open
  [db {:op/keys [args]} event-ref]
  (log/debug "atomic-resolver :block/open args:" (pr-str args))
  (assert-block-exists! db (:block/uid args) :block/open)
  (let [{:block/keys [uid open?]} args
        block-eid                 (common-db/e-by-av db :block/uid uid)
        current-open?             (when (int? block-eid)
                                    (common-db/v-by-ea db block-eid :block/open))]
    (if (= current-open? open?)
      (do
        (log/info ":block/open already at desired state, :block/open" open?)
        [])
      [{:block/uid   uid
        :block/open  open?
        :block/edits event-ref}])))


(defmethod resolve-atomic-op-to-tx :block/move
  [db {:op/keys [args]} event-ref]
  (log/debug "atomic-resolver :block/move args:" (pr-str args))
  (assert-block-exists! db (:block/uid args) :block/move)
  (let [{:block/keys [uid position]} args
        _valid-block-uid             (when (common-db/get-page-title db uid)
                                       (throw (ex-info "Block to be moved is a page, cannot move pages." args)))
        _next-to-itself              (when (= uid (:block/uid position))
                                       (throw (ex-info "Cannot move a block under or next to itself." args)))
        [_ new-parent-uid]           (common-db/position->uid+parent db position)
        {old-parent-uid :block/uid}  (common-db/get-parent db [:block/uid uid])
        ;; The new parent itself counts too: next to a direct child, it is the
        ;; block being moved.
        _move-parent-to-child        (when (or (= new-parent-uid uid)
                                               ((set (common-db/get-parent-eids db [:block/uid new-parent-uid]))
                                                [:block/uid uid]))
                                       (throw (ex-info "Cannot move parent under own children." args)))
        same-parent?                 (= new-parent-uid old-parent-uid)
        old-position-type            (-> (common-db/get-position db uid)
                                         position/position-type)
        new-position-type            (position/position-type position)
        updated-block'               {:block/uid uid
                                      :block/edits event-ref}
        position-tx                  (condp = [old-position-type new-position-type]
                                       [:child :child]
                                       (if same-parent?
                                         (position/move-child-within
                                           db old-parent-uid uid position event-ref)
                                         (concat (position/remove-child db uid old-parent-uid event-ref)
                                                 (position/add-child db uid position event-ref)))

                                       [:child :property]
                                       (concat
                                         (position/remove-child db uid old-parent-uid event-ref)
                                         (position/add-property db uid position event-ref))

                                       [:property :child]
                                       (concat
                                         (position/remove-property db uid old-parent-uid event-ref)
                                         (position/add-child db uid position event-ref))

                                       [:property :property]
                                       ;; No need to remove previous name, schema ensures
                                       ;; a block has a single name.
                                       (position/add-property db uid position event-ref)

                                       ;; Couldn't determine the previous position type.
                                       ;; Maybe it's an orphan block? Anyway, just add it as the new type.
                                       [nil :child]
                                       (position/add-child db uid position event-ref)

                                       [nil :property]
                                       (position/add-property db uid position event-ref))]
    (into [updated-block'] position-tx)))


(defmethod resolve-atomic-op-to-tx :block/remove
  [db {:op/keys [args]} event-ref]
  (let [{:block/keys [uid]}   args
        block-exists?         (common-db/e-by-av db :block/uid uid)
        block                 (when block-exists?
                                (common-db/get-block db [:block/uid uid]))
        parent-eid            (when block-exists?
                                (common-db/get-parent-eid db [:block/uid uid]))
        parent-uid            (when parent-eid
                                (common-db/v-by-ea db parent-eid :block/uid))
        ;; Reorder parent children if needed.
        children-tx           (position/remove-child db uid parent-uid event-ref)
        retract-parents-child (when parent-uid
                                [:db/retract [:block/uid parent-uid] :block/children [:block/uid uid]])
        retract-uid           (when block-exists?
                                (common-db/retract-uid-recursively-tx db event-ref uid))
        txs                   (when block-exists?
                                (into (into (cond-> []
                                              parent-uid (conj retract-parents-child))
                                            children-tx)
                                      retract-uid))]
    (log/debug ":block/remove block-uid:" (pr-str uid)
               "\nblock:" (with-out-str
                            (pp/pprint block))
               "\nparent-eid:" (pr-str parent-eid)
               "\nparent-uid:" (pr-str parent-uid)
               "\nretract-uid:" (pr-str retract-uid)
               "\nresolved to txs:" (with-out-str
                                      (pp/pprint txs)))
    txs))


(defn- page-uid-for
  "Uid of the page `title` that the event at `event-ref` creates.

   Every client, the server and every replay of the event log resolve the
   same event for themselves, so the uid may only depend on the event. One
   event can create several pages, hence the title."
  [event-ref title]
  (let [event-uid (str (if (map? event-ref)
                         (:event/uid event-ref)
                         (second event-ref)))]
    ;; `hash` of a string is the same in Clojure and ClojureScript.
    (str (subs event-uid (max 0 (- (count event-uid) 9)))
         "-"
         (bit-and (hash title) 0x7fffffff))))


(defn- day-uid
  "The uid of the day that `title` names, or nil."
  [title]
  (-> title dates/title-to-date (dates/get-day 0) :uid))


(defmethod resolve-atomic-op-to-tx :page/new
  [db {:op/keys [args]} event-ref]
  (let [{:page/keys [title uid]} args
        page-exists?         (common-db/e-by-av db :node/title title)
        page-uid             (or uid
                                 (day-uid title)
                                 (page-uid-for event-ref title))
        page                 {:node/title     title
                              :block/uid      page-uid
                              :block/children []
                              :block/create   event-ref
                              :block/edits    event-ref}]
    ;; A map with a uid that is taken updates that entity: this renames the page that
    ;; has it. `check-new-event` refuses that.
    (if page-exists? [] [page])))


(defmethod resolve-atomic-op-to-tx :page/rename
  [db {:op/keys [args]} event-ref]
  (let [old-name           (-> args :page/title)
        new-name           (-> args :target :page/title)
        page-eid           (common-db/e-by-av db :node/title old-name)
        page-exists?       (int? page-eid)
        page               (when page-exists?
                             (common-db/get-block db [:node/title old-name]))
        linked-refs        (common-db/get-linked-refs-by-page-title db old-name)
        new-linked-refs    (common-db/map-new-refs linked-refs old-name new-name)
        updated-page       (when page-exists?
                             {:db/id      [:block/uid (:block/uid page)]
                              :node/title new-name
                              :block/edits event-ref})
        txs                (concat [updated-page] new-linked-refs)]
    (cond
      (not page-exists?)
      (throw (ex-info "Page you've tried to rename doesn't exist." args))

      (and (not= old-name new-name) (common-db/e-by-av db :node/title new-name))
      (throw (ex-info "There already is a page with that title. Merge the two instead." args))

      :else
      txs)))


(defn- in-order
  "The tx-data of several steps, each a function of the db that the steps before
  it leave behind."
  [db & steps]
  (:tx (reduce (fn [{:keys [db tx]} step]
                 (let [step-tx (vec (step db))]
                   {:db (d/db-with db step-tx)
                    :tx (into tx step-tx)}))
               {:db db :tx []}
               steps)))


(defn- property-uids-named
  "Uids of the properties, on any block or page, that are named `title`."
  [db title]
  (sort (d/q '[:find [?uid ...]
               :in $ ?title
               :where
               [?key :node/title ?title]
               [?property :block/key ?key]
               [?property :block/uid ?uid]]
             db title)))


(defn- remove-block-step
  "Step for in-order that removes the block, unless an earlier step removed it
  along with one it was in."
  [uid event-ref]
  (fn [db]
    (when (common-db/e-by-av db :block/uid uid)
      (common-db/retract-uid-recursively-tx db event-ref uid))))


(defmethod resolve-atomic-op-to-tx :page/merge
  [db {:op/keys [args]} event-ref]
  (let [from-name     (-> args :page/title)
        to-name       (-> args :target :page/title)
        from-uid      (common-db/get-page-uid db from-name)
        ;; Whatever has a property of both names keeps the one it has under the
        ;; new name.
        name-property (fn [uid]
                        (fn [db]
                          (when-let [owner (common-db/get-parent db [:block/uid uid])]
                            (if (get-in owner [:block/properties to-name])
                              ((remove-block-step uid event-ref) db)
                              [[:db/add [:block/uid uid] :block/key [:node/title to-name]]]))))
        move-child    (fn [uid]
                        #(concat (position/remove-child % uid from-uid event-ref)
                                 (position/add-child % uid {:page/title to-name :relation :last} event-ref)))
        move-property (fn [[title {:block/keys [uid]}]]
                        (fn [db]
                          (if (get-in (common-db/get-page db [:node/title to-name]) [:block/properties title])
                            ((remove-block-step uid event-ref) db)
                            (position/add-property db uid {:page/title to-name
                                                           :relation   {:page/title title}} event-ref))))]
    (log/debug ":page/merge args:" (pr-str args))
    (when (= from-name to-name)
      (throw (ex-info "Cannot merge a page into itself." args)))
    (assert-page-exists! db from-name :page/merge)
    (assert-page-exists! db to-name :page/merge)
    (in-order db
              (fn [db]
                (common-db/map-new-refs (common-db/get-linked-refs-by-page-title db from-name) from-name to-name))
              (fn [db]
                (apply in-order db (map name-property (property-uids-named db from-name))))
              (fn [db]
                (apply in-order db (map move-child (common-db/get-children-uids db [:node/title from-name]))))
              (fn [db]
                (->> (common-db/get-page db [:node/title from-name])
                     :block/properties
                     (sort-by key)
                     (map move-property)
                     (apply in-order db)))
              (constantly [[:db/retractEntity [:node/title from-name]]]))))


(defmethod resolve-atomic-op-to-tx :page/remove
  [db {:op/keys [args]} event-ref]
  (log/debug "atomic-resolver: :page/remove: " (pr-str args))
  (let [{:page/keys [title]} args
        page-uid             (common-db/get-page-uid db title)]
    (if page-uid
      ;; The page goes last. Text that mentions it is also rewritten in its own
      ;; blocks, and writing to a block that is already gone brings it back.
      (apply in-order db
             (fn [db]
               (common-db/unlink-page-tx db page-uid))
             (map #(remove-block-step % event-ref)
                  (concat (property-uids-named db title) [page-uid])))
      [])))


(defn- place-shortcut-tx
  [db title relation target]
  (let [items (into {} (map (juxt :node/title :page/sidebar)) (common-db/get-sidebar-elements db))]
    (for [[title k] (order/place items title relation target)]
      {:node/title   title
       :page/sidebar k})))


(defmethod resolve-atomic-op-to-tx :shortcut/new
  [db {:op/keys [args]} _event-ref]
  (assert-page-exists! db (:page/title args) :shortcut/new)
  (place-shortcut-tx db (:page/title args) :last nil))


(defmethod resolve-atomic-op-to-tx :shortcut/remove
  [db {:op/keys [args]} _event-ref]
  [[:db/retract [:block/uid (common-db/get-page-uid db (:page/title args))] :page/sidebar]])


(defmethod resolve-atomic-op-to-tx :shortcut/move
  [db {:op/keys [args]} _event-ref]
  (assert-page-exists! db (:page/title args) :shortcut/move)
  (let [{:keys [relation] target :page/title} (:shortcut/position args)]
    (place-shortcut-tx db (:page/title args) relation target)))


(defmethod resolve-atomic-op-to-tx :asset/create
  [db {:op/keys [args]} event-ref]
  (let [{:asset/keys [hash filename content-type size]} args
        uploader-uid                                    (authenticated-sender db event-ref)]
    [{:asset/hash         hash
      :asset/filename     filename
      :asset/content-type content-type
      :asset/size         size
      :asset/uploader     uploader-uid
      :asset/created      event-ref}]))


(defmethod resolve-atomic-op-to-tx :composite/consequence
  [_db composite _event-ref]
  (throw (ex-info "Can't resolve Composite Graph Operation, only Atomic Graph Ops are allowed."
                  (select-keys composite [:op/type :op/trigger]))))


(defn resolve-to-tx
  "This expects either Semantic Events or Atomic Graph Ops, but not Composite Graph Ops.
  Call location should break up composites into atomic ops and call this multiple times,
  once per atomic operation."
  ([db event]
   ;; If there's no event-ref, use a stable stub entity instead of {}. This should only
   ;; happen in tests, but an empty map has no identifying attribute of its own, so
   ;; DataScript (1.4+) rejects it as a tempid used only as a value elsewhere in the tx.
   ;; Reusing the same :event/uid value keeps it a real, upsert-able entity across calls.
   (resolve-to-tx db event {:event/uid "test-only-event-ref"}))
  ([db {:event/keys [type op] :as event} event-ref]
   (if (or (contains? #{:op/atomic} type)
           (:op/atomic? event))
     (resolve-atomic-op-to-tx db (if (:op/atomic? event) event op) event-ref)
     (throw (ex-info "Can't resolve event, only Atomic Graph Ops are allowed." event)))))


(defn resolve-event-tx
  [{:event/keys [id create-time presence-id user-uid]}]
  (let [uid (str id)
        ref [:event/uid uid]
        tx [(merge {:event/uid uid}
                   (when create-time {:event/time {:time/ts create-time}})
                   (when presence-id {:event/auth {:presence/id presence-id}})
                   (when user-uid {:event/user user-uid}))]]
    [tx ref]))


(defn- apply-event*
  [db event middleware?]
  (let [[event-tx event-ref] (resolve-event-tx event)
        transact             (fn [acc tx]
                               (let [{:keys [db-after tx-data]}
                                     (if middleware?
                                       (common-db/with-upkeep (:db acc) tx)
                                       (d/with (:db acc) tx))]
                                 {:db      db-after
                                  :tx-data (into (:tx-data acc) tx-data)}))]
    ;; Each atomic op resolves against the result of the one before it. A
    ;; composite (e.g. Board's :graph/update-in) holds several; a span for each
    ;; shows which one took the time.
    (reduce (fn [acc atomic]
              (tracing/span (keyword "athens.resolve" (name (or (:op/type atomic) :unknown)))
                (transact acc (resolve-to-tx (:db acc) atomic event-ref))))
            (transact {:db db :tx-data []} event-tx)
            (if (graph-ops/atomic-composite? event)
              (graph-ops/extract-atomics event)
              [event]))))


(defn apply-event
  "The db that `event` makes of `db`, as {:db :tx-data}. Throws, having changed
  nothing, when any part of the event does not resolve.

  The browser, the server and a replay of the log all apply events through
  this. They only agree if the result depends on nothing but the arguments.

  With `middleware?` false, links and orders are left as the ops wrote them."
  ([db event]
   (apply-event db event true))
  ([db event middleware?]
   #?(:cljs (apply-event* db event middleware?)
      ;; Not an Exception, so nobody who handles an event that fails would see it.
      :clj  (try
              (apply-event* db event middleware?)
              (catch StackOverflowError ex
                (throw (ex-info "This change is nested too deep" {:type :too-large} ex)))))))


(defn- check-uids
  "Throws when an op creates a page with a uid that another page or block has, or when an
  op for a block is for a page. Each op is checked against what the ones before it do."
  [db ops]
  (let [uid-of  (fn [{:keys [pages]} title]
                  (if (contains? pages title) (pages title) (common-db/get-page-uid db title)))
        kind-of (fn [{:keys [kinds]} uid]
                  (cond
                    (contains? kinds uid)                 (kinds uid)
                    (common-db/get-page-title db uid)     :page
                    (common-db/e-by-av db :block/uid uid) :block))
        check   (fn [state {:op/keys [type args]}]
                  (let [{:page/keys [title] :block/keys [uid] :keys [target]} args]
                    (case type
                      :page/new
                      (let [uid (or (:page/uid args) (day-uid title))]
                        (cond
                          (uid-of state title)
                          state

                          (and uid (or (string/blank? uid) (kind-of state uid)))
                          (throw (ex-info "Can't create the page: its uid belongs to another page or block."
                                          {:page/title title
                                           :block/uid  uid
                                           :op/type    type
                                           :reason     :uid-taken}))

                          ;; Without a uid it gets one from the event, which nothing has.
                          :else
                          (-> state
                              (assoc-in [:pages title] (or uid ::from-event))
                              (assoc-in [:kinds uid] :page))))

                      :page/rename
                      (-> state
                          (assoc-in [:pages title] nil)
                          (assoc-in [:pages (:page/title target)] (uid-of state title)))

                      (:page/remove :page/merge)
                      (-> state
                          (assoc-in [:pages title] nil)
                          (assoc-in [:kinds (uid-of state title)] nil))

                      (:block/new :block/save :block/open :block/move :block/remove)
                      (if (= :page (kind-of state uid))
                        (throw (ex-info "This is a page, not a block." {:block/uid uid
                                                                        :op/type   type
                                                                        :reason    :page-not-block}))
                        (cond-> state
                          (= :block/new type) (assoc-in [:kinds uid] :block)))

                      state)))]
    (reduce check {:pages {} :kinds {}} ops)))


(defn- check-shortcuts
  "Throws when a shortcut is moved that is not there, or next to one that is not there.
  Each move is checked in the graph that the ops before it make. Those of blocks change
  no title and no shortcut, and there can be thousands."
  [db event ops]
  (let [ops   (vec ops)
        moves (keep-indexed (fn [i {:op/keys [type]}] (when (= :shortcut/move type) i)) ops)]
    (reduce (fn [[db done] move]
              (let [before (into [] (remove #(= "block" (namespace (:op/type %)))) (subvec ops done move))
                    db     (cond-> db
                             (seq before) (-> (apply-event (assoc event :event/op (composite/make-consequence-op {:op/type :before-move} before)))
                                              :db))
                    titles (set (common-db/get-sidebar-titles db))
                    {:page/keys [title] {to :page/title} :shortcut/position} (:op/args (ops move))]
                (when-not (and (titles title) (titles to) (not= title to))
                  (throw (ex-info "There is no such shortcut." {:page/title title
                                                                :op/type    :shortcut/move
                                                                :reason     :shortcut-missing})))
                [db move]))
            [db 0]
            moves)))


(defn check-new-event
  "Throws when `event`, just made, is not to be accepted, though it could be applied.

  Apart from `apply-event`, which also replays the log: an event in there was
  accepted, and the events after it count on what it did."
  [db event]
  (let [ops (graph-ops/extract-atomics event)]
    (check-uids db ops)
    (check-shortcuts db event ops)
    nil))


(defn- written-datoms
  "tx-data without the tuples, which DataScript derives from other attributes and
  refuses to have written or retracted."
  [db tx-data]
  (let [tuple? (fn [a] (get-in db [:schema a :db/tupleAttrs]))]
    (into [] (remove (comp tuple? :a)) tx-data)))


(defn resolve-transact!
  "Applies `event` to conn in one transaction, or throws and leaves conn as it
  was. Returns the datoms written, which can be reversed to undo the event."
  ([conn event]
   (resolve-transact! conn event true))
  ([conn {:event/keys [id] :as event} middleware?]
   (utils/log-time
     (str "resolve-transact! event-id: " (pr-str id) " took")
     (let [{:keys [tx-data]} (apply-event @conn event middleware?)
           datoms            (written-datoms @conn tx-data)]
       (d/transact! conn datoms)
       datoms))))
