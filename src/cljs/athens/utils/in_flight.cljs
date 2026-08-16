(ns athens.utils.in-flight
  "A reusable, named guard for 'is some async work already underway for
  this id' - closes a gap athens.events/transact-async-flow's own
  completion tracking can't: sequencing writes WITHIN one call doesn't
  stop a second, independent call for the same id starting mid-flight,
  since re-frame's dispatch queue has no concept of 'this id is busy'.
  A plain @db/dsdb read can't see this either - it only reflects writes
  that have actually applied, not ones merely queued - confirmed live
  this exact gap let athens.types.tasks.handlers/convert-block-to-task!
  run twice concurrently on the same block and corrupt real data.

  Not tied to graph writes specifically, or to tasks - any call site with
  the same 'don't start this again while an earlier call for the same id
  hasn't finished yet' need can reuse this instead of hand-rolling its own
  atom (confirmed live: before this existed, that's exactly what happened
  once, as a private one-off - see git history).")


(defonce ^:private reservations (atom #{}))
(defonce ^:private pending-latest (atom {}))


(defn reserve!
  "True if `id` was successfully reserved (caller should proceed with the
  work it guards), false if already reserved (caller should no-op). The
  owner must release at an observable terminal boundary. Permanent state
  transitions may retain the reservation after success when their graph
  invariant becomes the durable guard, but must release on failure."
  [id]
  (if (contains? @reservations id)
    false
    (do (swap! reservations conj id) true)))


(defn release!
  "Clears a reservation, letting a future reserve! for the same id succeed
  again. Only call this once the guarded work's completion is actually
  observable (e.g. from its own on-success callback) - releasing any
  earlier would reopen the exact race reserve! exists to close, by letting
  a new call start before the current one's effects have landed.

  A repeatable action always releases on success and failure. A one-time
  permanent transition may retain the reservation after success only when
  a durable graph invariant takes over, and releases if the transition
  fails."
  [id]
  (swap! reservations disj id))


(defn run-or-queue-latest!
  "Runs `work` immediately when `id` is idle. If work for `id` is already
  active, remembers only this newest callback, replacing any older pending
  callback. Call `complete!` at the active work's success or failure
  boundary; it starts the remembered callback while retaining ownership, or
  releases the id when there is no successor.

  This is the repeatable-interaction counterpart to reserve!: rapid edits or
  drag destinations must not interleave, but silently dropping the user's
  newest intent is also incorrect. Coalescing bounds the queue while making
  the final requested state deterministic. Use operation-specific ids (for
  example [:task-tags uid]), so unrelated work on one entity does not block."
  [id work]
  (if (contains? @reservations id)
    (do
      (swap! pending-latest assoc id work)
      false)
    (do
      (swap! reservations conj id)
      (work)
      true)))


(defn complete!
  "Completes the active `id`, starting its newest queued successor if one
  exists. The reservation stays held across that handoff, so there is never
  an interleaving window between two writes for the same operation/entity."
  [id]
  (if-let [next-work (get @pending-latest id)]
    (do
      (swap! pending-latest dissoc id)
      (next-work))
    (release! id)))
