(ns athens.events
  (:require
    ["/components/theme/themeColor"       :refer [setThemeColor] :rename {setThemeColor set-theme-color!}]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.undo   :as undo-resolver]
    [athens.common-events.schema          :as schema]
    [athens.common.logging                :as log]
    [athens.common.tracing                :as tracing]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.editing                       :as editing]
    [athens.event-correlation             :as event-correlation]
    [athens.events.auth                   :as events.auth]
    [athens.events.remote                 :as events-remote]
    [athens.features.notifications.core   :as notifications]
    [athens.features.right-sidebar.core   :as right-sidebar]
    [athens.lib.dates.core                :as dates]
    [athens.lib.undo.core                 :as undo]
    [athens.madlibs.stepper               :as stepper]
    [athens.router                        :as router]
    [athens.self-hosted.presence.subs     :as presence.subs]
    [athens.subs                          :as subs]
    [athens.util                          :as util]
    [athens.utils.in-flight                :as in-flight]
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [athens.views.comments.core :as comments]
    [clojure.string                       :as string]
    [datascript.core                      :as d]
    [day8.re-frame.async-flow-fx]
    [day8.re-frame.tracing                :refer-macros [fn-traced]]
    [goog.dom                             :refer [getElement]]
    [malli.core                           :as m]
    [malli.error                          :as me]
    [re-frame.core                        :as rf :refer [reg-event-db reg-event-fx]]))


;; -- re-frame app-db events ---------------------------------------------

(reg-event-db
  :stage/success-db-load
  (fn [db]
    (log/debug ":stage/success-db-load")
    db))


(reg-event-db
  :boot/ready
  (fn [db]
    (assoc db :boot/ready? true)))


(reg-event-db
  :stage/fail-db-load
  (fn [db]
    (log/debug ":stage/fail-db-load")
    db))


(reg-event-db
  :init-rfdb
  (fn [_ _]
    db/rfdb))


(reg-event-db
  :db/sync
  (fn [db [_]]
    (assoc db :db/synced true)))


(reg-event-db
  :db/not-synced
  (fn [db [_]]
    (assoc db :db/synced false)))


(reg-event-fx
  :athena/toggle
  (fn [{:keys [db]} _]
    {:db (update db :athena/open not)}))


(reg-event-db
  :athena/update-recent-items
  (fn-traced [db [_ selected-page]]
             (when (nil? ((set (:athena/recent-items db)) selected-page))
               (update db :athena/recent-items conj selected-page))))


(reg-event-fx
  :help/toggle
  (fn [{:keys [db]} _]
    {:db (update db :help/open? not)}))


(reg-event-db
  :mouse-down/set
  (fn [db _]
    (assoc db :mouse-down true)))


(reg-event-db
  :mouse-down/unset
  (fn [db _]
    (assoc db :mouse-down false)))


;; no ops -- does not do anything
;; useful in situations where there is no dispatch value
(reg-event-fx
  :no-op
  (fn [_ _]
    (log/warn "Called :no-op re-frame event, this shouldn't be happening.")
    {}))


(reg-event-fx
  :editing/uid
  (fn [{:keys [db]} [_ uid index]]
    {:db            (assoc db :editing/uid uid)
     :editing/focus [uid index]
     :dispatch-n    [(when uid
                       [:presence/send-update {:block-uid (util/embed-uid->original-uid uid)}])]}))


(reg-event-fx
  :editing/first-child
  (fn [_ [_ uid]]
    (when-let [first-block-uid (db/get-first-child-uid uid @db/dsdb)]
      {:dispatch [:editing/uid first-block-uid]})))


(reg-event-fx
  :editing/last-child
  (fn [_ [_ uid]]
    (when-let [last-block-uid (db/get-last-child-uid uid @db/dsdb)]
      {:dispatch [:editing/uid last-block-uid]})))


