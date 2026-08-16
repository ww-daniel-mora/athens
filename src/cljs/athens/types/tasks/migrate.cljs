(ns athens.types.tasks.migrate
  "Batch migration: converts legacy blocks whose :block/string literally
  contains {{[[TODO]]}}/{{[[DONE]]}} markup into real [[athens/task]]
  entities - see the Tasks-unification plan (abstract-chasing-stearns.md).

  Runs automatically once per app boot (see :tasks.migrate/run-once below,
  wired into athens.boot's :boot/ready dispatch-n) rather than needing a
  manual nREPL invocation - this only ever runs inside a live, connected
  browser session (it dispatches ops through the normal editing pipeline
  against db/dsdb), so a REPL on the dev build can't reach a deployed
  instance's real data anyway; running it as part of boot is the only way
  it actually reaches production data without a person opening devtools.

  Idempotent by construction: every write below goes through
  :graph/update-in, the same mechanism the rest of the Tasks feature uses,
  which resolves an *existing* property child block when one is already
  present rather than creating a duplicate (see shared/create-enum-value!'s
  own docstring for the same guarantee). find-legacy-todo-blocks also
  excludes anything already typed [[athens/task]], so every boot after the
  first does a single query and no writes at all, rather than merely being
  harmless to repeat."
  (:require
    [athens.common-db                :as common-db]
    [athens.db                       :as db]
    [athens.types.tasks.handlers     :as handlers]
    [athens.types.tasks.shared       :as shared]
    [datascript.core                 :as d]
    [re-frame.core                   :as rf]))


(defn- effective-entity-uid
  "A property child's own entity-type is never [[athens/task]] - only its
  *parent* is (see common-db's :block/property-of schema comment: it's a
  direct ref from the child to the owning entity). A block matching the
  legacy-markup query below could be a :task/title child rather than a
  top-level block - e.g. an already-migrated task whose title was later
  hand-edited to literally contain \"{{[[TODO]]}}\" text again (titles are
  freewheeling editable text, nothing stops that). Checking that child's
  own uid against get-entity-type never finds \"[[athens/task]]\" (its
  parent's type, not its own), so without this indirection it would slip
  past the already-a-task exclusion below and get offered as a second,
  spurious migration candidate on every boot. Resolves to the property
  parent's uid when there is one, else the block's own uid unchanged."
  [db uid]
  (let [parent-uid (-> (d/entity db [:block/uid uid]) :block/property-of :block/uid)]
    (or parent-uid uid)))


(defn find-legacy-todo-blocks
  "All blocks in the given db value whose string contains legacy TODO/DONE
  markup and aren't already a real task - the actual migration candidates."
  [db]
  (->> (d/q '[:find ?u ?s
              :keys block/uid block/string
              :in $ ?legacy?
              :where
              [?e :block/string ?s]
              [(?legacy? ?s)]
              [?e :block/uid ?u]]
            db
            shared/legacy-todo-string?)
       (remove (fn [{:block/keys [uid]}]
                 (= "[[athens/task]]" (common-db/get-entity-type db [:block/uid (effective-entity-uid db uid)]))))))


(defn migrate-legacy-todos!
  "Also callable directly from the nREPL for a manual/immediate run:
  (athens.types.tasks.migrate/migrate-legacy-todos!)
  Returns the number of blocks converted.

  Migrated tasks are left unassigned, deliberately - not defaulted to
  \"whichever user's browser happens to trigger this shared, one-time
  migration first\" (the previous version of this tried exactly that via
  self-assignee-ref, which is both racy - presence/session data isn't
  guaranteed loaded the moment :boot/ready fires - and wrong even when it
  isn't racy, since it attributes every unclaimed legacy todo in the whole
  graph to whichever person happened to load the page after this deploy
  shipped, regardless of who actually wrote it or who it was for.
  Unassigned is a real, valid, first-class outcome here - the migration's
  job is converting markup into the real data model, not guessing
  ownership - and matches how a fresh /todo already defaults when nothing
  else is known."
  []
  (let [candidates (find-legacy-todo-blocks @db/dsdb)]
    (run! #(handlers/convert-block-to-task! % nil) candidates)
    (count candidates)))


(rf/reg-event-fx
  :tasks.migrate/run-once
  (fn [_ _]
    (migrate-legacy-todos!)
    {}))
