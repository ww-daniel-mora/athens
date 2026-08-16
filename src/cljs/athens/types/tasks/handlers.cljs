(ns athens.types.tasks.handlers
  (:require
    [athens.common-db                           :as common-db]
    [athens.common-events                       :as common-events]
    [athens.common-events.bfs                   :as bfs]
    [athens.common-events.graph.atomic          :as atomic-graph-ops]
    [athens.common-events.graph.composite       :as composite-ops]
    [athens.common-events.graph.ops             :as graph-ops]
    [athens.common.utils                        :as common.utils]
    [athens.db                                  :as db]
    [athens.types.tasks.shared                  :as shared]
    [clojure.string                             :as str]
    [re-frame.core :as rf]))


(defn- set-enum-ref!
  [task-uid prop-name uid]
  (rf/dispatch [:graph/update-in [:block/uid task-uid] [prop-name]
                (fn [db block-uid]
                  [(graph-ops/build-block-save-op db block-uid (str "((" uid "))"))])]))


(defn update-task-status
  [task-uid new-status]
  (set-enum-ref! task-uid ":task/status" (shared/find-status-uid new-status)))


(defn update-task-priority
  [task-uid new-priority]
  (set-enum-ref! task-uid ":task/priority" (shared/find-priority-uid new-priority)))


