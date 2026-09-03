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
    [athens.self-hosted.presence.subs           :as presence.subs]
    [athens.types.query.handlers                :as query-handlers]
    [athens.types.tasks.shared                  :as shared]
    [athens.utils.in-flight                     :as in-flight]
    [clojure.string                             :as str]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]))


(defn- enum-ref-update
  "A [eid ks f] :graph/update-in triple (not a dispatch) pointing task-uid's
  prop-name at uid, formatted as the \"((uid))\" block-ref string every
  enum property (:task/status, :task/priority) uses. Returned rather than
  dispatched so a caller can compose it into either an atomic transaction
  or a genuinely dependent sequence; set-enum-ref! below is the plain
  single-write case."
  [task-uid prop-name uid]
  [[:block/uid task-uid] [prop-name]
   (fn [db block-uid]
     [(graph-ops/build-block-save-op db block-uid (str "((" uid "))"))])])


(defn- set-enum-ref!
  [task-uid prop-name uid]
  (let [[eid ks f] (enum-ref-update task-uid prop-name uid)]
    (rf/dispatch [:graph/update-in eid ks f])))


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
        done?        (shared/done-status? status-label)]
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
  available yet.

  A plain, one-off deref, not rf/subscribe - every caller of this fn
  (the /task and /todo slash commands, the \"Convert to Task\" context-menu
  item) is imperative, never a Reagent render pass, so there's no
  reaction for subscribe to attach to. See
  athens.views.blocks.textarea-keydown/textarea-key-down's own docstring
  for the full reasoning (first fixed there)."
  []
  (when-let [username (:username (presence.subs/current-user-value @rf-db/app-db))]
    (str "[[@" username "]]")))


(defn already-a-task?
  [db uid]
  (= "[[athens/task]]" (common-db/get-entity-type db [:block/uid uid])))


(defn- task-property-uid
  [db task-uid prop-name]
  (or (-> (common-db/get-block-document db [:block/uid task-uid])
          :block/properties (get prop-name) :block/uid)
      (common.utils/gen-block-uid)))


(defn- save-property-ops
  [db task-uid prop-name prop-uid value]
  (cond-> []
    (not (common-db/block-exists? db [:block/uid prop-uid]))
    (conj (graph-ops/build-block-new-op
            db prop-uid {:block/uid task-uid :relation {:page/title prop-name}}))
    true
    (conj (graph-ops/build-block-save-op db prop-uid value))))


(defn convert-block-to-task!
  "Turns any block into a real [[athens/task]] entity in place. No-ops if
  the block already is one, or the same input transition is already in
  progress (athens.utils.in-flight/reserve!). The reservation establishes
  one owner before any re-frame work begins; the conversion itself is one
  atomic event applied synchronously at the DOM input boundary. Therefore
  the function cannot return while the obsolete plain-block editor is still
  the authoritative target for the user's next keystroke.

  All properties and the source-string cleanup are consequences of one
  :task/convert semantic event. They become visible atomically and expose
  one success/failure boundary; callers never have to infer completion from
  render timing or coordinate several fire-and-forget writes.

  Strips a
  legacy {{[[TODO]]}}/{{[[DONE]]}} marker from the block's own string if
  present - fixing the original bug where converting a TODO block copied
  its raw string verbatim into the title (see the Tasks-unification plan)
  - and sets the resulting task's status accordingly; a block with no
  marker just becomes a plain To-Do-status task titled with its own text.
  assignee-ref is an already-formatted \"[[@DisplayName]]\" string (see
  self-assignee-ref above), or nil to leave the task unassigned.

  Shared by the \"Convert to Task\" menu item and the /task slash command, so
  both entry points have one definition of what \"convert\" means.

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
  ([block assignee-ref]
   (convert-block-to-task! block assignee-ref []))
  ([{:block/keys [uid string]} assignee-ref on-success]
   (let [snapshot @db/dsdb]
    (when (and (not (already-a-task? snapshot uid))
              (in-flight/reserve! [:task-convert uid]))
     (let [{:keys [title status]} (shared/strip-todo-markup (or string ""))
           status-uid             (shared/find-status-uid status)
           entity-type-prop-uid   (task-property-uid snapshot uid ":entity/type")
           title-prop-uid         (task-property-uid snapshot uid ":task/title")
           status-prop-uid        (task-property-uid snapshot uid ":task/status")
           assignee-prop-uid      (when assignee-ref (task-property-uid snapshot uid ":task/assignee"))
           ;; Who made this task. Written here and nowhere else, and never
           ;; updated afterwards - unlike :task/assignee, which changes
           ;; hands. That immutability is the point: it's what makes the
           ;; field trustworthy enough to filter a board on ("tasks I
           ;; created"), which is the live, always-current answer to "what
           ;; did I hand to other people" that the deleted assigned/by
           ;; receipt notification only ever approximated. Same
           ;; "[[@DisplayName]]" shape every other person-valued property
           ;; uses. Reuses self-assignee-ref rather than re-deriving the
           ;; current user - the creator is by definition whoever is
           ;; performing this conversion.
           creator-ref            (self-assignee-ref)
           creator-prop-uid       (when creator-ref (task-property-uid snapshot uid ":task/creator"))
           ops                    (cond-> (into [] cat [(save-property-ops snapshot uid ":entity/type" entity-type-prop-uid "[[athens/task]]")
                                                        (save-property-ops snapshot uid ":task/title" title-prop-uid title)
                                                        (save-property-ops snapshot uid ":task/status" status-prop-uid (str "((" status-uid "))"))])
                                    creator-ref  (into (save-property-ops snapshot uid ":task/creator" creator-prop-uid creator-ref))
                                    assignee-ref (into (save-property-ops snapshot uid ":task/assignee" assignee-prop-uid assignee-ref))
                                    (not (str/blank? string)) (conj (graph-ops/build-block-save-op snapshot uid "")))
           event                  (->> ops
                                       (composite-ops/make-consequence-op {:op/type :task/convert})
                                       common-events/build-atomic-event)]
       ;; Conversion is an input-mode transition: apply its single atomic
       ;; optimistic event before returning to the browser event loop so the
       ;; next keystroke cannot land in the obsolete plain-block editor.
       (rf/dispatch-sync [:resolve-transact-forward event])
       (if (already-a-task? @db/dsdb uid)
         (do
           ;; The optimistic graph is now the input authority. Transport is
           ;; ordered and retried separately; do not make browser ownership
           ;; wait for a server echo.
           (in-flight/release! [:task-convert uid])
           (doseq [success-event on-success]
             (rf/dispatch success-event))
           title-prop-uid)
         (do
           (in-flight/release! [:task-convert uid])
           (rf/dispatch [:tasks.creation/conversion-failed! uid])
           nil)))))))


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
  other call sites still legitimately rely on folding properties in. Task
  deletion is an input-mode transition, so its optimistic event and next
  editing owner are applied synchronously before the Backspace handler
  returns; the native event cannot keep targeting a removed title editor."
  [task-uid title-value]
  (when (str/blank? title-value)
    (query-handlers/delete-block-via-backspace! :task/backspace-delete task-uid)))