(defn select-up
  "db is threaded in from :selected/up's own reg-event-db cofx below - its
  sole caller - rather than subscribed here directly. rf/subscribe is
  only safe to call from a Reagent render pass; a plain event-handler-adjacent
  fn like this one has no reaction for it to attach to, so calling it here
  used to warn (\"Subscribe was called outside of a reactive context\") and
  leak - see the fuller writeup on
  athens.views.blocks.textarea-keydown/textarea-key-down, fixed the same
  way first."
  [app-db selected-items]
  (let [first-item       (first selected-items)
        [_ o-embed]      (db/uid-and-embed-id first-item)
        prev-block-uid   (db/prev-block-uid first-item)
        prev-block-o-uid (-> prev-block-uid db/uid-and-embed-id first)
        prev-block       (db/get-block [:block/uid prev-block-o-uid])
        parent           (db/get-parent [:block/uid (-> first-item db/uid-and-embed-id first)])
        editing-uid      (subs/editing-uid-value app-db)
        editing-idx      (first (keep-indexed (fn [idx x]
                                                (when (= x editing-uid)
                                                  idx))
                                              selected-items))
        n                (count selected-items)
        new-items        (cond
                           ;; if prev-block is root node TODO: (OR context root), don't do anything
                           (and (zero? editing-idx) (> n 1)) (pop selected-items)
                           (:node/title prev-block) selected-items
                           ;; if prev block is parent, replace editing/uid and first item w parent; remove children
                           (= (:block/uid parent) prev-block-o-uid) (let [parent-children (-> (common-db/sorted-prop+children-uids @db/dsdb [:block/uid prev-block-uid])
                                                                                              set)
                                                                          to-keep         (->> selected-items
                                                                                               (map #(-> % db/uid-and-embed-id first))
                                                                                               (filter (fn [x] (not (contains? parent-children x)))))
                                                                          new-vec         (into [prev-block-uid] to-keep)]
                                                                      new-vec)

                           ;; shift up started from inside the embed should not go outside embed block
                           o-embed (let [selected-uid (str prev-block-o-uid "-embed-" o-embed)
                                         html-el      (js/document.querySelector (str "#editable-uid-" prev-block-o-uid "-embed-" o-embed))]
                                     (if html-el
                                       (into [selected-uid] selected-items)
                                       selected-items))

                           :else (into [prev-block-uid] selected-items))]
    new-items))


(reg-event-db
  :selected/up
  (fn [db [_ selected-items]]
    (assoc-in db [:selection :items] (select-up db selected-items))))


;; using a set or a hash map, we would need a secondary editing/uid to maintain the head/tail position
;; this would let us know if the operation is additive or subtractive
(reg-event-db
  :selected/down
  (fn [db [_ selected-items]]
    (let [last-item         (last selected-items)
          next-block-uid    (db/next-block-uid last-item true)
          ordered-selection (cond-> (into [] selected-items)
                              next-block-uid (into [next-block-uid]))]
      (log/debug ":selected/down, new-selection:" (pr-str ordered-selection))
      (assoc-in db [:selection :items] ordered-selection))))


(reg-event-fx
  :alert/js
  (fn [_ [_ message]]
    {:alert/js! message}))


(reg-event-fx
  :confirm/js
  (fn [_ [_ message true-cb false-cb]]
    {:confirm/js! [message true-cb false-cb]}))


;; Loading

(reg-event-db
  :loading/set
  (fn-traced [db]
             (assoc-in db [:loading?] true)))


(reg-event-db
  :loading/unset
  (fn-traced [db]
             (assoc-in db [:loading?] false)))


(reg-event-db
  :tooltip/uid
  (fn [db [_ uid]]
    (assoc db :tooltip/uid uid)))


;; Connection status

(reg-event-db
  :conn-status
  (fn [db [_ to-status]]
    (assoc db :connection-status to-status)))


;; Daily Notes

(reg-event-db
  :daily-note/reset
  (fn [db [_ uids]]
    (assoc db :daily-notes/items uids)))


(reg-event-db
  :daily-note/add
  (fn [db [_ uid]]
    (update db :daily-notes/items (comp vec rseq sort distinct conj) uid)))


;; On boot the router and the daily notes view both ask for today, the second
;; one before the first's page exists. Without :daily-note/pending each would
;; add its own empty block. :page/new-followup clears it.
(reg-event-fx
  :daily-note/ensure-day
  (fn [{:keys [db]} [_ {:keys [uid title]}]]
    (when-not (or (db/e-by-av :block/uid uid)
                  (contains? (:daily-note/pending db) title))
      {:db       (update db :daily-note/pending (fnil conj #{}) title)
       :dispatch [:page/new {:title     title
                             :block-uid (common.utils/gen-block-uid)
                             :source    :auto-make-daily-note}]})))


(reg-event-fx
  :daily-note/prev
  (fn [{:keys [db]} [_ {:keys [uid] :as day}]]
    (let [new-db (update db :daily-notes/items (fn [items]
                                                 (into [uid] items)))]
      {:db       new-db
       :dispatch [:daily-note/ensure-day day]})))


(reg-event-fx
  :daily-note/next
  (fn [_ [_ {:keys [uid] :as day}]]
    {:dispatch-n [[:daily-note/ensure-day day]
                  [:daily-note/add uid]]}))


(reg-event-fx
  :daily-note/delete
  (fn [{:keys [db]} [_ uid title]]
    (let [filtered-dn        (filterv #(not= % uid) (:daily-notes/items db)) ; Filter current date from daily note vec
          new-db (assoc db :daily-notes/items filtered-dn)]
      {:fx [[:dispatch [:page/delete title]]]
       :db new-db})))


(reg-event-fx
  :daily-note/scroll
  (fn [{:keys [db]} [_]]
    (let [daily-notes (subs/daily-notes-items-value db)
          el          (getElement "daily-notes")]
      (when el
        (let [offset-top   (.. el -offsetTop)
              rect         (.. el getBoundingClientRect)
              from-bottom  (.. rect -bottom)
              from-top     (.. rect -top)
              doc-height   (.. js/document -documentElement -scrollHeight)
              top-delta    (- offset-top from-top)
              bottom-delta (- from-bottom doc-height)]
          ;; Don't allow user to scroll up for now.
          (cond
            (< top-delta 1) nil #_(dispatch [:daily-note/prev (get-day (uid-to-date (first daily-notes)) -1)])
            (< bottom-delta 1) {:fx [[:dispatch [:daily-note/next (dates/get-day (dates/uid-to-date (last daily-notes)) 1)]]]}))))))


;; -- event-fx and Datascript Transactions -------------------------------

(reg-event-fx
  :theme/set
  (fn [{:keys [db]} _]
    (let [dark? (boolean (-> db :athens/persist :theme/dark))]
      (util/switch-body-classes (if dark?
                                  ["is-theme-light" "is-theme-dark"]
                                  ["is-theme-dark" "is-theme-light"]))
      (set-theme-color! dark?))
    {}))


(reg-event-fx
  :theme/toggle
  (fn [{:keys [db]} _]
    {:db       (update-in db [:athens/persist :theme/dark] not)
     :dispatch [:theme/set]}))


;; Datascript

;; These events are used for async flows, so we know when changes are in the
;; datascript db.
;; If you need to know which event was resolved, check the arg as
;; shown in https://github.com/day8/re-frame-async-flow-fx#advanced-use.
(reg-event-fx
  :success-resolve-forward-transact
  (fn [_ [_ _event]]
    {}))


(reg-event-fx
  :fail-resolve-forward-transact
  (fn [_ [_ _event]]
    {}))


(reg-event-fx
  :resolve-transact-forward
  (fn [{:keys [db]} [_ event]]
    (let [valid?      (schema/valid-event? event)
          dsdb        @db/dsdb
          undo?       (undo-resolver/undo? event)
          presence-id (:username (presence.subs/current-user-value db))
          event       (if presence-id
                        (common-events/add-presence event presence-id)
                        event)]
      (event-correlation/track! (:event/id event))
      (log/debug ":resolve-transact-forward event:" (pr-str event)
                 "valid?" (pr-str valid?)
                 "undo?" (pr-str undo?))
      (if-not valid?
        ;; Don't try to process invalid events, just log them.
        (let [explanation (-> schema/event
                              (m/explain event)
                              (me/humanize))]
          (log/warn "Not sending invalid event" (:event/id event) "Error:" explanation)
          (event-correlation/untrack! (:event/id event))
          {:fx [[:dispatch [:fail-resolve-forward-transact event]]]})


        (try
          ;; Seems valid, lets process it.
          (let [;; First, resolve it into dsdb. Events have to be managed via
                ;; the synchronizer in events.remote.
                db' (first (events-remote/add-memory-event! [db db/dsdb] event))

                ;; Then figure out the undo situation.
                db'' (if undo?
                       ;; For undos, let the undo/redo handlers manage db state.
                       db'
                       (undo/record-edit db' (:event/id event) [dsdb event]))]

            (event-correlation/untrack! (:event/id event))
            ;; Wrap it up.
            (merge
              {:db db''
               :fx [;; Wait for the event to be confirmed by the server.
                    [:dispatch [:db/not-synced]]
                    ;; Processing has finished successfully at this point, signal the async flows.
                    [:dispatch [:success-resolve-forward-transact event]]]}
              ;; Actually send the event via the network.
              {:remote/send-event-fx! event}))

          ;; Bork bork, still need to clean up.
          (catch :default e
            (event-correlation/untrack! (:event/id event))
            (log/error ":resolve-transact-forward failed with event" (:event/id event) "type" (-> event :event/op :op/type) "error" (ex-message e))
            {:fx (cond-> [[:dispatch [:fail-resolve-forward-transact event]]]
                   ;; The one refusal that a person can cause and act on: the
                   ;; change that linked to the day is not made either.
                   (= :uid-taken (:reason (ex-data e)))
                   (into (util/toast (clj->js {:status      "error"
                                               :title       (ex-message e)
                                               :description (:page/title (ex-data e))}))))}))))))


(reg-event-fx
  :page/delete
  (fn [_ [_ title]]
    (log/debug ":page/delete:" title)
    (let [event (common-events/build-atomic-event (atomic-graph-ops/make-page-remove-op title))]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(reg-event-fx
  :undo
  (fn [{:keys [db]} _]
    (try
      (log/debug ":undo count" (undo/count-undo db))
      (if-some [[undo db'] (undo/pop-undo db)]
        (let [[evt-dsdb evt] undo
              evt-id         (:event/id evt)
              dsdb           @db/dsdb
              undo-evt       (undo-resolver/build-undo-event dsdb evt-dsdb evt)
              undo-evt-id    (:event/id undo-evt)
              db''           (undo/push-redo db' undo-evt-id [dsdb undo-evt])]
          (log/debug ":undo evt" (pr-str evt-id) "as" (pr-str undo-evt-id))
          {:db db''
           :fx [[:dispatch-n [[:resolve-transact-forward undo-evt]]]]})
        {})
      (catch :default _
        {:fx (util/toast (clj->js {:status "error"
                                   :title "Couldn't undo"
                                   :description "Undo for this operation not supported in Lan-Party, yet."}))}))))


(reg-event-fx
  :redo
  (fn [{:keys [db]} _]
    (log/debug ":redo")
    (try
      (log/debug ":redo count" (undo/count-redo db))
      (if-some [[redo db'] (undo/pop-redo db)]
        (let [[evt-dsdb evt] redo
              evt-id         (:event/id evt)
              dsdb           @db/dsdb
              undo-evt       (undo-resolver/build-undo-event dsdb evt-dsdb evt)
              undo-evt-id    (:event/id undo-evt)
              db''           (undo/push-undo db' undo-evt-id [dsdb undo-evt])]
          (log/debug ":redo evt" (pr-str evt-id) "as" (pr-str undo-evt-id))
          {:db db''
           :fx [[:dispatch-n [[:resolve-transact-forward undo-evt]]]]})
        {})
      (catch :default _
        {:fx (util/toast (clj->js {:status "error"
                                   :title "Couldn't redo"
                                   :description "Redo for this operation not supported in Lan-Party, yet."}))}))))


(reg-event-fx
  :reset-undo-redo
  (fn [{:keys [db]} _]
    {:db (undo/reset db)}))


(defn window-uid?
  "Returns true if uid matches the toplevel window.
  Only works for the main window. app-db is threaded in from the caller's
  own reg-event-fx :db cofx - see select-up's docstring above for why."
  [app-db uid]
  (let [[uid _]    (db/uid-and-embed-id uid)
        window-uid (router/current-route-uid-compat-value app-db)]
    (and uid window-uid (= uid window-uid))))


(reg-event-fx
  :up
  (fn [{:keys [db]} [_ uid target-pos]]
    (let [prev-block-uid  (db/prev-block-uid uid)
          prev-block-uid' (when-not (window-uid? db prev-block-uid)
                            prev-block-uid)]
      {:dispatch [:editing/uid (or prev-block-uid' uid) target-pos]})))


(reg-event-fx
  :down
  (fn [_ [_ uid target-pos]]
    (let [next-block-uid (db/next-block-uid uid)]
      #_(log/debug ::down (pr-str {:uid uid :target-pos target-pos :next-block-uid next-block-uid}))
      {:dispatch [:editing/uid (or next-block-uid uid) target-pos]})))


;; Atomic events start ==========

(defn- matches-event-id?
  "day8.re-frame.forward-events-fx/as-callback-pred accepts a plain predicate
  fn, called with the full dispatched event vector (e.g.
  [:success-resolve-forward-transact resolved-event]). Match on the dispatch
  keyword (event-name) plus :event/id, not the whole event value -
  :resolve-transact-forward (below) mutates its local `event` binding via
  common-events/add-presence (merging in :event/presence-id) *before*
  dispatching :success/:fail-resolve-forward-transact, so the value actually
  dispatched is never structurally equal to the pre-presence event this flow
  was built from. :event/id is untouched by that mutation and is what's
  actually stable across it."
  [event-name event-id]
  (fn [event-v]
    (and (= event-name (first event-v))
         (= event-id (:event/id (second event-v))))))


(defn- wait-for-rft
  "event is the specific :op/atomic event this flow instance is waiting on the
  resolution of. :events here is a predicate fn (see matches-event-id?
  above), which day8.re-frame.forward-events-fx/as-callback-pred calls
  directly on each dispatched event vector rather than matching by event
  name alone (see its docstring's 'match the entire event vector' vs.
  'match only the event-keyword' distinction - a predicate fn is a third,
  more precise option it also supports).

  Without this, every transact-async-flow instance shared the *same* bare
  event-name rules regardless of which underlying operation it belonged to -
  since :resolve-transact-forward resolves (and dispatches its success event)
  essentially synchronously with the optimistic local apply (not after a real
  server round-trip - see that handler's own comment, 'processing has
  finished successfully at this point'), any two same-type operations
  in flight close enough together (e.g. two :enter/split-block calls from
  typing across multiple blocks quickly) raced on the *same* async-flow-fx
  :id/:db-path (transact-async-flow used a static per-operation-type id, see
  below) and, independent of that, any flow's success rule could be satisfied
  by *any* occurrence of the bare event name - not necessarily its own. This
  was observed causing genuine DataScript entity loss/duplication under
  React 19's different effect timing (which changed how close together
  rapid dispatches land), confirmed by querying DataScript directly rather
  than just watching the DOM - see DEPENDENCY_MODERNIZATION_PLAN.md Phase F."
  [event success-dispatch-n failure-dispatch-n]
  (let [event-id (:event/id event)]
    [{:when       :seen?
      :events     (matches-event-id? :fail-resolve-forward-transact event-id)
      :dispatch-n failure-dispatch-n
      :halt?      true}
     {:when       :seen?
      :events     (matches-event-id? :success-resolve-forward-transact event-id)
      :dispatch-n success-dispatch-n
      :halt?      true}]))


(defn- wait-for-rft-any-event
  "Same as wait-for-rft, but matches *any* :success-resolve-forward-transact/
  :fail-resolve-forward-transact regardless of payload - kept only for the
  :indent/multi and :unindent/multi callers below, whose :first-dispatch
  (:drop-multi/sibling) builds its own :op/atomic event internally, so the
  caller has no specific event value to exact-match against. Still subject
  to the cross-triggering risk wait-for-rft's docstring describes, but these
  two multi-select call sites are a narrower, less-hot path than the
  single-block editing operations transact-async-flow covers - not part of
  the confirmed repro this fix addresses. TODO: thread the atomic-op through
  from the caller (like transact-async-flow's other callers do) so these can
  use the exact-match version too."
  [success-dispatch-n]
  [{:when       :seen?
    :events     :fail-resolve-forward-transact
    :halt?      true}
   {:when       :seen?
    :events     :success-resolve-forward-transact
    :dispatch-n success-dispatch-n
    :halt?      true}])


(defn- transact-async-flow
  ([id-kw event success-dispatch-n]
   (transact-async-flow id-kw event success-dispatch-n []))
  ([id-kw event success-dispatch-n failure-dispatch-n]
   ;; :id/:db-path include the event's own unique :event/id so concurrent
   ;; same-type operations (e.g. two :enter/split-block calls in a row) get
   ;; independent async-flow-fx tracking instead of clobbering each other's -
   ;; see wait-for-rft's docstring for the full story.
   [:async-flow {:id             (keyword (str (name id-kw) "-async-flow-" (:event/id event)))
                 :db-path        [:async-flow id-kw (:event/id event)]
                 :first-dispatch [:resolve-transact-forward event]
                 :rules          (wait-for-rft event success-dispatch-n failure-dispatch-n)}]))


(defn- focus-on-uid
  ([uid embed-id]
   [:editing/uid
    (str uid (when embed-id
               (str "-embed-" embed-id)))])
  ([uid embed-id idx]
   [:editing/uid
    (str uid (when embed-id
               (str "-embed-" embed-id)))
    idx]))


(reg-event-fx
  :check-for-mentions
  (fn [{app-db :db} [_ uid string]]
    ;; The real authenticated display name, not subs/username-value's
    ;; legacy per-browser one (see events.auth/current-user-display-
    ;; name's own docstring) - get-all-mentions uses this to exclude a
    ;; self-mention from the recipient list; the legacy name would never match a real "[[@Name]]"
    ;; mention, silently turning this exclusion into a no-op.
    (let [username (events.auth/current-user-display-name app-db)
          mentions (comments/get-all-mentions app-db string username)
          ops      (notifications/notification-ops
                     {:db          @db/dsdb
                      :app-db      app-db
                      :type        :mention
                      :recipients  mentions
                      ;; The mention lives in this block, and this block
                      ;; is also where you land - so trigger and parent
                      ;; are the same uid, unlike a comment (whose
                      ;; trigger is the comment and whose parent is the
                      ;; block it hangs off).
                      :trigger-uid uid
                      :parent-uid  uid
                      :body        string})]
      (when (seq ops)
        {:fx [[:dispatch [:resolve-transact-forward
                          (common-events/build-atomic-event
                            (composite-ops/make-consequence-op {:op/type :mention-notifications} ops))]]]}))))


(reg-event-fx
  :notification-for-person-property
  ;; Fired by any person-kind property editor
  ;; (athens.types.properties.editors) when someone is newly picked. Only
  ;; the person picked is notified - never a receipt back to whoever
  ;; picked them, which would only bury their real notifications; "what
  ;; did I hand to others?" is a query, not a notification. The body is
  ;; the block's own text.
  (fn [{app-db :db} [_ uid assignee]]
    (let [title    (common-db/get-block-string @db/dsdb uid)
          ops      (notifications/notification-ops
                     {:db          @db/dsdb
                      :app-db      app-db
                      :type        :assigned
                      :recipients  (when assignee [assignee])
                      :trigger-uid uid
                      :parent-uid  uid
                      :body        title})]
      (when (seq ops)
        {:fx [[:dispatch [:resolve-transact-forward
                          (common-events/build-atomic-event
                            (composite-ops/make-consequence-op {:op/type :assignment-notifications} ops))]]]}))))


(reg-event-fx
  :block/save
  (fn [_ [_ {:keys [uid string] :as args}]]
    (log/debug ":block/save args" (pr-str args))
    (let [block-eid   (common-db/e-by-av @db/dsdb :block/uid uid)
          old-string  (->> block-eid
                           (d/entity @db/dsdb)
                           :block/string)
          do-nothing? (or (not block-eid)
                          (= old-string string))
          op          (graph-ops/build-block-save-op @db/dsdb uid string)
          event       (common-events/build-atomic-event op)]
      (log/debug ":block/save do-nothing?" do-nothing?)
      (cond
        (not block-eid)   {:fx [[:dispatch [:remote/block-gone {:uid uid :string string}]]]}
        (not do-nothing?) {:fx [[:dispatch-n [[:resolve-transact-forward event]
                                              [:check-for-mentions uid string]]]]}))))


(reg-event-fx
  :page/new
  (fn [{:keys [db]} [_ {:keys [title block-uid shift? source]
                        :or   {shift? false}
                        :as   args}]]
    (log/debug ":page/new args" (pr-str args))
    (let [new-page-op (graph-ops/build-page-new-op @db/dsdb
                                                   title
                                                   block-uid)
          event       (common-events/build-atomic-event new-page-op)]
      {:fx [[:dispatch-n [[:resolve-transact-forward event]
                          [:page/new-followup title shift?]
                          ;; Nobody asked for today's note: on a coarse
                          ;; pointer it opens to be read.
                          (when-not (and (= :auto-make-daily-note source)
                                         (stepper/coarse-pointer-value db))
                            [:editing/uid block-uid])]]]})))


(reg-event-fx
  :page/rename
  (fn [_ [_ {:keys [old-name new-name callback] :as args}]]
    (log/debug ":page/rename args:" (pr-str (select-keys args [:old-name :new-name])))
    (let [event (common-events/build-atomic-event (graph-ops/build-page-rename-op @db/dsdb old-name new-name))]
      {:fx [[:dispatch [:resolve-transact-forward event]]
            [:invoke-callback callback]]})))


(reg-event-fx
  :page/merge
  (fn [_ [_ {:keys [from-name to-name callback] :as args}]]
    (log/debug ":page/merge args:" (pr-str (select-keys args [:from-name :to-name])))
    (let [event (common-events/build-atomic-event (atomic-graph-ops/make-page-merge-op from-name to-name))]
      {:fx [[:dispatch [:resolve-transact-forward event]]
            [:invoke-callback callback]]})))


(reg-event-fx
  :page/new-followup
  (fn [{:keys [db]} [_ title shift?]]
    (log/debug ":page/new-followup title" title "shift?" shift?)
    (let [page-uid (common-db/get-page-uid @db/dsdb title)]
      {:db (update db :daily-note/pending disj title)
       :fx [[:dispatch-n [(cond
                            ;; The page was refused.
                            (not page-uid)
                            nil

                            shift?
                            (right-sidebar/open-item [:page title])

                            (not (dates/is-daily-note page-uid))
                            [:navigate :page {:id page-uid}])]]]})))


;; Atomic events end ==========


(reg-event-fx
  :indent
  (fn [{:keys [_db]} [_ {:keys [uid local-string] :as args}]]
    ;; - `block-zero`: The first block in a page
    ;; - `value`     : The current string inside the block being indented. Otherwise, if user changes block string and indents,
    ;;                 the local string  is reset to original value, since it has not been unfocused yet (which is currently the
    ;;                 transaction that updates the string).
    (let [[prev-block-uid
           target-rel]              (editing/get-prev-block-uid-and-target-rel uid)
          sib-block                 (common-db/get-block @db/dsdb [:block/uid prev-block-uid])
          ;; if sibling block is closed with children, open
          {sib-open     :block/open
           sib-uid      :block/uid} sib-block
          block-closed?             (and (not sib-open)
                                         (common-db/sorted-prop+children-uids @db/dsdb [:block/uid prev-block-uid]))
          sib-block-open-op         (when block-closed?
                                      (atomic-graph-ops/make-block-open-op sib-uid true))
          block-save-block-move-op  (editing/block-save-block-move-composite-op uid
                                                                                prev-block-uid
                                                                                target-rel
                                                                                local-string)
          composite-ops             (composite-ops/make-consequence-op {:op/type :indent}
                                                                       (cond-> [block-save-block-move-op]
                                                                         block-closed? (conj sib-block-open-op)))
          event                     (common-events/build-atomic-event composite-ops)]
      (log/debug ":indent args:" (pr-str args))
      (when (editing/indent-target uid)
        {:fx [(transact-async-flow :indent event [])]}))))


(reg-event-fx
  :indent/multi
  (fn [_ [_ {:keys [uids]}]]
    (log/debug ":indent/multi" (pr-str uids))
    (let [sanitized-selected-uids  (mapv (comp first common-db/uid-and-embed-id) uids)
          f-uid                    (first sanitized-selected-uids)
          dsdb                     @db/dsdb
          [prev-block-uid
           target-rel]             (editing/get-prev-block-uid-and-target-rel f-uid)
          same-parent?             (common-db/same-parent? dsdb sanitized-selected-uids)
          first-block?             (= f-uid (first (db/sibling-uids f-uid)))]
      (log/debug ":indent/multi same-parent?" same-parent?
                 ", not first-block?" (not  first-block?))
      (when (and same-parent? (not first-block?))
        {:fx [[:async-flow {:id             :indent-multi-async-flow
                            :db-path        [:async-flow :indent-multi]
                            :first-dispatch [:drop-multi/sibling {:source-uids sanitized-selected-uids
                                                                  :target-uid  prev-block-uid
                                                                  :drag-target target-rel}]
                            :rules          (wait-for-rft-any-event [])}]]}))))


(reg-event-fx
  :unindent/multi
  (fn [{:keys [db]} [_ {:keys [uids]}]]
    (log/debug ":unindent/multi" uids)
    (let [[f-uid f-embed-id]          (common-db/uid-and-embed-id (first uids))
          sanitized-selected-uids     (mapv (comp
                                              first
                                              common-db/uid-and-embed-id) uids)
          {parent-title :node/title
           parent-uid   :block/uid}   (common-db/get-parent @db/dsdb [:block/uid f-uid])
          same-parent?                (common-db/same-parent? @db/dsdb sanitized-selected-uids)
          is-parent-root-embed?       (when same-parent?
                                        (some-> "#editable-uid-"
                                                (str f-uid "-embed-" f-embed-id)
                                                js/document.querySelector
                                                (.. (closest ".block-embed"))
                                                (. -firstChild)
                                                (.getAttribute "data-uid")
                                                (= (str parent-uid "-embed-" f-embed-id))))
          context-root-uid            (get-in db [:current-route :path-params :id])
          do-nothing?                 (or parent-title
                                          (not same-parent?)
                                          (and same-parent? is-parent-root-embed?)
                                          (= parent-uid context-root-uid))]
      (log/debug ":unindent/multi do-nothing?" do-nothing?)
      (when-not do-nothing?
        {:fx [[:async-flow {:id             :unindent-multi-async-flow
                            :db-path        [:async-flow :unindent-multi]
                            :first-dispatch [:drop-multi/sibling {:source-uids  sanitized-selected-uids
                                                                  :target-uid   parent-uid
                                                                  :drag-target  :after}]
                            :rules          (wait-for-rft-any-event [])}]]}))))


(reg-event-fx
  :block/move
  (fn [_ [_ {:keys [source-uid target-uid target-rel local-string] :as args}]]
    (log/debug ":block/move args" (pr-str args))
    (let [local-string (or local-string
                           (:block/string (common-db/get-block-document @db/dsdb [:block/uid source-uid])))
          event     (-> (editing/block-save-block-move-composite-op source-uid target-uid target-rel local-string)
                        common-events/build-atomic-event)]
      {:fx [(transact-async-flow :block-move event [(focus-on-uid source-uid nil)])]})))


(reg-event-fx
  :block/link
  (fn [_ [_ {:keys [source-uid target-uid target-rel] :as args}]]
    (log/debug ":block/link args" (pr-str args))
    (let [block-uid    (common.utils/gen-block-uid)
          atomic-event (common-events/build-atomic-event
                         (composite-ops/make-consequence-op {:op/type :block/link}
                                                            [(atomic-graph-ops/make-block-new-op block-uid
                                                                                                 {:block/uid target-uid
                                                                                                  :relation target-rel})
                                                             (atomic-graph-ops/make-block-save-op block-uid
                                                                                                  (str "((" source-uid "))"))]))]
      {:fx [[:dispatch [:resolve-transact-forward atomic-event]]]})))


(reg-event-fx
  :drop-multi/child
  (fn [_ [_ {:keys [source-uids target-uid] :as args}]]
    (log/debug ":drop-multi/child args" (pr-str args))
    (let [atomic-op (graph-ops/block-move-chain @db/dsdb target-uid source-uids :first)
          event     (common-events/build-atomic-event atomic-op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(reg-event-fx
  :drop-multi/sibling
  (fn [_ [_ {:keys [source-uids target-uid drag-target] :as args}]]
    ;; When the selected blocks have same parent and are DnD under the same parent this event is fired.
    ;; This also applies if on selects multiple Zero level blocks and change the order among other Zero level blocks.
    (log/debug ":drop-multi/sibling args" (pr-str args))
    (let [rel-position drag-target
          atomic-op    (graph-ops/block-move-chain @db/dsdb target-uid source-uids rel-position)
          event        (common-events/build-atomic-event atomic-op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(reg-event-fx
  :paste-internal
  (fn [_ [_ uid local-str internal-representation]]
    (when (seq internal-representation)
      (let [[uid]      (db/uid-and-embed-id uid)
            op         (bfs/build-paste-op @db/dsdb
                                           uid
                                           local-str
                                           internal-representation)
            event      (common-events/build-atomic-event op)
            focus-uid  (-> (graph-ops/contains-op? op :block/new)
                           first
                           :op/args
                           :block/uid)]
        (log/debug "paste internal event is" (pr-str event))
        {:fx [[:async-flow {:id             :paste-internal-async-flow
                            :db-path        [:async-flow :paste-internal]
                            :first-dispatch [:resolve-transact-forward event]
                            :rules          [{:when   :seen?
                                              :events :fail-resolve-forward-transact
                                              :halt?  true}
                                             {:when       :seen?
                                              :events     :success-resolve-forward-transact
                                              :dispatch-n [(when focus-uid
                                                             [:editing/uid focus-uid])]
                                              :halt?      true}]}]]}))))


(def ^:private image-mime-type-regex
  "Same match editor.cljs's textarea-paste already used to decide whether
  to dispatch :paste-image at all - kept here too since that's a local
  let-binding there, not a shared def."
  #"(?i)^image/(p?jpeg|gif|png)$")


(reg-event-fx
  :paste-image
  (fn [_ [_ items head tail callback]]
    (if-let [file (some-> (first (filter #(re-find image-mime-type-regex (.-type %)) items))
                          .getAsFile)]
      {:http {:url        "/api/v1/assets"
              :method     :post
              :opts       {:with-credentials? true :multipart-params [["file" file]]}
              :on-success [:paste-image/success head tail callback]
              :on-failure [:paste-image/failure]}}
      {:fx (util/toast (clj->js {:status "error"
                                 :title "Couldn't paste"
                                 :description "No image found in clipboard data."}))})))


(reg-event-fx
  :paste-image/success
  (fn [_ [_ head tail callback {:asset/keys [hash]}]]
    (callback (str head "![](/api/v1/assets/" hash ")" tail))
    {}))


(reg-event-fx
  :paste-image/failure
  (fn [_ _]
    {:fx (util/toast (clj->js {:status "error"
                               :title "Couldn't paste"
                               :description "Image upload failed - check your connection and try again."}))}))


(reg-event-fx
  :upload-attachment
  (fn [_ [_ file target idx]]
    {:http {:url        "/api/v1/assets"
            :method     :post
            :opts       {:with-credentials? true :multipart-params [["file" file]]}
            :on-success [:upload-attachment/success target idx]
            :on-failure [:upload-attachment/failure]}}))


(reg-event-fx
  :upload-attachment/success
  (fn [_ [_ target idx {:asset/keys [hash filename content-type]}]]
    ;; execCommand("insertText", ...) (textarea-keydown/replace-selection-with)
    ;; operates on whatever element currently has DOM focus/selection - the
    ;; file picker's own dialog took that away, so it has to be explicitly
    ;; restored to `target` (still a live, valid element - the block wasn't
    ;; unmounted just because a native dialog was open over it) before
    ;; inserting, unlike the paste-image path above, which never loses focus.
    (.focus target)
    (textarea-keydown/set-selection target idx idx)
    (textarea-keydown/replace-selection-with
      (if (string/starts-with? content-type "image/")
        (str "![](/api/v1/assets/" hash ")")
        (str "[" filename "](/api/v1/assets/" hash ")")))
    {}))


(reg-event-fx
  :upload-attachment/failure
  (fn [_ _]
    {:fx (util/toast (clj->js {:status "error"
                               :title "Couldn't upload"
                               :description "File upload failed - check your connection and try again."}))}))


(reg-event-fx
  :paste-verbatim
  (fn [_ [_ uid text]]
    ;; NOTE: use of `value` is questionable, it's the DOM so it's what users sees,
    ;; but what users sees should taken from DB. How would `value` behave with multiple editors?
    (let [{:keys [start
                  value]} (textarea-keydown/destruct-target js/document.activeElement)
          block-empty?    (string/blank? value)
          block-start?    (zero? start)
          new-string      (cond
                            block-empty?       text
                            (and (not block-empty?)
                                 block-start?) (str text value)
                            :else              (str (subs value 0 start)
                                                    text
                                                    (subs value start)))
          op              (graph-ops/build-block-save-op @db/dsdb uid new-string)
          event           (common-events/build-atomic-event op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(reg-event-fx
  :unlinked-references/link
  (fn [_ [_ {:block/keys [string uid]} title]]
    (log/debug ":unlinked-references/link:" uid)
    (let [ignore-case-title (re-pattern (str "(?i)" title))
          new-str           (string/replace string ignore-case-title (str "[[" title "]]"))
          op                (graph-ops/build-block-save-op @db/dsdb
                                                           uid
                                                           new-str)
          event             (common-events/build-atomic-event op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(reg-event-fx
  :unlinked-references/link-all
  (fn [_ [_ unlinked-refs title]]
    (log/debug ":unlinked-references/link:" title)
    (let [block-save-ops (mapv
                           (fn [{:block/keys [string uid]}]
                             (let [ignore-case-title (re-pattern (str "(?i)" title))
                                   new-str           (string/replace string ignore-case-title (str "[[" title "]]"))]
                               (graph-ops/build-block-save-op @db/dsdb
                                                              uid
                                                              new-str)))
                           unlinked-refs)
          link-all-op    (composite-ops/make-consequence-op {:op/type :block/unlinked-refs-link-all}
                                                            block-save-ops)
          event          (common-events/build-atomic-event link-all-op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(reg-event-fx
  :block/open
  (fn [_ [_ {:keys [block-uid open?] :as args}]]
    (log/debug ":block/open args" args)
    (let [event (common-events/build-atomic-event
                  (atomic-graph-ops/make-block-open-op block-uid open?))]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


;; Works like clojure's update-in.
;; Calls (f db uid), where uid is the existing block uid, or a uid that will be created in ks property path.
;; (f db uid) should return a seq of operations to perform. If no operations are returned, nothing is transacted.
;;
;; Optional 4th arg {:keys [on-success on-failure]} - vectors of events to
;; dispatch at the local transaction's terminal boundary. Remote graphs use
;; an ordered optimistic event log; transport retry/promotion is deliberately
;; not a second UI lifecycle gate.
;; Without this, callers had no way to know when a write finished:
;; rf/dispatch is fire-and-forget, so several sequential :graph/update-in
;; calls (e.g. writing :entity/type then another property on the same
;; block) could interleave with an unrelated caller's own writes before any
;; of them had actually applied - confirmed live this corrupted real data
;; (the former Task conversion, removed by ADR-0008). Backward
;; compatible: every existing 3-arg caller is unaffected. Built on
;; transact-async-flow/wait-for-rft below, the same completion-tracking
;; machinery :enter/new-block, :indent, :backspace/delete-only-child, etc.
;; already use - not a new mechanism, just extended to this one.
(reg-event-fx
  :graph/update-in
  (fn [_ [_ eid ks f & [{:keys [on-success on-failure]}]]]
    (log/debug ":graph/update-in args" eid ks)
    (when (seq ks)
      (tracing/span :athens.events/graph-update-in
        (let [db                  @db/dsdb
              [prop-uid path-ops] (graph-ops/build-path db eid ks)
              f-ops               (f db prop-uid)]
          (if (seq f-ops)
            (let [event (->> (into path-ops f-ops)
                             (composite-ops/make-consequence-op {:op/type :graph/update-in})
                             common-events/build-atomic-event)]
              (if (or (seq on-success) (seq on-failure))
                {:fx [(transact-async-flow
                        :graph-update-in event
                        (or on-success [])
                        (or on-failure []))]}
                {:fx [[:dispatch [:resolve-transact-forward event]]]}))
            ;; A builder that finds the desired state already present is a
            ;; successful no-op, not an unfinished transaction.
            {:fx [[:dispatch-n (or on-success [])]]}))))))


;; Runs a caller-supplied collection of graph operations as one atomic
;; semantic event. Use this for one logical state transition whose operations
;; must become visible together; `:graph/update-in-seq` remains the tool for
;; genuinely dependent transactions that must be built from each previous
;; transaction's resulting db.
(reg-event-fx
  :graph/transact
  (fn [_ [_ op-type build-ops & [{:keys [on-success on-failure]}]]]
    (tracing/span :athens.events/graph-transact
      (let [ops (->> (build-ops @db/dsdb) (remove nil?) distinct vec)]
        (if (seq ops)
          (let [event (->> ops
                           (composite-ops/make-consequence-op {:op/type op-type})
                           common-events/build-atomic-event)]
            (if (or (seq on-success) (seq on-failure))
              {:fx [(transact-async-flow
                      :graph-transact event
                      (or on-success [])
                      (or on-failure []))]}
              {:fx [[:dispatch [:resolve-transact-forward event]]]}))
          {:fx [[:dispatch-n (or on-success [])]]})))))


;; Chains N [eid ks f] :graph/update-in triples so each one only starts
;; once the previous has actually landed. This is only for genuinely
;; dependent transactions, such as creating tag pages before writing block
;; references to them. A logical transition whose operations can be built
;; from one snapshot belongs in :graph/transact instead.
;;
;; Both terminal chains are explicit so a guarded caller cannot leak an
;; in-flight reservation when any intermediate transaction fails.
(reg-event-fx
  :graph/update-in-seq
  (fn [_ [_ updates final-on-success final-on-failure]]
    (if-let [[[eid ks f] & more] (seq updates)]
      {:fx [[:dispatch [:graph/update-in eid ks f
                        {:on-success [[:graph/update-in-seq more final-on-success final-on-failure]]
                         :on-failure final-on-failure}]]]}
      {:fx [[:dispatch-n (or final-on-success [])]]})))


;; Releases an athens.utils.in-flight reservation from inside a
;; an operation's terminal chain once the guarded writes have either landed
;; or failed - see in-flight/release! for why the boundary matters. A plain
;; event keeps completion chains declarative.
(reg-event-fx
  :in-flight/release
  (fn [_ [_ id]]
    (in-flight/release! id)
    {}))


;; Terminal boundary for repeatable latest-wins work. Unlike release!, this
;; immediately hands the still-held reservation to the newest queued intent
;; when one arrived during the active transaction.
(reg-event-fx
  :in-flight/complete
  (fn [_ [_ id]]
    (in-flight/complete! id)
    {}))


;; Add internal representation to graph, using default-position for blocks without pages.
(reg-event-fx
  :graph/add-internal-representation
  (fn [_ [_ internal-representation default-position]]
    (log/debug ":graph/add-internal-representation args" internal-representation default-position)
    (when (seq internal-representation)
      {:fx [[:dispatch-n [[:resolve-transact-forward (->> (bfs/internal-representation->atomic-ops @db/dsdb internal-representation default-position)
                                                          (composite-ops/make-consequence-op {:op/type :graph/add-internal-representation})
                                                          common-events/build-atomic-event)]]]]})))