(defn toggle-task-status!
  "The same Done<->To Do toggle Taskbox's own checkbox click already does
  (see Taskbox.tsx's onClick) - shared so cmd-enter on a task's title (see
  inline_task_title.cljs's :cmd-enter-handler) does the identical thing
  instead of reinventing its own status logic."
  [task-uid]
  (let [db           @db/dsdb
        props        (:block/properties (common-db/get-block-document db [:block/uid task-uid]))
        status-uid   (-> props (get ":task/status") :block/string (common-db/strip-markup "((" "))"))
        status-label (:block/string (common-db/get-block-document db [:block/uid status-uid]))
        done?        (contains? #{"Done" "Cancelled"} status-label)]
    (update-task-status task-uid (if done? "To Do" "Done"))))


(defn set-status-by-uid!
  "Like update-task-status, but skips the label->uid lookup - for callers
  that already know the uid, e.g. immediately after create-enum-value!."
  [task-uid uid]
  (set-enum-ref! task-uid ":task/status" uid))


(defn set-priority-by-uid!
  [task-uid uid]
  (set-enum-ref! task-uid ":task/priority" uid))


(defn self-assignee-ref
  "The current user, formatted as the \"[[@DisplayName]]\" page-ref string
  :task/assignee has always used (see
  athens.types.tasks.view/task-assignee-view). nil if presence info isn't
  available yet."
  []
  (when-let [username (:username @(rf/subscribe [:presence/current-user]))]
    (str "[[@" username "]]")))


(defn already-a-task?
  [db uid]
  (= "[[athens/task]]" (common-db/get-entity-type db [:block/uid uid])))


;; already-a-task? alone isn't enough to guard convert-block-to-task! - it
;; reads @db/dsdb, but every write below goes through rf/dispatch, which is
;; ASYNC (queued, not applied within the same call). Confirmed live: a
;; second call for the same uid, arriving before the first call's writes
;; have actually processed, still sees "not a task yet" and proceeds
;; anyway, producing conflicting property children at the same position -
;; corrupts the block badly enough that a later queued op targeting it
;; fails outright ("Location uid does not exist"). This set is a plain,
;; synchronous flag - conj'd the instant convert-block-to-task! is called,
;; with no dependency on any dispatch having processed yet, closing
;; exactly the gap already-a-task? can't see. Never removed from: once a
;; uid is really converted, already-a-task? takes over as the permanent,
;; correct guard, so there's nothing to clean up (and removing early would
;; just reopen the same race).
(defonce ^:private converting-uids (atom #{}))


(defn conversion-in-progress?
  [uid]
  (contains? @converting-uids uid))


(defn convert-block-to-task!
  "Turns any block into a real [[athens/task]] entity in place. No-ops if
  the block already is one, or is already being converted (see
  conversion-in-progress? above) - confirmed live this matters, not just
  theoretical: finish!'s own deferred (setTimeout) refocus after
  submitting a task (view.cljs) can lose a race against fast follow-up
  typing (a real user typing quickly, or a second /task before that
  timeout fires) - the *next* /task then lands on the SAME, already-
  converted task's own title instead of a fresh block.

  Strips a
  legacy {{[[TODO]]}}/{{[[DONE]]}} marker from the block's own string if
  present - fixing the original bug where converting a TODO block copied
  its raw string verbatim into the title (see the Tasks-unification plan)
  - and sets the resulting task's status accordingly; a block with no
  marker just becomes a plain To-Do-status task titled with its own text.
  assignee-ref is an already-formatted \"[[@DisplayName]]\" string (see
  self-assignee-ref above), or nil to leave the task unassigned.

  Shared by the \"Convert to Task\" menu item, the /task slash command, and
  the one-time legacy-content migration (athens.types.tasks.migrate) - one
  implementation, so none of the three can drift on what \"convert\" means.

  Also blanks the block's own :block/string once the title is safely
  copied into :task/title. Without this, a converted block ends up with
  its title living in two places at once - the real, rendered one in
  :task/title, and a stale, invisible-but-still-present duplicate sitting
  in the block's own string. That leftover isn't just dead weight: when
  the :tasks flag is off, athens.types.dispatcher/if-not-disabled falls
  the block back to the *default* block renderer, which reads the block's
  own string - so a converted TODO whose string still held the raw
  {{[[TODO]]}} markup rendered as a second, old-style checkbox, layering
  exactly the two-UIs-at-once state this whole redesign exists to remove."
  [{:block/keys [uid string]} assignee-ref]
  (when (and (not (already-a-task? @db/dsdb uid))
             (not (conversion-in-progress? uid)))
    (swap! converting-uids conj uid)
    (let [{:keys [title status]} (shared/strip-todo-markup (or string ""))]
      (rf/dispatch [:graph/update-in [:block/uid uid] [":entity/type"]
                    (fn [db entity-type-uid]
                      [(graph-ops/build-block-save-op db entity-type-uid "[[athens/task]]")])])
      (rf/dispatch [:graph/update-in [:block/uid uid] [":task/title"]
                    (fn [db task-title-uid]
                      [(graph-ops/build-block-save-op db task-title-uid title)])])
      (update-task-status uid status)
      (when assignee-ref
        (rf/dispatch [:graph/update-in [:block/uid uid] [":task/assignee"]
                      (fn [db assignee-uid]
                        [(graph-ops/build-block-save-op db assignee-uid assignee-ref)])]))
      (when-not (str/blank? string)
        (rf/dispatch [:block/save {:uid uid :string ""}])))))


(defn delete-task-via-backspace!
  "Backspace at the start of an empty task title should delete the whole
  task, matching normal outliner behavior for any empty block. The generic
  :backspace event (events.cljs) can't be trusted for this: its \"is this
  safe to merge/delete\" guards check
  common-db/sorted-prop+children-uids, which folds a block's *property*
  children (title/status/assignee/etc - always present on a task) in with
  its real ones - correct for rendering/drag-and-drop, wrong here, where
  it makes any property-bearing block look like it \"has children\" and
  silently no-ops whenever the previous sibling also has children (e.g.
  it's another task). Confirmed live: could delete a task with no
  neighbors, then couldn't delete the next one over. This checks *real*
  children only (common-db/get-children-uids) and does the deletion
  directly rather than trying to patch that shared guard, which plenty of
  other call sites still legitimately rely on folding properties in."
  [task-uid title-value]
  (when (str/blank? title-value)
    (let [db            @db/dsdb
          real-children (common-db/get-children-uids db [:block/uid task-uid])]
      (when (empty? real-children)
        (let [prev-uid (db/prev-block-uid task-uid)]
          (rf/dispatch [:resolve-transact-forward
                        (->> [(graph-ops/build-block-remove-op db task-uid)]
                             (composite-ops/make-consequence-op {:op/type :task/backspace-delete})
                             common-events/build-atomic-event)])
          (when prev-uid
            (rf/dispatch [:editing/uid prev-uid])))))))


(defn create-sibling-after-task!
  "Hitting Enter on an already-saved task's title should create a new
  sibling block right after the task, exactly like Enter on any other
  block does - not a child. The generic :enter event (events.cljs) can't
  be trusted for this either, for the identical reason
  delete-task-via-backspace! already had to work around: its own
  has-children? check uses common-db/sorted-prop+children-uids, which
  folds a task's *property* children in, so it always looks like the task
  \"has children\" and creates a new child instead - confirmed live.
  Builds the plain create-sibling op directly (the same one :enter/new-block
  builds for the ordinary case), skipping that check entirely."
  [task-uid]
  (let [new-uid (common.utils/gen-block-uid)
        op      (atomic-graph-ops/make-block-new-op new-uid {:block/uid task-uid :relation :after})]
    (rf/dispatch [:resolve-transact-forward
                  (->> [op]
                       (composite-ops/make-consequence-op {:op/type :task/enter-sibling})
                       common-events/build-atomic-event)])
    (rf/dispatch [:editing/uid new-uid])))


(defn cancel-task-creation!
  "Reverts a freshly-created, still-empty task shell back to a plain block -
  Esc during the inline creation flow. Removes :entity/type and every
  :task/* property child rather than deleting the block itself, so a block
  that's already picked up other structure in the meantime isn't destroyed
  along with it. Bypasses :graph/update-in (built for resolving-or-creating
  a single property path, not batch-removing several already-existing
  ones) and dispatches the ops directly, the same way
  :unlinked-references/link does in events.cljs."
  [task-uid]
  (let [db        @db/dsdb
        props     (:block/properties (common-db/get-block-document db [:block/uid task-uid]))
        prop-uids (->> props
                       (filter (fn [[k _]] (or (= k ":entity/type") (str/starts-with? k ":task/"))))
                       (map (fn [[_ v]] (:block/uid v))))
        ops       (keep #(graph-ops/build-block-remove-op db %) prop-uids)]
    (when (seq ops)
      (rf/dispatch [:resolve-transact-forward
                    (->> ops
                         (composite-ops/make-consequence-op {:op/type :task/cancel-creation})
                         common-events/build-atomic-event)]))))


(defn- mark-tag-page!
  "Marks tag's own page as a real [[athens/tag]] entity, the same
  :entity/type convention convert-block-to-task! uses for tasks - except
  rooted at the page itself ([:node/title tag]) rather than a block uid.
  graph-ops/build-path (via its private new-prop) already auto-creates a
  nonexistent page the same way it does for :task/priority's own
  [:node/title \":task/priority\"] root (confirmed by reading new-prop: for
  a [:node/title v] lookup with no existing entity, it falls back to
  {:page/title v} as the new property block's position, which
  build-block-new-op creates the page for) - so this is safe to call
  whether tag's page already exists or not, and idempotent to re-call on an
  already-marked page (build-block-save-op just rewrites the same value).
  This is what lets find-all-known-tags query real tag pages directly
  instead of scanning every task's tag usage."
  [tag]
  (rf/dispatch [:graph/update-in [:node/title tag] [":entity/type"]
                (fn [db entity-type-uid]
                  [(graph-ops/build-block-save-op db entity-type-uid "[[athens/tag]]")])]))


(defn update-task-tags
  "Replaces a task's :task/tags children wholesale with new-tags (a vector
  of plain tag-name strings, e.g. \"roadmap\" not \"[[roadmap]]\"). The
  Tags tab stop commits its whole set at once when left, not incrementally
  per keystroke, so there's no old-vs-new diff to compute - just remove
  whatever's there and recreate in the new order.

  Tag names are sanitized here too (comma-stripped, trimmed, deduped) -
  TaskTagsInput.tsx already does the same at the UI level since a comma is
  its chip-delimiter character, but a tag's *page title* can't contain one
  either (that page is looked up by exact title everywhere - the
  autocomplete list, click-to-navigate, Linked References), so this is a
  real invariant on the stored title, not just incidental input-widget
  behavior, and holds for any other future caller of this function too.

  Each child's own :block/string is written as a real [[page]] reference,
  not bare text - internal-representation->atomic-ops routes every save
  through graph-ops/build-block-save-op (see bfs.cljc's
  enhanced-internal-representation->atomic-ops), which is what actually
  diffs a block's :page-link AST nodes and creates the target page if it
  doesn't exist yet (linkmaker alone never creates pages - it only wires
  :block/refs once the page entity already exists, confirmed by reading
  both). So wrapping the string here is sufficient on its own: a brand new
  tag becomes a real page automatically, with genuine Linked References
  back to every task that tags it, the same as any other [[link]].

  mark-tag-page! is dispatched per tag before the :task/tags write itself -
  re-frame processes dispatched events strictly in order, each reading
  @db/dsdb fresh when it actually runs (not when dispatch was called), so
  by the time the :task/tags write's own page-creation diff
  (build-block-save-op) runs, every tag page already exists and it's a
  no-op there, avoiding a duplicate :page/new race."
  [task-uid new-tags]
  (let [clean-tags (->> new-tags
                        (map #(str/replace % "," ""))
                        (map str/trim)
                        (remove str/blank?)
                        distinct
                        vec)]
    (doseq [tag clean-tags]
      (mark-tag-page! tag))
    (rf/dispatch [:graph/update-in [:block/uid task-uid] [":task/tags"]
                  (fn [db tags-uid]
                    (let [existing-uids (->> (common-db/get-block-document db [:block/uid tags-uid])
                                             :block/children
                                             (mapv :block/uid))
                          remove-ops    (keep #(graph-ops/build-block-remove-op db %) existing-uids)
                          create-ops    (when (seq clean-tags)
                                          (bfs/internal-representation->atomic-ops
                                            db
                                            (mapv (fn [tag] {:block/string (str "[[" tag "]]") :block/uid (common.utils/gen-block-uid)}) clean-tags)
                                            {:block/uid tags-uid :relation :last}))]
                      (vec (concat remove-ops create-ops))))])))