(defn create-sibling-after-task!
  "Hitting Enter on an already-saved task's title should create a new
  sibling block right after the task, exactly like Enter on any other
  block does - not a child. The generic :enter event (events.cljs) can't
  be trusted for this either, for the identical reason
  delete-task-via-backspace! already had to work around: its own
  has-children? check uses common-db/sorted-prop+children-uids, which
  folds a task's *property* children in, so it always looks like the task
  \"has children\" and creates a new child instead - confirmed live.
  The current title save and sibling creation are consequences of one event;
  the new sibling becomes editing owner before this DOM key handler returns."
  [task-uid title-uid title-value]
  (let [snapshot @db/dsdb
        new-uid  (common.utils/gen-block-uid)
        ops      [(graph-ops/build-block-save-op snapshot title-uid title-value)
                  (atomic-graph-ops/make-block-new-op new-uid {:block/uid task-uid :relation :after})]
        event    (->> ops
                      (composite-ops/make-consequence-op {:op/type :task/enter-sibling})
                      common-events/build-atomic-event)]
    (rf/dispatch-sync [:resolve-transact-forward event])
    (rf/dispatch-sync [:editing/uid new-uid])))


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


(defn- mark-tag-page-update
  "A [eid ks f] :graph/update-in triple (not a dispatch) marking tag's own
  page as a real [[athens/tag]] entity, the same :entity/type convention
  convert-block-to-task! uses for tasks - except rooted at the page itself
  ([:node/title tag]) rather than a block uid. graph-ops/build-path (via
  its private new-prop) already auto-creates a nonexistent page the same
  way it does for :task/priority's own [:node/title \":task/priority\"]
  root (confirmed by reading new-prop: for a [:node/title v] lookup with no
  existing entity, it falls back to {:page/title v} as the new property
  block's position, which build-block-new-op creates the page for) - so
  this is safe whether tag's page already exists or not, and idempotent to
  re-run against an already-marked page (build-block-save-op just rewrites
  the same value). This is what lets find-all-known-tags query real tag
  pages directly instead of scanning every task's tag usage."
  [tag]
  [[:node/title tag] [":entity/type"]
   (fn [db entity-type-uid]
     [(graph-ops/build-block-save-op db entity-type-uid "[[athens/tag]]")])])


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

  Every mark-tag-page-update is sequenced (:graph/update-in-seq,
  athens.events) strictly before the :task/tags write itself, each only
  starting once the previous has actually landed - by the time the
  :task/tags write's own page-creation diff (build-block-save-op) runs,
  every tag page genuinely exists already and it's a no-op there, avoiding
  a duplicate :page/new race.

  Repeatable writes use athens.utils.in-flight/run-or-queue-latest!: one
  sequence owns [:task-tags task-uid] at a time, and edits arriving while it
  runs coalesce to the newest complete tag set. Thus remove/create operations
  cannot interleave and valid rapid input is never silently discarded."
  [task-uid new-tags]
  (let [clean-tags (->> new-tags
                        (map #(str/replace % "," ""))
                        (map str/trim)
                        (remove str/blank?)
                        distinct
                        vec)
        operation-id [:task-tags task-uid]]
    (in-flight/run-or-queue-latest!
      operation-id
      (fn []
        (let [tags-update [[:block/uid task-uid] [":task/tags"]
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
                           (vec (concat remove-ops create-ops))))]
              updates  (conj (mapv mark-tag-page-update clean-tags) tags-update)
              complete [[:in-flight/complete operation-id]]]
          (rf/dispatch [:graph/update-in-seq updates complete complete]))))))
